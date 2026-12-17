#!/usr/bin/env node
import { mkdir, mkdtemp, readdir, readFile, rename, rm, stat, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { MarketError } from "./lib/errors.mjs";
import { bestByPlugin, buildIndex, verifyIndexSignature } from "./lib/index.mjs";
import { inspectPackage, publicKeyFromPrivate, publicKeyId, sha256Hex } from "./lib/package.mjs";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(SCRIPT_DIR, "../..");
const DEFAULT_OUT = path.join(REPO_ROOT, "market");
const DEFAULT_TRUSTED = path.join(REPO_ROOT, "apps/android-tv/src/main/assets/trusted-plugins.json");

function pluginFingerprint(index) {
    if (!Array.isArray(index?.plugins)) {
        return "";
    }
    return index.plugins
        .map(
            (plugin) =>
                `${plugin.id}@${plugin.version}#${plugin.sha256}#${plugin.size}#${plugin.contentHash}` +
                `#${plugin.download}#${plugin.name}#${plugin.description}`,
        )
        .sort()
        .join("\n");
}

async function readExistingIndex(outDir) {
    try {
        return JSON.parse(await readFile(path.join(outDir, "index.json"), "utf8"));
    } catch {
        return null;
    }
}

async function swapDirectory(tmpDir, outDir) {
    let hasExisting = true;
    try {
        await stat(outDir);
    } catch {
        hasExisting = false;
    }
    if (!hasExisting) {
        await rename(tmpDir, outDir);
        return;
    }
    const backup = `${tmpDir}-old`;
    await rename(outDir, backup);
    try {
        await rename(tmpDir, outDir);
    } catch (error) {
        await rename(backup, outDir).catch(() => {});
        throw error;
    }
    await rm(backup, { recursive: true, force: true });
}

/**
 * 校验 fromDir 下全部 .tvp（zip / manifest / contentHash / Ed25519），生成静态市场目录：
 *   <outDir>/index.json            签名索引（每个 id 取最高版本，download 为相对路径 packages/<id>-<version>.tvp）
 *   <outDir>/packages/<id>-<version>.tvp
 * 输出目录整体临时生成后原子替换；若插件集合未变化则复用已有 index.json（不刷新 generatedAt/签名）。
 */
export async function buildMarket({
    fromDir,
    outDir,
    privateKeyPem,
    trustedKeyIds,
    now = Date.now,
    maxPackageBytes = 16 * 1024 * 1024,
}) {
    if (!fromDir || !outDir) {
        throw new Error("fromDir 与 outDir 不能为空");
    }
    if (!privateKeyPem) {
        throw new Error("缺少签名私钥");
    }
    const publicKeyPem = publicKeyFromPrivate(privateKeyPem);
    const keyId = publicKeyId(publicKeyPem);
    if (Array.isArray(trustedKeyIds) && !trustedKeyIds.includes(keyId)) {
        throw new MarketError(
            "E_KEY_UNTRUSTED",
            `签名私钥对应公钥 ${keyId} 不在 App 信任根 trusted-plugins.json 中，拒绝生成客户端无法验证的索引`,
        );
    }

    const names = (await readdir(fromDir).catch(() => []))
        .filter((name) => name.endsWith(".tvp"))
        .sort();
    if (names.length === 0) {
        throw new MarketError("E_NO_PACKAGES", `没有找到 .tvp 包：${fromDir}`);
    }

    const entries = [];
    const seen = new Map();
    for (const name of names) {
        const bytes = await readFile(path.join(fromDir, name));
        let inspected;
        try {
            inspected = inspectPackage(bytes, { trustedKeys: [publicKeyPem], maxBytes: maxPackageBytes });
        } catch (error) {
            if (error instanceof MarketError) {
                throw new MarketError(error.code, `${name}: ${error.message}`);
            }
            throw error;
        }
        const { manifest, sha256, size, contentHash } = inspected;
        const key = `${manifest.id}@${manifest.version}`;
        if (seen.has(key)) {
            throw new MarketError("E_DUPLICATE", `重复的插件版本 ${key}：${seen.get(key)} 与 ${name}`);
        }
        seen.set(key, name);
        entries.push({
            id: manifest.id,
            name: manifest.name,
            version: manifest.version,
            description: manifest.description || "",
            sha256,
            size,
            contentHash,
            bytes,
        });
    }

    const existing = await readExistingIndex(outDir);
    const priorByKey = new Map(
        (Array.isArray(existing?.plugins) ? existing.plugins : []).map((plugin) => [
            `${plugin.id}@${plugin.version}`,
            plugin,
        ]),
    );
    // 同版本且 contentHash 相同 → 沿用已有包字节：重打包只改了 signedAt/签名，避免每次发布都抖动 sha256 与索引
    for (const entry of entries) {
        const prior = priorByKey.get(`${entry.id}@${entry.version}`);
        if (!prior || prior.contentHash !== entry.contentHash) {
            continue;
        }
        try {
            const priorBytes = await readFile(path.join(outDir, "packages", `${entry.id}-${entry.version}.tvp`));
            if (priorBytes.length === prior.size && sha256Hex(priorBytes) === prior.sha256) {
                entry.bytes = priorBytes;
                entry.sha256 = prior.sha256;
                entry.size = prior.size;
            }
        } catch {
            // 旧包文件不存在 → 使用本次新包
        }
    }

    const best = bestByPlugin(entries);
    const fresh = buildIndex(best, { generatedAt: now(), privateKeyPem });
    const reuse =
        existing &&
        existing.schemaVersion === 1 &&
        pluginFingerprint(existing) === pluginFingerprint(fresh) &&
        verifyIndexSignature(publicKeyPem, existing);
    const index = reuse ? existing : fresh;

    const parent = path.dirname(outDir);
    await mkdir(parent, { recursive: true });
    const tmpDir = await mkdtemp(path.join(parent, ".market-build-"));
    try {
        await mkdir(path.join(tmpDir, "packages"), { recursive: true });
        await writeFile(path.join(tmpDir, "index.json"), `${JSON.stringify(index, null, 2)}\n`);
        for (const entry of best) {
            await writeFile(path.join(tmpDir, "packages", `${entry.id}-${entry.version}.tvp`), entry.bytes);
        }
        await swapDirectory(tmpDir, outDir);
    } catch (error) {
        await rm(tmpDir, { recursive: true, force: true }).catch(() => {});
        throw error;
    }

    return {
        outDir,
        index,
        changed: !reuse,
        plugins: best.map((entry) => ({
            id: entry.id,
            version: entry.version,
            sha256: entry.sha256,
            size: entry.size,
            contentHash: entry.contentHash,
            file: path.join(outDir, "packages", `${entry.id}-${entry.version}.tvp`),
        })),
    };
}

function parseArgs(argv) {
    const result = {};
    for (let i = 0; i < argv.length; i += 1) {
        const token = argv[i];
        if (!token.startsWith("--")) {
            throw new Error(`unexpected argument: ${token}`);
        }
        const key = token.slice(2);
        if (key === "help") {
            result.help = "true";
            continue;
        }
        const next = argv[i + 1];
        if (next === undefined || next.startsWith("--")) {
            throw new Error(`missing value for --${key}`);
        }
        result[key] = next;
        i += 1;
    }
    return result;
}

function usage() {
    return [
        "用法: node tools/market/build.mjs --key <签名私钥pem> --from <含 .tvp 的目录> [--out <目录>] [--trusted <trusted-plugins.json>]",
        "",
        "  --key      Ed25519 私钥 PEM（plugin-cli keygen 生成）",
        "  --from     已打包签名的 .tvp 所在目录（plugin-cli pack --out 的输出）",
        "  --out      输出目录，默认 <repo>/market（index.json + packages/）",
        "  --trusted  App 信任根，默认 apps/android-tv/src/main/assets/trusted-plugins.json（私钥公钥不在其中则拒绝构建）",
        "  --now      覆盖 generatedAt（毫秒时间戳，测试/复现用）",
    ].join("\n");
}

async function main() {
    const args = parseArgs(process.argv.slice(2));
    if (args.help === "true") {
        console.log(usage());
        return;
    }
    if (!args.key) {
        throw new Error(`缺少 --key\n${usage()}`);
    }
    if (!args.from) {
        throw new Error(`缺少 --from\n${usage()}`);
    }
    const keyPath = args.key;
    const fromDir = path.resolve(args.from);
    const outDir = path.resolve(args.out || DEFAULT_OUT);
    const trustedPath = path.resolve(args.trusted || DEFAULT_TRUSTED);
    const privateKeyPem = await readFile(keyPath, "utf8");
    const trusted = JSON.parse(await readFile(trustedPath, "utf8"));
    const trustedKeyIds = Array.isArray(trusted.keys) ? trusted.keys : [];
    const fixedNow = args.now ? Number(args.now) : null;
    if (fixedNow !== null && !Number.isFinite(fixedNow)) {
        throw new Error("--now 必须是毫秒时间戳");
    }
    const now = fixedNow !== null ? () => fixedNow : Date.now;

    const result = await buildMarket({ fromDir, outDir, privateKeyPem, trustedKeyIds, now });
    console.log("[market] 插件 " + result.plugins.length + " 个：");
    for (const plugin of result.plugins) {
        console.log(`  - ${plugin.id}@${plugin.version}  ${plugin.size} 字节  sha256=${plugin.sha256.slice(0, 16)}…`);
    }
    if (result.changed) {
        console.log(
            `[market] 索引已更新 generatedAt=${result.index.generatedAt} signature=${result.index.signature.slice(0, 24)}…`,
        );
    } else {
        console.log(
            `[market] 插件集合未变化，复用已有索引 generatedAt=${result.index.generatedAt} signature=${result.index.signature.slice(0, 24)}…`,
        );
    }
    console.log(`[market] 输出目录：${outDir}`);
}

const invokedPath = process.argv[1] ? path.resolve(process.argv[1]) : "";
if (invokedPath === fileURLToPath(import.meta.url)) {
    main().catch((error) => {
        console.error(`[market] 失败：${error?.message || error}`);
        process.exit(1);
    });
}
