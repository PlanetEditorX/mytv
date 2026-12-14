import { createPrivateKey, createPublicKey, sign, verify } from "node:crypto";
import { sha256 } from "./zip.js";

/**
 * 内容哈希：对 (相对路径, 文件内容) 排序后逐个累加，与签名/时间戳字段无关。
 * @param {{name: string, data: Buffer}[]} entries
 * @returns {string}
 */
export function computeContentHash(entries) {
    const sorted = [...entries].sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
    let acc = "";
    for (const entry of sorted) {
        acc += `${entry.name}\u0000${sha256(entry.data)}\n`;
    }
    return sha256(Buffer.from(acc, "utf8"));
}

/**
 * 签名载荷：id@version#contentHash
 */
export function signingPayload(manifest) {
    return `${manifest.id}@${manifest.version}#${manifest.contentHash}`;
}

/**
 * @param {string} privateKeyPem
 * @param {string} payload
 * @returns {string} "ed25519:<base64>"
 */
export function signPayload(privateKeyPem, payload) {
    const key = createPrivateKey(privateKeyPem);
    const signature = sign(null, Buffer.from(payload, "utf8"), key);
    return `ed25519:${signature.toString("base64")}`;
}

/**
 * @param {string} publicKeyPem
 * @param {string} payload
 * @param {string} signature
 * @returns {boolean}
 */
export function verifyPayload(publicKeyPem, payload, signature) {
    if (!signature.startsWith("ed25519:")) {
        return false;
    }
    const raw = Buffer.from(signature.slice("ed25519:".length), "base64");
    const key = createPublicKey(publicKeyPem);
    return verify(null, Buffer.from(payload, "utf8"), key, raw);
}
