import { createInterface } from "node:readline";
import { callTool, TOOLS } from "./tools.js";

const PROTOCOL_VERSION = "2024-11-05";
const SERVER_INFO = { name: "mytv-ai-bridge", version: "0.1.0" };

function reply(id, result) {
    return JSON.stringify({ jsonrpc: "2.0", id, result });
}

function replyError(id, code, message) {
    return JSON.stringify({ jsonrpc: "2.0", id, error: { code, message } });
}

export async function handleMessage(line) {
    let message;
    try {
        message = JSON.parse(line);
    } catch {
        return replyError(null, -32700, "parse error");
    }
    const { id, method, params } = message;

    if (method === "initialize") {
        return reply(id, {
            protocolVersion: PROTOCOL_VERSION,
            capabilities: { tools: {} },
            serverInfo: SERVER_INFO,
        });
    }
    if (method === "notifications/initialized" || method === "initialized") {
        return null;
    }
    if (method === "tools/list") {
        return reply(id, { tools: TOOLS });
    }
    if (method === "tools/call") {
        const name = params && params.name;
        const args = (params && params.arguments) || {};
        if (!TOOLS.some((tool) => tool.name === name)) {
            return replyError(id, -32602, `unknown tool: ${name}`);
        }
        const result = await callTool(name, args);
        return reply(id, result);
    }
    if (method === "ping") {
        return reply(id, {});
    }
    if (id === undefined) {
        return null;
    }
    return replyError(id, -32601, `method not found: ${method}`);
}

export function serve(input, output) {
    const rl = createInterface({ input, crlfDelay: Infinity });
    rl.on("line", (line) => {
        const trimmed = line.trim();
        if (!trimmed) {
            return;
        }
        handleMessage(trimmed)
            .then((response) => {
                if (response) {
                    output.write(`${response}\n`);
                }
            })
            .catch((error) => {
                output.write(`${replyError(null, -32603, error.message)}\n`);
            });
    });
}
