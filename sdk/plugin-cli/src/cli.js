import { generateKeyPairSync } from "node:crypto";
import { mkdir, readFile, readdir, stat, unlink, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { collectFiles, readJson, SPEC_DIR, validateManifest } from "./manifest.js";
import { createMockContext } from "./mock-core.js";
import { computeContentHash, signPayload, signingPayload, verifyPayload } from "./sign.js";
import { buildZip, sha256 } from "./zip.js";

const USAGE = `mytv-plugin <command>

命令：
  new <plugin-id> [--dir <目录>] [--name <显示名>]
  test <插件目录>
  pack <插件目录> --key <ed25519私钥pem> [--out <输出目录>] [--pub <公钥pem>]
  index <集合目录> --key <ed25519私钥pem> [--base <下载前缀URL>] [--out <输出目录>]
  keygen [--out <目录>]

示例：
  mytv-plugin keygen --out ~/.mytv
  mytv-plugin new com.mytv.demo --dir ./plugins/demo --name 示例源
  mytv-plugin test ./plugins/demo
  mytv-plugin pack ./plugins/demo --key ~/.mytv/plugin-signing.pem --pub ~/.mytv/plugin-signing.pub.pem
`;

export async function run(argv) {
    const [command, ...rest] = argv;
    if (!command || command === "-h" || command === "--help") {
        console.log(USAGE);
        return;
    }
    if (command === "new") {
        await commandNew(rest);
        return;
    }
    if (command === "test") {
        await commandTest(rest);
        return;
    }
    if (command === "pack") {
        await commandPack(rest);
        return;
    }
    if (command === "keygen") {
        await commandKeygen(rest);
        return;
    }
    if (command === "index") {
        await commandIndex(rest);
        return;
    }
    throw new Error(`未知命令: ${command}\n\n${USAGE}`);
}

/**
 * 插件入口是 .js 的 ESM，但所在目录没有 package.json 声明 type=module，
 * Node 会按 CommonJS 解析。此处复制为临时 .mjs 再导入。
 * 约定：P0 插件为单文件入口，不支持相对 import。
 */
async function loadEntryAsModule(entryPath) {
    const source = await readFile(entryPath, "utf8");
    const tmpFile = path.join(os.tmpdir(), `mytv-plugin-${process.pid}-${Date.now()}.mjs`);
    await writeFile(tmpFile, source);
    return pathToFileURL(tmpFile).href;
}

function parseFlags(args) {    const positional = [];
    const flags = {};
    for (let i = 0; i < args.length; i += 1) {
        const arg = args[i];
        if (arg.startsWith("--")) {
            const key = arg.slice(2);
            const value = args[i + 1];
            if (value === undefined || value.startsWith("--")) {
                throw new Error(`参数 --${key} 缺少值`);
            }
            flags[key] = value;
            i += 1;
        } else {
            positional.push(arg);
        }
    }
    return { positional, flags };
}

const MANIFEST_TEMPLATE = (id, name) => ({
    id,
    name,
    version: "0.1.0",
    apiVersion: "1",
    type: "content",
    description: "",
    capabilities: ["search", "detail", "episodes", "play"],
    entry: "main.js",
    permissions: { network: [], cache: false },
});

const MAIN_TEMPLATE = `export async function search(ctx, { keyword, page }) {
    ctx.log.info(\`search keyword=\${keyword} page=\${page}\`);
    return { items: [], hasMore: false };
}

export async function detail(ctx, { id }) {
    return { id, title: id };
}

export async function episodes(ctx, { id }) {
    return { episodes: [] };
}

export async function play(ctx, { id, episode }) {
    return { url: \`https://example.com/\${id}/\${episode ?? 0}.m3u8\` };
}
`;

const README_TEMPLATE = (id, name) => `# ${name}（${id}）

mytv 内容插件。

## 开发

\`\`\`bash
# 本地跑通（schema 校验 + mock core 调用）
mytv-plugin test .

# 打包签名
mytv-plugin pack . --key ~/.mytv/plugin-signing.pem
\`\`\`

## 结构

- \`manifest.json\`：元数据与权限（见 sdk/plugin-spec/manifest.schema.json）
- \`main.js\`：按 capabilities 导出函数（见 plugin-api.d.ts）
- \`fixtures/mock.json\`：本地测试用的 HTTP 响应
`;

async function commandNew(args) {
    const { positional, flags } = parseFlags(args);
    const id = positional[0];
    if (!id) {
        throw new Error("new 需要插件 id，例如 com.mytv.demo");
    }
    if (!/^[a-z][a-z0-9]*(\.[a-z0-9]+)+$/.test(id)) {
        throw new Error(`插件 id 不合法: ${id}（需反向域名式小写，如 com.mytv.demo）`);
    }
    const dir = path.resolve(flags.dir || `./plugins/${id.split(".").pop()}`);
    const name = flags.name || id.split(".").pop();

    await mkdir(path.join(dir, "fixtures"), { recursive: true });
    await mkdir(path.join(dir, "assets"), { recursive: true });
    await writeFile(path.join(dir, "manifest.json"), `${JSON.stringify(MANIFEST_TEMPLATE(id, name), null, 2)}\n`);
    await writeFile(path.join(dir, "main.js"), MAIN_TEMPLATE);
    await writeFile(path.join(dir, "README.md"), README_TEMPLATE(id, name));
    await writeFile(
        path.join(dir, "fixtures", "mock.json"),
        `${JSON.stringify({ http: {}, cache: {} }, null, 2)}\n`,
    );
    const apiTypes = await readFile(path.join(SPEC_DIR, "api.d.ts"), "utf8");
    await writeFile(path.join(dir, "plugin-api.d.ts"), apiTypes);

    const check = await validateManifest(JSON.parse(await readFile(path.join(dir, "manifest.json"), "utf8")));
    if (!check.ok) {
        throw new Error(`生成的 manifest 未通过 schema 校验: ${check.message}`);
    }
    console.log(`已创建插件脚手架: ${dir}`);
}

const RESULT_CHECKS = {
    search(result) {
        if (!result || !Array.isArray(result.items)) {
            return "search 必须返回 { items: MediaItem[], hasMore?: boolean }";
        }
        return null;
    },
    recommend(result) {
        if (!result || !Array.isArray(result.items)) {
            return "recommend 必须返回 { items: MediaItem[], hasMore?: boolean }";
        }
        return null;
    },
    detail(result) {
        if (!result || typeof result.id !== "string" || typeof result.title !== "string") {
            return "detail 必须返回 { id, title, ... }";
        }
        return null;
    },
    episodes(result) {
        if (!result || !Array.isArray(result.episodes)) {
            return "episodes 必须返回 { episodes: Episode[] }";
        }
        return null;
    },
    play(result) {
        if (!result || typeof result.url !== "string" || result.url.length === 0) {
            return "play 必须返回 { url: string }";
        }
        return null;
    },
    categories(result) {
        if (!result || !Array.isArray(result.categories)) {
            return "categories 必须返回 { categories: string[] }";
        }
        return null;
    },
};

const DEFAULT_ARGS = {
    search: { keyword: "测试", page: 1 },
    recommend: { type: "movie", page: 1 },
    detail: { id: "1" },
    episodes: { id: "1" },
    play: { id: "1", episode: 1 },
    categories: {},
};

async function commandTest(args) {
    const { positional } = parseFlags(args);
    const dir = path.resolve(positional[0] || ".");
    const manifest = await readJson(path.join(dir, "manifest.json"));

    const check = await validateManifest(manifest);
    if (!check.ok) {
        throw new Error(`manifest.json 未通过 schema 校验: ${check.message}`);
    }
    console.log(`manifest OK: ${manifest.id}@${manifest.version} [${manifest.capabilities.join(", ")}]`);

    let fixtures = { http: {}, cache: {} };
    try {
        fixtures = await readJson(path.join(dir, "fixtures", "mock.json"));
    } catch {
        console.log("提示：未找到 fixtures/mock.json，使用空 fixture");
    }
    let customArgs = {};
    try {
        customArgs = await readJson(path.join(dir, "fixtures", "args.json"));
    } catch {
        // 可选：fixtures/args.json 覆盖默认调用参数
    }

    const logs = [];
    const ctx = createMockContext({ fixtures, logs });
    const moduleUrl = await loadEntryAsModule(path.join(dir, manifest.entry));
    let plugin;
    try {
        plugin = await import(moduleUrl);
    } finally {
        await unlink(moduleUrl).catch(() => {});
    }

    let failed = 0;
    for (const capability of manifest.capabilities) {
        const fn = plugin[capability];
        if (typeof fn !== "function") {
            console.error(`  FAIL ${capability}: 未导出该函数`);
            failed += 1;
            continue;
        }
        try {
            const result = await fn(ctx, { ...DEFAULT_ARGS[capability], ...(customArgs[capability] || {}) });
            const problem = RESULT_CHECKS[capability] ? RESULT_CHECKS[capability](result) : null;
            if (problem) {
                console.error(`  FAIL ${capability}: ${problem}`);
                failed += 1;
            } else {
                console.log(`  PASS ${capability}`);
            }
        } catch (error) {
            console.error(`  FAIL ${capability}: ${error.message}`);
            failed += 1;
        }
    }

    if (logs.length > 0) {
        console.log(`\n调用日志（${logs.length} 条）:`);
        logs.slice(0, 20).forEach((line) => console.log(`  - ${line}`));
    }

    if (failed > 0) {
        throw new Error(`${failed} 个 capability 未通过`);
    }
    console.log(`\n全部通过（${manifest.capabilities.length} 个 capability）`);
}

async function commandKeygen(args) {
    const { flags } = parseFlags(args);
    const outDir = path.resolve(flags.out || path.join(os.homedir(), ".mytv"));
    const privPath = path.join(outDir, "plugin-signing.pem");
    const pubPath = path.join(outDir, "plugin-signing.pub.pem");
    try {
        await readFile(privPath, "utf8");
        console.log(`密钥已存在，未覆盖：${privPath}`);
        return;
    } catch {
        // 继续生成
    }
    await mkdir(outDir, { recursive: true });
    const { privateKey, publicKey } = generateKeyPairSync("ed25519");
    await writeFile(privPath, privateKey.export({ type: "pkcs8", format: "pem" }), { mode: 0o600 });
    await writeFile(pubPath, publicKey.export({ type: "spki", format: "pem" }), { mode: 0o644 });
    console.log(`已生成 Ed25519 密钥：\n  私钥 ${privPath}\n  公钥 ${pubPath}`);
    console.log("私钥切勿入库或分享；公钥登记到插件仓库索引。");
}

async function commandPack(args) {
    const { positional, flags } = parseFlags(args);
    const dir = path.resolve(positional[0] || ".");
    if (!flags.key) {
        throw new Error("pack 需要 --key <ed25519 私钥 pem>");
    }

    const manifest = await readJson(path.join(dir, "manifest.json"));
    delete manifest.signature;
    delete manifest.signedAt;
    delete manifest.contentHash;

    const check = await validateManifest(manifest);
    if (!check.ok) {
        throw new Error(`manifest.json 未通过 schema 校验: ${check.message}`);
    }

    const files = await collectFiles(dir, { exclude: ["manifest.json"] });
    if (!files.some((file) => file.name === manifest.entry)) {
        throw new Error(`包内缺少入口文件 ${manifest.entry}`);
    }

    manifest.contentHash = computeContentHash(files);
    manifest.signedAt = Date.now();
    const privateKey = await readFile(flags.key, "utf8");
    manifest.signature = signPayload(privateKey, signingPayload(manifest));

    const entries = [
        { name: "manifest.json", data: Buffer.from(`${JSON.stringify(manifest, null, 2)}\n`, "utf8") },
        ...files.map((file) => ({ name: file.name, data: file.data })),
    ];

    const outDir = path.resolve(flags.out || path.join(dir, "dist"));
    await mkdir(outDir, { recursive: true });
    const outFile = path.join(outDir, `${manifest.id}-${manifest.version}.tvp`);
    const packageBytes = buildZip(entries);
    await writeFile(outFile, packageBytes);

    const entryFile = path.join(outDir, `${manifest.id}-${manifest.version}.entry.json`);
    const marketEntry = {
        id: manifest.id,
        name: manifest.name,
        version: manifest.version,
        description: manifest.description || "",
        download: path.basename(outFile),
        sha256: sha256(packageBytes),
        size: packageBytes.length,
        contentHash: manifest.contentHash,
    };
    await writeFile(entryFile, `${JSON.stringify(marketEntry, null, 2)}\n`);

    console.log(`已打包：${outFile}`);
    console.log(`  contentHash: ${manifest.contentHash}`);
    console.log(`  signature:   ${manifest.signature.slice(0, 24)}...`);
    console.log(`  条目 ${entries.length} 个，大小 ${packageBytes.length} 字节`);
    console.log(`  市场条目：${entryFile}`);
    if (flags.pub) {
        const publicKey = await readFile(flags.pub, "utf8");
        const valid = verifyPayload(publicKey, signingPayload(manifest), manifest.signature);
        console.log(`  验签: ${valid ? "通过" : "失败"}`);
    }
}

function compareVersion(a, b) {
    const left = String(a).split(".").map((x) => Number.parseInt(x, 10) || 0);
    const right = String(b).split(".").map((x) => Number.parseInt(x, 10) || 0);
    const size = Math.max(left.length, right.length);
    for (let i = 0; i < size; i += 1) {
        const diff = (left[i] || 0) - (right[i] || 0);
        if (diff !== 0) {
            return diff;
        }
    }
    return 0;
}

async function findEntryFiles(root) {
    const results = [];
    async function walk(current) {
        const names = await readdir(current);
        for (const name of names.sort()) {
            if (name === "node_modules" || name === ".git" || name.startsWith(".")) {
                continue;
            }
            const absolute = path.join(current, name);
            const info = await stat(absolute);
            if (info.isDirectory()) {
                await walk(absolute);
            } else if (name.endsWith(".entry.json")) {
                results.push(absolute);
            }
        }
    }
    await walk(root);
    return results;
}

function marketPayload(index) {
    const lines = ["mytv-market-v1", String(index.schemaVersion), String(index.generatedAt)];
    const sorted = [...index.plugins].sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
    for (const plugin of sorted) {
        lines.push(`${plugin.id}@${plugin.version}#${plugin.sha256}`);
    }
    return lines.join("\n");
}

async function commandIndex(args) {
    const { positional, flags } = parseFlags(args);
    const root = path.resolve(positional[0] || ".");
    if (!flags.key) {
        throw new Error("index 需要 --key <ed25519 私钥 pem>");
    }
    const entries = [];
    for (const file of await findEntryFiles(root)) {
        const entry = JSON.parse(await readFile(file, "utf8"));
        entries.push(entry);
    }
    if (entries.length === 0) {
        throw new Error("没有找到 *.entry.json，请先执行 pack");
    }

    const best = new Map();
    for (const entry of entries) {
        const current = best.get(entry.id);
        if (!current || compareVersion(entry.version, current.version) > 0) {
            best.set(entry.id, entry);
        }
    }
    const base = (flags.base || "").trim().replace(/\/+$/, "");
    const plugins = [...best.values()]
        .sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
        .map((entry) => ({
            id: entry.id,
            name: entry.name,
            version: entry.version,
            description: entry.description || "",
            download: base ? `${base}/${entry.download}` : entry.download,
            sha256: entry.sha256,
            size: entry.size,
            contentHash: entry.contentHash,
        }));

    const index = {
        schemaVersion: 1,
        generatedAt: Date.now(),
        plugins,
    };
    const privateKey = await readFile(flags.key, "utf8");
    index.signature = signPayload(privateKey, marketPayload(index));

    const outDir = path.resolve(flags.out || root);
    await mkdir(outDir, { recursive: true });
    const outFile = path.join(outDir, "index.json");
    await writeFile(outFile, `${JSON.stringify(index, null, 2)}\n`);
    console.log(`已生成市场索引：${outFile}`);
    console.log(`  插件 ${plugins.length} 个：${plugins.map((p) => `${p.id}@${p.version}`).join(", ")}`);
    console.log(`  signature: ${index.signature.slice(0, 24)}...`);
}
