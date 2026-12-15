#!/usr/bin/env node
/**
 * 直播源断流 SLO 测试（保留 adb/Bridge 控制通道）。
 *
 * 在设备上用 iptables 只丢弃「直播源 host:port」的出站流量，模拟线路卡死/断流；
 * 控制通道（5555/8686）不受影响，因此可以全程轮询 state/ui-tree 并精确计时。
 *
 * 用法（在能直接执行 adb 的机器上，如构建机 190）：
 *   MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<token> \
 *     node tools/soak/stream-cut.mjs --serial 192.168.1.11:5555 \
 *     --channel 直播测试 --block-host 192.168.1.190 --block-port 18082 --cut-seconds 12
 *
 * 退出码：0 通过，1 失败，2 参数/前置条件错误。
 */

import { execFile } from "node:child_process";

function parseArgs(argv) {
    const out = {};
    for (let i = 0; i < argv.length; i += 1) {
        const token = argv[i];
        if (!token.startsWith("--")) continue;
        const key = token.slice(2);
        const next = argv[i + 1];
        if (next && !next.startsWith("--")) {
            out[key] = next;
            i += 1;
        } else {
            out[key] = true;
        }
    }
    return out;
}

const args = parseArgs(process.argv.slice(2));
const base = String(args.url || process.env.MYTV_BRIDGE_URL || "").replace(/\/+$/, "");
const token = String(args.token || process.env.MYTV_BRIDGE_TOKEN || "");
const serial = String(args.serial || "192.168.1.11:5555");
const channel = String(args.channel || "直播测试");
const host = String(args["block-host"] || "192.168.1.190");
const port = String(args["block-port"] || "18082");
const cutSeconds = Math.max(3, Number(args["cut-seconds"] || 12));

if (!base || !token) {
    console.error("缺少 --url/--token 或 MYTV_BRIDGE_URL/MYTV_BRIDGE_TOKEN");
    process.exit(2);
}

function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
}

function adb(argsList, timeout = 20_000) {
    return new Promise((resolve, reject) => {
        execFile("adb", ["-s", serial, ...argsList], { timeout }, (error, stdout) => {
            if (error) reject(error);
            else resolve(String(stdout).trim());
        });
    });
}

async function request(path, options = {}) {
    const headers = { ...(options.headers || {}), Authorization: `Bearer ${token}` };
    if (options.body) headers["content-type"] = "application/json";
    const response = await fetch(`${base}${path}`, {
        ...options,
        headers,
        signal: AbortSignal.timeout(4000),
    });
    const text = await response.text();
    let data = null;
    try {
        data = JSON.parse(text);
    } catch {
        data = null;
    }
    if (!response.ok) throw new Error(data?.error?.message || `HTTP ${response.status}`);
    return data;
}

async function stateOrNull() {
    try {
        return await request("/v1/state");
    } catch {
        return null;
    }
}

async function eventsSince(seq) {
    const events = await request(`/v1/events?sinceSeq=${seq}&limit=1000`);
    return Array.isArray(events) ? events : [];
}

const iptablesRule = ["-d", host, "-p", "tcp", "--dport", port];
const addRule = ["shell", "su", "-c", `iptables -I OUTPUT ${iptablesRule.join(" ")} -j DROP`];
const delRule = ["shell", "su", "-c", `iptables -D OUTPUT ${iptablesRule.join(" ")} -j DROP`];

const report = {
    serial,
    channel,
    block: `${host}:${port}`,
    cutSeconds,
    bufferMsAtCut: null,
    detectionMs: null,
    detectionFromStallMs: null,
    recoveryMs: null,
    recoveryFromRestoreMs: null,
    overlayObserved: false,
    phases: [],
    watchdogEvent: null,
    firstFrameEvent: null,
    eventRatePerSec: null,
    processAlive: false,
    passed: false,
};

let ruleAdded = false;
try {
    const before = await request("/v1/state");
    const preEvents = await eventsSince(0);
    const preSeq = preEvents.length ? Number(preEvents[preEvents.length - 1].seq || 0) : 0;

    if (before?.supervisor?.state !== "STABLE") {
        await request("/v1/actions", {
            method: "POST",
            body: JSON.stringify({ action: "play", args: { channelId: channel } }),
        });
        for (let i = 0; i < 25; i += 1) {
            const state = await stateOrNull();
            if (state?.supervisor?.state === "STABLE") break;
            await sleep(1000);
        }
    }
    const baseline = await request("/v1/state");
    if (baseline?.supervisor?.state !== "STABLE") {
        throw new Error("起播未进入 STABLE，放弃断流测试");
    }
    const cutStartDeviceMs = Number(baseline.ts);
    const bufferMs = Math.max(0, Number(baseline?.live?.bufferedMs || 0));
    report.bufferMsAtCut = bufferMs;

    await adb(addRule);
    ruleAdded = true;
    const hostCutStart = Date.now();
    console.log(`已阻断 ${host}:${port}，持续 ${cutSeconds}s`);

    const pollDeadline = hostCutStart + cutSeconds * 1000;
    while (Date.now() < pollDeadline) {
        const state = await stateOrNull();
        if (state) {
            const phase = state?.supervisor?.state || "?";
            if (report.phases[report.phases.length - 1] !== phase) {
                report.phases.push(phase);
            }
            report.processAlive = true;
            try {
                const tree = await request("/v1/ui/tree");
                if ((tree.nodes || []).some((node) => String(node.id).startsWith("overlay."))) {
                    report.overlayObserved = true;
                }
            } catch {
                // ignore
            }
        }
        await sleep(500);
    }
    await adb(delRule);
    ruleAdded = false;
    console.log("已恢复直播源流量，等待首帧…");

    let events = [];
    for (let i = 0; i < 40; i += 1) {
        events = await eventsSince(preSeq);
        if (events.some((event) => event.event === "live.firstframe" && Number(event.ts) >= cutStartDeviceMs)) {
            break;
        }
        await sleep(500);
    }

    const trigger = events.find(
        (event) => event.event === "live.watchdog.trigger" && Number(event.ts) >= cutStartDeviceMs - 500,
    );
    const firstFrame = events.find(
        (event) => event.event === "live.firstframe" && Number(event.ts) >= Number(trigger?.ts || cutStartDeviceMs),
    );
    report.watchdogEvent = trigger || null;
    report.firstFrameEvent = firstFrame || null;
    if (trigger) {
        report.detectionMs = Number(trigger.ts) - cutStartDeviceMs;
        report.detectionFromStallMs = Number(trigger.ts) - (cutStartDeviceMs + bufferMs);
    }
    if (firstFrame) {
        report.recoveryMs = Number(firstFrame.ts) - cutStartDeviceMs;
        report.recoveryFromRestoreMs = Number(firstFrame.ts) - (cutStartDeviceMs + cutSeconds * 1000);
    }

    const windowEnd = Number(firstFrame?.ts || cutStartDeviceMs + cutSeconds * 1000);
    const stormEvents = events.filter((event) => {
        const ts = Number(event.ts);
        return (
            ts >= cutStartDeviceMs &&
            ts <= windowEnd + 2000 &&
            (event.event === "live.error" ||
                event.event === "live.line.switch.begin" ||
                event.event === "live.watchdog.trigger")
        );
    }).length;
    const windowSeconds = Math.max(60, (windowEnd + 2000 - cutStartDeviceMs) / 1000);
    report.eventRatePerSec = stormEvents / windowSeconds;
    report.stormEvents = stormEvents;

    try {
        const pid = await adb(["shell", "pidof", "com.mytv.app"], 10_000);
        report.processAlive = pid.length > 0;
    } catch {
        report.processAlive = false;
    }

    const detection = bufferMs > 0 ? report.detectionFromStallMs : report.detectionMs;
    report.passed =
        detection !== null &&
        detection <= 8000 &&
        report.recoveryFromRestoreMs !== null &&
        report.recoveryFromRestoreMs <= 12_000 &&
        report.eventRatePerSec <= 0.1 &&
        report.processAlive;
} catch (error) {
    report.error = error.message;
} finally {
    if (ruleAdded) {
        for (let attempt = 0; attempt < 4; attempt += 1) {
            try {
                await adb(delRule, 10_000);
                break;
            } catch {
                await sleep(1000);
            }
        }
        try {
            await adb(["shell", "su", "-c", `iptables -D OUTPUT ${iptablesRule.join(" ")} -j DROP`], 10_000);
        } catch {
            // 规则不存在时忽略
        }
    }
}

console.log(JSON.stringify(report, null, 2));
process.exit(report.passed ? 0 : 1);
