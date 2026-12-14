const BASE_PATH = "/v1";

export function bridgeBaseUrl() {
    return process.env.MYTV_BRIDGE_URL || "";
}

export function bridgeToken() {
    return process.env.MYTV_BRIDGE_TOKEN || "";
}

export function isBridgeConfigured() {
    return bridgeBaseUrl().length > 0;
}

async function request(path, options = {}) {
    const base = bridgeBaseUrl();
    if (!base) {
        throw new Error("MYTV_BRIDGE_URL 未配置");
    }
    const headers = { "content-type": "application/json" };
    const token = bridgeToken();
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
