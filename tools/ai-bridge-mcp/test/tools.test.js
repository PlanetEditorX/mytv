import assert from "node:assert/strict";
import test from "node:test";
import { handleMessage } from "../src/server.js";
import { TOOLS } from "../src/tools.js";

test("tools/list exposes the six bridge tools", async () => {
    const response = JSON.parse(
        await handleMessage(JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" })),
    );
    const names = response.result.tools.map((tool) => tool.name);
    assert.deepEqual(names.sort(), [
        "tv_key",
        "tv_logs",
        "tv_run_recipe",
        "tv_state",
        "tv_tap",
        "tv_ui_tree",
    ]);
    assert.equal(TOOLS.length, 6);
});

test("initialize reports protocol version and server info", async () => {
    const response = JSON.parse(
        await handleMessage(JSON.stringify({ jsonrpc: "2.0", id: 2, method: "initialize" })),
    );
    assert.equal(response.result.protocolVersion, "2024-11-05");
    assert.equal(response.result.serverInfo.name, "mytv-ai-bridge");
});

test("tools/call without bridge returns not implemented", async () => {
    delete process.env.MYTV_BRIDGE_URL;
    const response = JSON.parse(
        await handleMessage(
            JSON.stringify({
                jsonrpc: "2.0",
                id: 3,
                method: "tools/call",
                params: { name: "tv_state", arguments: {} },
            }),
        ),
    );
    assert.equal(response.result.isError, true);
    assert.match(response.result.content[0].text, /not_implemented/);
});

test("unknown tool is rejected", async () => {
    const response = JSON.parse(
        await handleMessage(
            JSON.stringify({
                jsonrpc: "2.0",
                id: 4,
                method: "tools/call",
                params: { name: "tv_reboot", arguments: {} },
            }),
        ),
    );
    assert.equal(response.error.code, -32602);
});

test("notifications produce no response", async () => {
    const response = await handleMessage(
        JSON.stringify({ jsonrpc: "2.0", method: "notifications/initialized" }),
    );
    assert.equal(response, null);
});

test("invalid json produces parse error", async () => {
    const response = JSON.parse(await handleMessage("{not json"));
    assert.equal(response.error.code, -32700);
});
