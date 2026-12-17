import { createHash, createPublicKey, verify } from "node:crypto";
import { MarketError } from "./errors.mjs";
import { readZip } from "./zip-read.mjs";

const ID_PATTERN = /^[a-z][a-z0-9]*(\.[a-z0-9]+)+$/;
const VERSION_PATTERN = /^\d+\.\d+\.\d+$/;
const HASH_PATTERN = /^[a-f0-9]{64}$/;
const SIGNATURE_PATTERN = /^ed25519:[A-Za-z0-9+/=]+$/;
const PERMISSION_HOST_PATTERN = /^(\*|(\*\.)?[a-zA-Z0-9-]+(\.[a-zA-Z0-9-]+)+)$/;
const CAPABILITIES = new Set(["search", "detail", "episodes", "play", "recommend", "categories"]);
const MANIFEST_KEYS = new Set([
    "id",
    "name",
    "version",
    "apiVersion",
    "type",
    "description",
    "author",
    "homepage",
    "icon",
    "capabilities",
    "entry",
    "minAppVersion",
    "permissions",
    "signature",
    "signedAt",
    "contentHash",
]);

export function sha256Hex(data) {
    return createHash("sha256").update(data).digest("hex");
}

/** 内容哈希：除 manifest.json 外的文件按路径排序后累加 `name\0sha256\n`，与 plugin-cli 一致。 */
export function computeContentHash(entries) {
    const sorted = [...entries].sort((a, b) => (a.name < b.name ? -1 : a.name > b.name ? 1 : 0));
    let acc = "";
    for (const entry of sorted) {
        acc += `${entry.name}\u0000${sha256Hex(entry.data)}\n`;
    }
    return sha256Hex(Buffer.from(acc, "utf8"));
}

/** 公钥 PEM → App trusted-plugins.json 里登记的 base64（SPKI DER 最后 32 字节）。 */
export function publicKeyId(publicKeyPem) {
    const der = createPublicKey(publicKeyPem).export({ type: "spki", format: "der" });
    return Buffer.from(der).subarray(-32).toString("base64");
}

export function publicKeyFromPrivate(privateKeyPem) {
    return createPublicKey(privateKeyPem).export({ type: "spki", format: "pem" });
}

function isPlainObject(value) {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isSemver(value) {
    return typeof value === "string" && VERSION_PATTERN.test(value);
}

function stringFieldProblem(manifest, key, maxLength) {
    if (!(key in manifest)) {
        return null;
    }
    const value = manifest[key];
    if (typeof value !== "string") {
        return `${key} must be a string`;
    }
    if (maxLength != null && value.length > maxLength) {
        return `${key} too long (max ${maxLength})`;
    }
    return null;
}

function permissionsProblem(permissions) {
    if (!isPlainObject(permissions)) {
        return "permissions must be an object";
    }
    for (const key of Object.keys(permissions)) {
        if (key !== "network" && key !== "cache") {
            return `permissions: unknown field ${key}`;
        }
    }
    if ("cache" in permissions && typeof permissions.cache !== "boolean") {
        return "permissions.cache must be a boolean";
    }
    if ("network" in permissions) {
        const network = permissions.network;
        if (
            !Array.isArray(network) ||
            network.some((host) => typeof host !== "string" || !PERMISSION_HOST_PATTERN.test(host))
        ) {
            return "permissions.network must be an array of host patterns";
        }
        if (new Set(network).size !== network.length) {
            return "permissions.network has duplicates";
        }
    }
    return null;
}

/**
 * 按 sdk/plugin-spec/manifest.schema.json 做校验（不引入 ajv，保持零依赖）。
 * 返回 null 表示通过，否则返回问题描述。
 */
export function manifestProblem(manifest) {
    if (!isPlainObject(manifest)) {
        return "manifest must be a JSON object";
    }
    for (const key of Object.keys(manifest)) {
        if (!MANIFEST_KEYS.has(key)) {
            return `unknown field ${key}`;
        }
    }
    for (const key of [
        "id",
        "name",
        "version",
        "apiVersion",
        "type",
        "capabilities",
        "entry",
        "signature",
        "contentHash",
    ]) {
        if (!(key in manifest)) {
            return `missing field ${key}`;
        }
    }
    if (typeof manifest.id !== "string" || manifest.id.length > 128 || !ID_PATTERN.test(manifest.id)) {
        return "id must match reverse-domain pattern (lowercase letters/digits/dots, no hyphen)";
    }
    if (typeof manifest.name !== "string" || manifest.name.trim().length === 0 || manifest.name.length > 64) {
        return "name must be 1..64 characters";
    }
    if (!isSemver(manifest.version)) {
        return "version must be x.y.z";
    }
    if (manifest.apiVersion !== "1") {
        return 'apiVersion must be "1"';
    }
    if (manifest.type !== "content") {
        return 'type must be "content"';
    }
    if (manifest.entry !== "main.js") {
        return 'entry must be "main.js"';
    }
    const capabilities = manifest.capabilities;
    if (!Array.isArray(capabilities) || capabilities.length === 0) {
        return "capabilities must be a non-empty array";
    }
    if (capabilities.some((item) => typeof item !== "string" || !CAPABILITIES.has(item))) {
        return "capabilities contains unsupported entry";
    }
    if (new Set(capabilities).size !== capabilities.length) {
        return "capabilities has duplicates";
    }
    const optionalProblem =
        stringFieldProblem(manifest, "description", 500) ||
        stringFieldProblem(manifest, "author", 64) ||
        stringFieldProblem(manifest, "homepage", null) ||
        stringFieldProblem(manifest, "icon", null);
    if (optionalProblem) {
        return optionalProblem;
    }
    if ("minAppVersion" in manifest && !isSemver(manifest.minAppVersion)) {
        return "minAppVersion must be x.y.z";
    }
    if ("permissions" in manifest) {
        const problem = permissionsProblem(manifest.permissions);
        if (problem) {
            return problem;
        }
    }
    if (typeof manifest.signature !== "string" || !SIGNATURE_PATTERN.test(manifest.signature)) {
        return "signature missing or malformed";
    }
    if (!Number.isInteger(manifest.signedAt) || manifest.signedAt < 0) {
        return "signedAt must be a non-negative integer";
    }
    if (typeof manifest.contentHash !== "string" || !HASH_PATTERN.test(manifest.contentHash)) {
        return "contentHash must be 64 lowercase hex chars";
    }
    return null;
}

/** 用受信任公钥验证 manifest 签名；载荷 `id@version#contentHash`。 */
export function verifyManifestSignature(publicKeys, manifest, contentHash) {
    const raw = Buffer.from(manifest.signature.slice("ed25519:".length), "base64");
    const payload = Buffer.from(`${manifest.id}@${manifest.version}#${contentHash}`, "utf8");
    return (publicKeys || []).some((publicKeyPem) => {
        try {
            return verify(null, payload, createPublicKey(publicKeyPem), raw);
        } catch {
            return false;
        }
    });
}

/**
 * 校验一个 .tvp 包：zip 结构 → manifest 规则 → contentHash → Ed25519 签名（受信任公钥）。
 * 返回落库所需元数据；任何一步失败抛 [MarketError]。
 */
export function inspectPackage(bytes, { trustedKeys = [], maxBytes = 16 * 1024 * 1024 } = {}) {
    if (!Buffer.isBuffer(bytes) || bytes.length === 0) {
        throw new MarketError("E_PACKAGE_INVALID", "empty package body");
    }
    if (bytes.length > maxBytes) {
        throw new MarketError("E_TOO_LARGE", `package exceeds ${maxBytes} bytes`);
    }
    const entries = readZip(bytes);
    const manifestEntry = entries.find((entry) => entry.name === "manifest.json");
    if (!manifestEntry) {
        throw new MarketError("E_PACKAGE_INVALID", "manifest.json missing");
    }
    let manifest;
    try {
        manifest = JSON.parse(manifestEntry.data.toString("utf8"));
    } catch {
        throw new MarketError("E_PACKAGE_INVALID", "manifest.json is not valid JSON");
    }
    const problem = manifestProblem(manifest);
    if (problem) {
        throw new MarketError("E_PACKAGE_INVALID", `manifest: ${problem}`);
    }
    const contentEntries = entries.filter((entry) => entry.name !== "manifest.json");
    if (!contentEntries.some((entry) => entry.name === manifest.entry)) {
        throw new MarketError("E_PACKAGE_INVALID", `entry file missing: ${manifest.entry}`);
    }
    const contentHash = computeContentHash(contentEntries);
    if (manifest.contentHash !== contentHash) {
        throw new MarketError(
            "E_PACKAGE_INVALID",
            `contentHash mismatch: declared ${manifest.contentHash}, actual ${contentHash}`,
        );
    }
    if (!verifyManifestSignature(trustedKeys, manifest, contentHash)) {
        throw new MarketError("E_PACKAGE_SIG", "manifest signature verification failed");
    }
    return { manifest, sha256: sha256Hex(bytes), size: bytes.length, contentHash };
}
