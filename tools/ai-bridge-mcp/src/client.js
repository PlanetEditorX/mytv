const BASE_PATH = "/v1";

export function bridgeBaseUrl() {
    return process.env.MYTV_BRIDGE_URL || "";
}

export function isBridgeConfigured() {
    return bridgeBaseUrl().length > 0;
}

let cachedToken = "";

/**
 * token 解析顺序：
 * 1. MYTV_BRIDGE_TOKEN 环境变量
 * 2. 通过 adb 从设备 shared_prefs 读取（开发机零配置）
 */
export async function resolveToken() {
    const fromEnv = process.env.MYTV_BRIDGE_TOKEN || "";
    if (fromEnv) {
        return fromEnv;
    }
    if (cachedToken) {
        return cachedToken;
    }
    const serial = process.env.MYTV_ADB_SERIAL || "";
    const appId = process.env.MYTV_APP_ID || "com.mytv.app";
    const target = "/data/data/" + appId + "/shared_prefs/mytv_bridge.xml";
    const command = serial
        ? ["adb", "-s", serial, "exec-out", "run-as", appId, "cat", target]
        : ["adb", "exec-out", "run-as", appId, "cat", target];
    const { execFile } = await import("node:child_process");
    const xml = await new Promise((resolve) => {
        execFile(command[0], command.slice(1), { timeout: 5000 }, (error, stdout) => {
            resolve(error ? "" : stdout);
        });
    });
    const match = /name="token">([^<]+)</.exec(xml);
    cachedToken = match ? match[1] : "";
    return cachedToken;
}

async function request(path, options = {}) {
    const base = bridgeBaseUrl();
    if (!base) {
        throw new Error("MYTV_BRIDGE_URL 未配置");
    }
    const headers = { "content-type": "application/json" };
    const token = await resolveToken();
    if (token) {
        headers.authorization = `Bearer ${token}`;
    }
    if (options.readonly) {
        headers["x-readonly"] = "1";
    }
    const response = await fetch(`${base}${path}`, {
        method: options.method || "GET",
        headers,
        body: options.body === undefined ? undefined : JSON.stringify(options.body),
    });
    const text = await response.text();
    let payload = text;
    try {
        payload = JSON.parse(text);
    } catch {
        // 保留原始文本（诊断包是二进制流时由调用方处理）
    }
    if (!response.ok) {
        throw new Error(`AI Bridge ${path} 返回 ${response.status}: ${text.slice(0, 200)}`);
    }
    return payload;
}

export const bridgeClient = {
    state: () => request(`${BASE_PATH}/state`),
    uiTree: (depth = "visible") => request(`${BASE_PATH}/ui/tree?depth=${encodeURIComponent(depth)}`),
    events: (sinceSeq = 0, limit = 200) =>
        request(`${BASE_PATH}/events?sinceSeq=${sinceSeq}&limit=${limit}`),
    action: (action, args, readonly = false) =>
        request(`${BASE_PATH}/actions`, { method: "POST", body: { action, args }, readonly }),
    runRecipe: (steps) =>
        request(`${BASE_PATH}/recipes/run`, { method: "POST", body: { steps } }),
    diagnosticsBundle: () => request(`${BASE_PATH}/diagnostics/bundle`),
};
