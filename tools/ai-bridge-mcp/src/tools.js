import { bridgeClient, isBridgeConfigured } from "./client.js";

function ok(payload) {
    return { content: [{ type: "text", text: JSON.stringify(payload, null, 2) }] };
}

function fail(message) {
    return { content: [{ type: "text", text: JSON.stringify({ error: message }) }], isError: true };
}

function notConfigured(toolName) {
    return fail(
        `not_implemented: AI Bridge 未配置（MYTV_BRIDGE_URL 为空）。${toolName} 将在 P1 接入 /v1 后可用。`,
    );
}

export const TOOLS = [
    {
        name: "tv_state",
        description: "读取当前全局状态：页面、焦点、播放状态、线路与 supervisor 状态",
        inputSchema: { type: "object", properties: {}, additionalProperties: false },
    },
    {
        name: "tv_ui_tree",
        description: "读取语义 UI 树（扁平节点数组，含 id/role/text/bounds/focused）",
        inputSchema: {
            type: "object",
            properties: {
                depth: { type: "string", enum: ["visible", "full"], default: "visible" },
            },
            additionalProperties: false,
        },
    },
    {
        name: "tv_key",
        description: "发送遥控器按键（DPAD_UP/DOWN/LEFT/RIGHT/CENTER/BACK/HOME/MENU/MEDIA_PLAY_PAUSE）",
        inputSchema: {
            type: "object",
            properties: {
                key: {
                    type: "string",
                    enum: [
                        "DPAD_UP",
                        "DPAD_DOWN",
                        "DPAD_LEFT",
                        "DPAD_RIGHT",
                        "DPAD_CENTER",
                        "BACK",
                        "HOME",
                        "MENU",
                        "MEDIA_PLAY_PAUSE",
                    ],
                },
            },
            required: ["key"],
            additionalProperties: false,
        },
    },
    {
        name: "tv_tap",
        description: "按语义节点 id 点击，或用坐标兜底",
        inputSchema: {
            type: "object",
            properties: {
                nodeId: { type: "string" },
                x: { type: "integer" },
                y: { type: "integer" },
            },
            additionalProperties: false,
        },
    },
    {
        name: "tv_logs",
        description: "读取结构化事件（sinceSeq 之后），用于排障与回归断言",
        inputSchema: {
            type: "object",
            properties: {
                sinceSeq: { type: "integer", minimum: 0, default: 0 },
                limit: { type: "integer", minimum: 1, maximum: 1000, default: 200 },
            },
            additionalProperties: false,
        },
    },
    {
        name: "tv_run_recipe",
        description: "回放测试配方：按顺序执行 actions 并返回每步结果",
        inputSchema: {
            type: "object",
            properties: {
                steps: {
                    type: "array",
                    items: {
                        type: "object",
                        properties: {
                            action: { type: "string" },
                            args: { type: "object" },
                        },
                        required: ["action"],
                    },
                },
            },
            required: ["steps"],
            additionalProperties: false,
        },
    },
];

export async function callTool(name, args = {}) {
    if (!isBridgeConfigured()) {
        return notConfigured(name);
    }
    try {
        switch (name) {
            case "tv_state":
                return ok(await bridgeClient.state());
            case "tv_ui_tree":
                return ok(await bridgeClient.uiTree(args.depth || "visible"));
            case "tv_key":
                return ok(await bridgeClient.action("key", { key: args.key }));
            case "tv_tap":
                return ok(await bridgeClient.action("tap", { nodeId: args.nodeId, x: args.x, y: args.y }));
            case "tv_logs":
                return ok(await bridgeClient.events(args.sinceSeq ?? 0, args.limit ?? 200));
            case "tv_run_recipe":
                return ok(await bridgeClient.runRecipe(args.steps));
            default:
                return fail(`unknown_tool: ${name}`);
        }
    } catch (error) {
        return fail(error.message);
    }
}
