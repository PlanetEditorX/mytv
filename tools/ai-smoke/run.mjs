#!/usr/bin/env node
/**
 * AI 冒烟回归：直接打设备上的 AI Bridge，验证「看状态 → 播台 → 造卡顿 → 自愈 → 读事件 → 拉诊断包」。
 *
 * 用法：
 *   MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<token> node run.mjs
 *   node run.mjs --channel demo-hls --json
 *
 * 退出码：0 全通过；1 有失败项。
 */
const args = process.argv.slice(2);
const jsonOutput = args.includes("--json");
const channelArgIndex = args.indexOf("--channel");
const channel = channelArgIndex >= 0 ? args[channelArgIndex + 1] : "demo-hls";

const baseUrl = process.env.MYTV_BRIDGE_URL;
const token = process.env.MYTV_BRIDGE_TOKEN;

if (!baseUrl || !token) {
    console.error("需要环境变量 MYTV_BRIDGE_URL 与 MYTV_BRIDGE_TOKEN");
    process.exit(2);
}

const results = [];

function record(name, ok, detail = "") {
    results.push({ name, ok, detail });
    if (!jsonOutput) {
        console.log(`${ok ? "PASS" : "FAIL"}  ${name}${detail ? `  — ${detail}` : ""}`);
    }
}

async function api(path, options = {}) {
    const response = await fetch(`${baseUrl}${path}`, {
        method: options.method || "GET",
        headers: {
            authorization: `Bearer ${token}`,
            ...(options.body ? { "content-type": "application/json" } : {}),
        },
        body: options.body ? JSON.stringify(options.body) : undefined,
    });
    if (options.raw) {
        return { status: response.status, buffer: Buffer.from(await response.arrayBuffer()) };
    }
    const text = await response.text();
    const payload = text ? JSON.parse(text) : null;
    if (!response.ok) {
        throw new Error(`${path} -> HTTP ${response.status} ${text.slice(0, 120)}`);
    }
    return payload;
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitFor(description, predicate, timeoutMs, intervalMs = 500) {
    const deadline = Date.now() + timeoutMs;
    let last;
    while (Date.now() < deadline) {
        last = await api("/v1/state");
        if (predicate(last)) {
            record(description, true, `phase=${last.supervisor.state}`);
            return last;
        }
        await sleep(intervalMs);
    }
    record(description, false, `超时；最后 phase=${last?.supervisor?.state}`);
    return last;
}

async function main() {
    const state = await api("/v1/state");
    record("GET /v1/state", state?.schemaVersion === 1, `phase=${state?.supervisor?.state}`);

    const tree = await api("/v1/ui/tree");
    const nodes = tree?.nodes ?? [];
    record("GET /v1/ui/tree", nodes.length > 0, `${nodes.length} 个节点`);
    record(
        "UI 树含导航与频道节点",
        nodes.some((n) => n.id === "nav.live") && nodes.some((n) => n.id.startsWith("channel.")),
    );

    await api("/v1/actions", { method: "POST", body: { action: "play", args: { channelId: channel } } });
    await waitFor("播放进入 STABLE", (s) => s.supervisor.state === "STABLE", 20_000);

    const playing = await api("/v1/state");
    const posBefore = playing?.live?.positionMs ?? 0;
    await sleep(2_000);
    const after = await api("/v1/state");
    const posAfter = after?.live?.positionMs ?? 0;
    record("position 递增", posAfter > posBefore, `${posBefore} → ${posAfter}`);

    await api("/v1/actions", { method: "POST", body: { action: "pause" } });
    await waitFor("看门狗检测到停滞", (s) => s.supervisor.state !== "STABLE", 15_000);
    await waitFor("卡顿后自愈回 STABLE", (s) => s.supervisor.state === "STABLE", 25_000);

    const events = await api("/v1/events?sinceSeq=0&limit=200");
    record("事件含 watchdog.trigger", events.some((e) => e.event === "live.watchdog.trigger"));
    record("事件含 firstframe", events.some((e) => e.event === "live.firstframe"));

    const bundle = await api("/v1/diagnostics/bundle", { raw: true });
    const isZip = bundle.buffer.length > 4 && bundle.buffer[0] === 0x50 && bundle.buffer[1] === 0x4b;
    record("诊断包是 zip", isZip, `${bundle.buffer.length} 字节`);

    const failures = results.filter((r) => !r.ok);
    if (jsonOutput) {
        console.log(JSON.stringify({ ok: failures.length === 0, results }, null, 2));
    } else {
        console.log(`\n${results.length - failures.length}/${results.length} 通过`);
    }
    process.exit(failures.length === 0 ? 0 : 1);
}

main().catch((error) => {
    console.error(`冒烟失败: ${error.message}`);
    process.exit(1);
});
