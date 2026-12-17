import { createPrivateKey, createPublicKey, sign, verify } from "node:crypto";

/** 版本号逐段数字比较（与 MarketIndexCodec.compareVersions 一致）。 */
export function compareVersions(a, b) {
    const left = String(a)
        .split(".")
        .map((part) => Number.parseInt(part, 10) || 0);
    const right = String(b)
        .split(".")
        .map((part) => Number.parseInt(part, 10) || 0);
    const size = Math.max(left.length, right.length);
    for (let i = 0; i < size; i += 1) {
        const diff = (left[i] || 0) - (right[i] || 0);
        if (diff !== 0) {
            return diff;
        }
    }
    return 0;
}

/** 签名载荷，必须与 plugin-cli index 及客户端 MarketIndexCodec.signaturePayload 完全一致。 */
export function marketPayload(index) {
    const lines = ["mytv-market-v1", String(index.schemaVersion), String(index.generatedAt)];
    const sorted = [...index.plugins].sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
    for (const plugin of sorted) {
        lines.push(`${plugin.id}@${plugin.version}#${plugin.sha256}`);
    }
    return lines.join("\n");
}

/** 同一 id 取版本号最大的条目（数字逐段比较），与客户端 MarketIndexCodec.best 一致。 */
export function bestByPlugin(entries) {
    const best = new Map();
    for (const entry of entries) {
        const current = best.get(entry.id);
        if (!current || compareVersions(entry.version, current.version) > 0) {
            best.set(entry.id, entry);
        }
    }
    return [...best.values()].sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
}

/** 用公钥验证索引签名（与客户端 MarketIndexCodec + trusted-plugins 行为一致）。 */
export function verifyIndexSignature(publicKeyPem, index) {
    const signature = index?.signature;
    if (typeof signature !== "string" || !signature.startsWith("ed25519:")) {
        return false;
    }
    try {
        const raw = Buffer.from(signature.slice("ed25519:".length), "base64");
        return verify(null, Buffer.from(marketPayload(index), "utf8"), createPublicKey(publicKeyPem), raw);
    } catch {
        return false;
    }
}

/**
 * 生成签名索引：每个 id 只收录最高版本；download 为相对索引地址的 `packages/<id>-<version>.tvp`
 * （raw.githubusercontent / jsDelivr / GitHub Pages 都按索引 URL 解析）。
 */
export function buildIndex(entries, { generatedAt, privateKeyPem }) {
    const plugins = bestByPlugin(entries).map((entry) => ({
        id: entry.id,
        name: entry.name,
        version: entry.version,
        description: entry.description || "",
        download: `packages/${entry.id}-${entry.version}.tvp`,
        sha256: entry.sha256,
        size: entry.size,
        contentHash: entry.contentHash,
    }));
    const index = { schemaVersion: 1, generatedAt, plugins };
    const key = createPrivateKey(privateKeyPem);
    index.signature = `ed25519:${sign(null, Buffer.from(marketPayload(index), "utf8"), key).toString("base64")}`;
    return index;
}
