#!/usr/bin/env node
/**
 * 有线设备真断网 SLO 测试（在能直接执行 adb 的机器上运行，例如构建机 190）。
 *
 * 做法：起播 → 设备端 root 延迟执行 `ifconfig eth0 down/up` → 轮询恢复 →
 * 按设备时间戳计算 watchdog 检测时延与首帧恢复时延。
 *
 * 用法：
 *   MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<token> \
 *     node tools/soak/network-cut.mjs --serial 192.168.1.11:5555 --cut-seconds 8
 *
 * 要求：设备 root（su -c），否则无法关闭 eth0。
 */

import { execFile } from "node:child_process";
import { promisify } from "node:util";

const execFileAsync = promisify(execFile);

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
const channel = String(args.channel || "demo-hls");
const cutSeconds = Math.max(3, Number(args["cut-seconds"] || 8));
const downDelayMs = 3000;

if (!base || !token) {
    console.error("缺少 --url/--token 或 MYTV_BRIDGE_URL/MYTV_BRIDGE_TOKEN");
    process.exit(2);
}

function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
}

async function adb(argsList, timeout = 20_000) {
    const { stdout } = await execFileAsync("adb", ["-s", serial, ...argsList], { timeout });
    return stdout.trim();
}

async function request(path, options = {}) {
    const headers = { ...(options.headers || {}) };
    headers.Authorization = `Bearer ${token}`;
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
    if (!response.ok) {
        throw new Error(data?.error?.message || `HTTP ${response.status}`);
    }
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

async function restoreNetwork() {
    for (let attempt = 0; attempt < 6; attempt += 1) {
        try {
            await adb(["shell", "su", "-c", "ifconfig eth0 up"], 15_000);
            console.log("已执行 ifconfig eth0 up");
            return true;
        } catch (error) {
            console.warn(`恢复网络第 ${attempt + 1} 次失败：${error.message}`);
            await sleep(2000);
        }
    }
    return false;
}

const report = {
    serial,
    channel,
    cutSeconds,
    bufferMsAtCut: null,
    cutStartDeviceMs: null,
    detectionMs: null,
    detectionFromStallMs: null,
    recoveryMs: null,
    recoveryFromRestoreMs: null,
    watchdogEvent: null,
    firstFrameEvent: null,
    pollFailures: 0,
    processAlive: false,
    passed: false,
};

let cutScheduled = false;
try {
    const before = await request("/v1/state");
    const lastEvents = await eventsSince(0);
    const preSeq = lastEvents.length > 0 ? Number(lastEvents[lastEvents.length - 1].seq || 0) : 0;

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
        throw new Error("起播未进入 STABLE，放弃断网测试");
    }

    const cutStartDeviceMs = Number(baseline.ts) + downDelayMs;
    const bufferMs = Math.max(0, Number(baseline?.live?.bufferedMs || 0));
    report.cutStartDeviceMs = cutStartDeviceMs;
    report.bufferMsAtCut = bufferMs;
    const schedule =
        `nohup sh -c "sleep ${downDelayMs / 1000}; ifconfig eth0 down; ` +
        `sleep ${cutSeconds}; ifconfig eth0 up" >/dev/null 2>&1 &`;
    await adb(["shell", "su", "-c", schedule]);
    cutScheduled = true;
    console.log(`已调度断网：+${downDelayMs / 1000}s down，持续 ${cutSeconds}s`);

    let sawFailure = false;
    let restoredAt = 0;
    const pollDeadline = Date.now() + downDelayMs + cutSeconds * 1000 + 40_000;
    while (Date.now() < pollDeadline) {
        const state = await stateOrNull();
        if (!state) {
            sawFailure = true;
            report.pollFailures += 1;
        } else if (sawFailure) {
            restoredAt = Date.now();
            break;
        }
        await sleep(500);
    }
    if (!restoredAt) {
        throw new Error("断网后未恢复 Bridge 响应");
    }
    console.log("Bridge 已恢复，读取事件…");
    await sleep(1500);

    const events = await eventsSince(preSeq);
    const trigger = events.find(
        (event) => event.event === "live.watchdog.trigger" && Number(event.ts) >= cutStartDeviceMs - 1000,
    );
    const firstFrame = events.find(
        (event) => event.event === "live.firstframe" && Number(event.ts) >= cutStartDeviceMs,
    );
    report.watchdogEvent = trigger || null;
    report.firstFrameEvent = firstFrame || null;
    const stallAtDeviceMs = cutStartDeviceMs + bufferMs;
    const restoreAtDeviceMs = cutStartDeviceMs + cutSeconds * 1000;
    if (trigger) {
        report.detectionMs = Number(trigger.ts) - cutStartDeviceMs;
        report.detectionFromStallMs = Number(trigger.ts) - stallAtDeviceMs;
    }
    if (firstFrame) {
        report.recoveryMs = Number(firstFrame.ts) - cutStartDeviceMs;
        report.recoveryFromRestoreMs = Number(firstFrame.ts) - restoreAtDeviceMs;
    }

    const windowStart = cutStartDeviceMs - 1000;
    const windowEnd = Math.max(
        Number(trigger?.ts || cutStartDeviceMs),
        Number(firstFrame?.ts || cutStartDeviceMs),
        windowStart + 1000,
    );
    report.windowEvents = events.filter(
        (event) => Number(event.ts) >= windowStart && Number(event.ts) <= windowEnd + 2000,
    ).length;
    report.eventRatePerSec = report.windowEvents / Math.max(1, (windowEnd + 2000 - windowStart) / 1000);

    report.passed =
        report.detectionFromStallMs !== null &&
        report.detectionFromStallMs <= 8000 &&
        report.recoveryFromRestoreMs !== null &&
        report.recoveryFromRestoreMs <= 12_000 &&
        report.eventRatePerSec <= 0.1;
} catch (error) {
    report.error = error.message;
} finally {
    if (cutScheduled) {
        await restoreNetwork();
        try {
            await execFileAsync("adb", ["connect", serial], { timeout: 15_000 });
        } catch {
            // ignore
        }
        for (let attempt = 0; attempt < 10; attempt += 1) {
            try {
                const pid = await adb(["shell", "pidof", "com.mytv.app"], 10_000);
                report.processAlive = pid.length > 0;
                break;
            } catch {
                await sleep(1500);
            }
        }
        report.passed = report.passed && report.processAlive;
    }
}

console.log(JSON.stringify(report, null, 2));
process.exit(report.passed ? 0 : 1);
