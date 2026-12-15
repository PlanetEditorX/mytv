#!/usr/bin/env node
/**
 * 直播稳定性 soak 工具（零依赖，Node 18+）。
 *
 * 用法：
 *   MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<token> \
 *     node tools/soak/run.mjs --minutes 120 --interval 10 --channel demo-hls
 *
 * 参数：
 *   --url        Bridge 地址（或 MYTV_BRIDGE_URL）
 *   --token      Bridge token（或 MYTV_BRIDGE_TOKEN）
 *   --minutes    持续分钟数，默认 120
 *   --interval   采样间隔秒，默认 10
 *   --channel    起播频道 id，默认 demo-hls
 *   --no-play    不主动起播，只观察
 *   --out        报告 JSON 输出路径
 *
 * 退出码：0 通过；1 失败或无有效样本；2 参数/连接错误。
 */

import { writeFile } from "node:fs/promises";

function parseArgs(argv) {
    const out = {};
    for (let i = 0; i < argv.length; i += 1) {
        const token = argv[i];
        if (!token.startsWith("--")) {
            continue;
        }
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
const minutes = Number(args.minutes || 120);
const intervalMs = Math.max(1, Number(args.interval || 10)) * 1000;
const channel = String(args.channel || "demo-hls");
const outFile = args.out ? String(args.out) : "";
const autoPlay = !args["no-play"];

if (!base || !token) {
    console.error("缺少 --url/--token 或 MYTV_BRIDGE_URL/MYTV_BRIDGE_TOKEN");
    process.exit(2);
}
if (!Number.isFinite(minutes) || minutes <= 0) {
    console.error("--minutes 必须是正数");
    process.exit(2);
}

async function request(path, options = {}) {
    const headers = { ...(options.headers || {}) };
    headers.Authorization = `Bearer ${token}`;
    if (options.body) {
        headers["content-type"] = "application/json";
    }
    const response = await fetch(`${base}${path}`, { ...options, headers });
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

function action(name, payload = {}) {
    return request("/v1/actions", {
        method: "POST",
        body: JSON.stringify({ action: name, args: payload }),
    });
}

async function getState() {
    return request("/v1/state");
}

async function getEvents(sinceSeq, limit = 200) {
    const events = await request(`/v1/events?sinceSeq=${sinceSeq}&limit=${limit}`);
    return Array.isArray(events) ? events : [];
}

async function waitStable(timeoutMs) {
    const deadline = Date.now() + timeoutMs;
    while (Date.now() < deadline) {
        try {
            const state = await getState();
            if (state?.supervisor?.state === "STABLE") {
                return true;
            }
        } catch {
            // 忽略单次失败，继续等待
        }
        await sleep(1000);
    }
    return false;
}

function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
}

const startedAt = Date.now();
const report = {
    startedAt,
    base,
    channel,
    plannedMinutes: minutes,
    samples: 0,
    successfulSamples: 0,
    stableSamples: 0,
    errorSamples: 0,
    maxConsecutiveFetchFailures: 0,
    events: 0,
    watchdogTriggers: 0,
    firstFrames: 0,
    channelSwitches: 0,
    positionRegressions: 0,
    lastPhase: null,
    lastError: null,
    durationSec: 0,
};

let lastSeq = 0;
try {
    const initial = await getEvents(0, 1000);
    if (initial.length > 0) {
        lastSeq = Number(initial[initial.length - 1].seq || 0);
    }
} catch (error) {
    console.error(`初始化事件失败：${error.message}`);
    process.exit(2);
}

if (autoPlay) {
    try {
        await action("play", { channelId: channel });
        console.log(`已发起播放：${channel}`);
    } catch (error) {
        console.error(`起播失败：${error.message}`);
    }
}

if (!(await waitStable(25_000))) {
    console.error("25s 内未进入 STABLE，继续采样但报告会标记失败");
}

let consecutiveFailures = 0;
let lastPosition = null;
let lastChannelId = null;
let lastSwitchCount = 0;
const deadline = startedAt + minutes * 60_000;

while (Date.now() < deadline) {
    report.samples += 1;
    try {
        const state = await getState();
        report.successfulSamples += 1;
        consecutiveFailures = 0;
        const supervisor = state?.supervisor || {};
        const live = state?.live || {};
        report.lastPhase = supervisor.state || null;
        report.lastError = state?.errorCode || null;
        if (supervisor.state === "STABLE") {
            report.stableSamples += 1;
        }
        if (supervisor.state === "DEGRADED" || state?.errorCode) {
            report.errorSamples += 1;
        }
        const switchCount = Number(supervisor.switchCount || 0);
        if (switchCount > lastSwitchCount) {
            report.channelSwitches += switchCount - lastSwitchCount;
        }
        lastSwitchCount = switchCount;
        if (live.channelId && lastChannelId && live.channelId !== lastChannelId) {
            lastPosition = null;
        }
        lastChannelId = live.channelId || lastChannelId;
        const position = Number(live.positionMs || 0);
        if (
            supervisor.state === "STABLE" &&
            lastPosition !== null &&
            position + 2_000 < lastPosition
        ) {
            report.positionRegressions += 1;
        }
        lastPosition = position;
    } catch (error) {
        consecutiveFailures += 1;
        report.maxConsecutiveFetchFailures = Math.max(
            report.maxConsecutiveFetchFailures,
            consecutiveFailures,
        );
        report.lastError = error.message;
    }

    try {
        const events = await getEvents(lastSeq);
        for (const event of events) {
            lastSeq = Math.max(lastSeq, Number(event.seq || 0));
            report.events += 1;
            if (event.event === "live.watchdog.trigger") {
                report.watchdogTriggers += 1;
            }
            if (event.event === "live.firstframe") {
                report.firstFrames += 1;
            }
        }
    } catch {
        // 事件轮询失败不单独计入采样失败
    }

    await sleep(intervalMs);
}

report.durationSec = Math.max(1, Math.round((Date.now() - startedAt) / 1000));
report.stableRatio = report.samples > 0 ? report.stableSamples / report.samples : 0;
report.eventRatePerSec = report.events / report.durationSec;
report.passed =
    report.successfulSamples > 0 &&
    report.stableRatio >= 0.9 &&
    report.eventRatePerSec <= 0.2 &&
    report.maxConsecutiveFetchFailures <= 2;

console.log(JSON.stringify(report, null, 2));
if (outFile) {
    await writeFile(outFile, `${JSON.stringify(report, null, 2)}\n`);
    console.log(`报告已写入：${outFile}`);
}
process.exit(report.passed ? 0 : 1);
