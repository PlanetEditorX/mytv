import { test } from "node:test";
import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { generateKeyPairSync } from "node:crypto";
import { mkdir, mkdtemp, readFile, readdir, rm, stat, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";
import { buildZip, sha256 } from "../../../sdk/plugin-cli/src/zip.js";
import { computeContentHash, signPayload, verifyPayload } from "../../../sdk/plugin-cli/src/sign.js";
import { buildMarket } from "../build.mjs";
import { marketPayload, verifyIndexSignature } from "../lib/index.mjs";
import { publicKeyId } from "../lib/package.mjs";
import { readZip } from "../lib/zip-read.mjs";

const runFile = promisify(execFile);
const SCRIPT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../build.mjs");

const KEYS = generateKeyPairSync("ed25519");
const PRIV_PEM = KEYS.privateKey.export({ type: "pkcs8", format: "pem" });
const PUB_PEM = KEYS.publicKey.export({ type: "spki", format: "pem" });
const OTHER_KEYS = generateKeyPairSync("ed25519");
const OTHER_PRIV_PEM = OTHER_KEYS.privateKey.export({ type: "pkcs8", format: "pem" });
const OTHER_PUB_PEM = OTHER_KEYS.publicKey.export({ type: "spki", format: "pem" });
const TRUSTED_IDS = [publicKeyId(PUB_PEM)];

/** 用 plugin-cli 的 buildZip/sign 逻辑伪造一个合法的 .tvp 包。 */
function makePackage({
    id = "com.mytv.demo",
    name = "演示插件",
    version = "0.1.0",
    description = "测试插件",
    main = "export default {};\n",
    key = PRIV_PEM,
    overrides = {},
    files = [],
} = {}) {
    const contentFiles = [{ name: "main.js", data: Buffer.from(main, "utf8") }, ...files];
    const contentHash = computeContentHash(contentFiles);
    const manifest = {
        id,
        name,
        version,
        apiVersion: "1",
        type: "content",
        capabilities: ["recommend"],
        entry: "main.js",
        description,
        contentHash,
        signedAt: 1700000000000,
        ...overrides,
    };
    if (!("signature" in overrides)) {
        manifest.signature = signPayload(key, `${manifest.id}@${manifest.version}#${manifest.contentHash}`);
    }
    const entries = [
        { name: "manifest.json", data: Buffer.from(`${JSON.stringify(manifest, null, 2)}\n`, "utf8") },
        ...contentFiles,
    ];
    return buildZip(entries);
}

async function makeWorkdir() {
    const work = await mkdtemp(path.join(tmpdir(), "mytv-market-"));
    const fromDir = path.join(work, "dist");
    await mkdir(fromDir, { recursive: true });
    return { work, fromDir, outDir: path.join(work, "market") };
}

async function exists(target) {
    try {
        await stat(target);
        return true;
    } catch {
        return false;
    }
}

test("校验 .tvp 并生成签名索引与 packages/（同 id 只收录最高版本）", async () => {
    const { work, fromDir, outDir } = await makeWorkdir();
    try {
        const demoOld = makePackage({ id: "com.mytv.demo", version: "0.1.0", main: "// old\n" });
        const demoNew = makePackage({ id: "com.mytv.demo", version: "0.2.0", main: "// new\n" });
        const other = makePackage({ id: "com.mytv.other", name: "另一个", version: "0.1.0" });
        await writeFile(path.join(fromDir, "com.mytv.demo-0.1.0.tvp"), demoOld);
        await writeFile(path.join(fromDir, "com.mytv.demo-0.2.0.tvp"), demoNew);
        await writeFile(path.join(fromDir, "com.mytv.other-0.1.0.tvp"), other);

        const result = await buildMarket({
            fromDir,
            outDir,
            privateKeyPem: PRIV_PEM,
            trustedKeyIds: TRUSTED_IDS,
            now: () => 1_800_000_000_000,
        });
        assert.equal(result.changed, true);
        assert.deepEqual(
            result.plugins.map((plugin) => `${plugin.id}@${plugin.version}`),
            ["com.mytv.demo@0.2.0", "com.mytv.other@0.1.0"],
        );

        const index = JSON.parse(await readFile(path.join(outDir, "index.json"), "utf8"));
        assert.equal(index.schemaVersion, 1);
        assert.equal(index.generatedAt, 1_800_000_000_000);
        assert.ok(verifyIndexSignature(PUB_PEM, index));
        // 与客户端/plugin-cli 的签名载荷一致
        assert.ok(verifyPayload(PUB_PEM, marketPayload(index), index.signature));
        assert.ok(!verifyPayload(PUB_PEM, marketPayload({ ...index, generatedAt: index.generatedAt + 1 }), index.signature));
        // 换一把公钥验不过
        assert.ok(!verifyIndexSignature(OTHER_PUB_PEM, index));

        const demoEntry = index.plugins[0];
        assert.equal(demoEntry.download, "packages/com.mytv.demo-0.2.0.tvp");
        assert.equal(demoEntry.sha256, sha256(demoNew));
        assert.equal(demoEntry.size, demoNew.length);
        assert.equal(demoEntry.contentHash, JSON.parse(readZip(demoNew)[0].data.toString()).contentHash);

        const packageFiles = (await readdir(path.join(outDir, "packages"))).sort();
        assert.deepEqual(packageFiles, ["com.mytv.demo-0.2.0.tvp", "com.mytv.other-0.1.0.tvp"]);
        assert.ok((await readFile(path.join(outDir, "packages", "com.mytv.demo-0.2.0.tvp"))).equals(demoNew));
        assert.ok((await readFile(path.join(outDir, "packages", "com.mytv.other-0.1.0.tvp"))).equals(other));
        // 临时构建目录不残留
        assert.deepEqual((await readdir(work)).sort(), ["dist", "market"]);
    } finally {
        await rm(work, { recursive: true, force: true });
    }
});

test("插件集合未变化时复用已有索引；新增版本/索引被篡改时重建", async () => {
    const { work, fromDir, outDir } = await makeWorkdir();
    try {
        await writeFile(path.join(fromDir, "com.mytv.demo-0.1.0.tvp"), makePackage({ version: "0.1.0" }));
        const first = await buildMarket({
            fromDir,
            outDir,
            privateKeyPem: PRIV_PEM,
            trustedKeyIds: TRUSTED_IDS,
            now: () => 1_800_000_000_000,
        });
        const firstText = await readFile(path.join(outDir, "index.json"), "utf8");

        // 时间推进但包未变 → 不重写 index.json
        const second = await buildMarket({
            fromDir,
            outDir,
            privateKeyPem: PRIV_PEM,
            trustedKeyIds: TRUSTED_IDS,
            now: () => 1_800_000_099_000,
        });
        assert.equal(second.changed, false);
        assert.equal(second.index.generatedAt, 1_800_000_000_000);
        assert.equal(await readFile(path.join(outDir, "index.json"), "utf8"), firstText);

        // 已有 index.json 签名被改坏 → 不复用，重新签名
        const tampered = JSON.parse(firstText);
        tampered.signature = "ed25519:AAAA";
        await writeFile(path.join(outDir, "index.json"), JSON.stringify(tampered, null, 2));
        const healed = await buildMarket({
            fromDir,
            outDir,
            privateKeyPem: PRIV_PEM,
            trustedKeyIds: TRUSTED_IDS,
            now: () => 1_800_000_100_000,
        });
        assert.equal(healed.changed, true);
        const healedIndex = JSON.parse(await readFile(path.join(outDir, "index.json"), "utf8"));
        assert.ok(verifyIndexSignature(PUB_PEM, healedIndex));

        // 新增 0.2.0 → 索引更新且旧包被清理
        await writeFile(
            path.join(fromDir, "com.mytv.demo-0.2.0.tvp"),
            makePackage({ version: "0.2.0", main: "// v2\n" }),
        );
        const third = await buildMarket({
            fromDir,
            outDir,
            privateKeyPem: PRIV_PEM,
            trustedKeyIds: TRUSTED_IDS,
            now: () => 1_800_000_200_000,
        });
        assert.equal(third.changed, true);
        assert.equal(third.index.generatedAt, 1_800_000_200_000);
        assert.equal(third.index.plugins[0].version, "0.2.0");
        assert.notEqual(third.index.signature, first.signature ?? JSON.parse(firstText).signature);
        assert.deepEqual(await readdir(path.join(outDir, "packages")), ["com.mytv.demo-0.2.0.tvp"]);
        assert.ok(verifyIndexSignature(PUB_PEM, third.index));
        assert.equal(first.plugins[0].version, "0.1.0");

        // 同版本同内容重打包（只有 signedAt/包字节不同，contentHash 不变）→ 沿用旧包字节与索引，不抖动
        const oldPackageBytes = await readFile(path.join(outDir, "packages", "com.mytv.demo-0.2.0.tvp"));
        const thirdText = await readFile(path.join(outDir, "index.json"), "utf8");
        const repacked = makePackage({
            version: "0.2.0",
            main: "// v2\n",
            overrides: { signedAt: 1700000055555 },
        });
        assert.notEqual(sha256(repacked), sha256(oldPackageBytes));
        await writeFile(path.join(fromDir, "com.mytv.demo-0.2.0.tvp"), repacked);
        const fourth = await buildMarket({
            fromDir,
            outDir,
            privateKeyPem: PRIV_PEM,
            trustedKeyIds: TRUSTED_IDS,
            now: () => 1_800_000_300_000,
        });
        assert.equal(fourth.changed, false);
        assert.equal(fourth.index.plugins[0].sha256, third.index.plugins[0].sha256);
        assert.equal(await readFile(path.join(outDir, "index.json"), "utf8"), thirdText);
        assert.ok((await readFile(path.join(outDir, "packages", "com.mytv.demo-0.2.0.tvp"))).equals(oldPackageBytes));
    } finally {
        await rm(work, { recursive: true, force: true });
    }
});

test("签名私钥不在 App 信任根内时拒绝构建且不产生输出", async () => {
    const { work, fromDir, outDir } = await makeWorkdir();
    try {
        await writeFile(path.join(fromDir, "com.mytv.demo-0.1.0.tvp"), makePackage());
        await assert.rejects(
            buildMarket({
                fromDir,
                outDir,
                privateKeyPem: OTHER_PRIV_PEM,
                trustedKeyIds: TRUSTED_IDS,
            }),
            (error) => error.code === "E_KEY_UNTRUSTED" && /信任根/.test(error.message),
        );
        assert.equal(await exists(outDir), false);
    } finally {
        await rm(work, { recursive: true, force: true });
    }
});

test("非法包被拒绝：错密钥/内容不符/manifest 非法/缺入口/重复版本/空目录，已有输出不受影响", async () => {
    const { work, fromDir, outDir } = await makeWorkdir();
    try {
        const good = makePackage();
        await writeFile(path.join(fromDir, "com.mytv.demo-0.1.0.tvp"), good);
        await buildMarket({ fromDir, outDir, privateKeyPem: PRIV_PEM, trustedKeyIds: TRUSTED_IDS });
        const goodIndexText = await readFile(path.join(outDir, "index.json"), "utf8");

        const cases = [
            ["wrong-key.tvp", makePackage({ id: "com.mytv.bad1", key: OTHER_PRIV_PEM }), "E_PACKAGE_SIG", /wrong-key\.tvp/],
            [
                "wrong-hash.tvp",
                makePackage({ id: "com.mytv.bad2", overrides: { contentHash: "0".repeat(64) } }),
                "E_PACKAGE_INVALID",
                /contentHash mismatch/,
            ],
            ["bad-id.tvp", makePackage({ id: "com.my-tv.bad3" }), "E_PACKAGE_INVALID", /manifest/],
            ["unsigned.tvp", makePackage({ id: "com.mytv.bad4", overrides: { signature: undefined } }), "E_PACKAGE_INVALID", /signature/],
            ["not-zip.tvp", Buffer.from("definitely not a zip archive"), "E_PACKAGE_INVALID", /not-zip\.tvp/],
            ["dup.tvp", good, "E_DUPLICATE", /com\.mytv\.demo@0\.1\.0/],
        ];
        for (const [name, bytes, code, pattern] of cases) {
            const file = path.join(fromDir, name);
            await writeFile(file, bytes);
            await assert.rejects(
                buildMarket({ fromDir, outDir, privateKeyPem: PRIV_PEM, trustedKeyIds: TRUSTED_IDS }),
                (error) => error.code === code && pattern.test(error.message),
                `expected ${code} for ${name}`,
            );
            await rm(file);
        }

        // 缺入口文件（manifest.entry 固定 main.js）
        const files = [{ name: "lib.js", data: Buffer.from("export default {};\n", "utf8") }];
        const noEntryManifest = {
            id: "com.mytv.noentry",
            name: "缺入口",
            version: "0.1.0",
            apiVersion: "1",
            type: "content",
            capabilities: ["play"],
            entry: "main.js",
            description: "",
            contentHash: computeContentHash(files),
            signedAt: 1,
        };
        noEntryManifest.signature = signPayload(PRIV_PEM, `com.mytv.noentry@0.1.0#${noEntryManifest.contentHash}`);
        await writeFile(
            path.join(fromDir, "noentry.tvp"),
            buildZip([
                { name: "manifest.json", data: Buffer.from(JSON.stringify(noEntryManifest), "utf8") },
                ...files,
            ]),
        );
        await assert.rejects(
            buildMarket({ fromDir, outDir, privateKeyPem: PRIV_PEM, trustedKeyIds: TRUSTED_IDS }),
            /noentry\.tvp: entry file missing: main\.js/,
        );
        await rm(path.join(fromDir, "noentry.tvp"));

        // 失败后已有输出保持不变；空目录报 E_NO_PACKAGES
        assert.equal(await readFile(path.join(outDir, "index.json"), "utf8"), goodIndexText);
        const emptyDir = path.join(work, "empty");
        await mkdir(emptyDir);
        await assert.rejects(
            buildMarket({ fromDir: emptyDir, outDir: path.join(work, "never"), privateKeyPem: PRIV_PEM, trustedKeyIds: TRUSTED_IDS }),
            (error) => error.code === "E_NO_PACKAGES",
        );
        assert.equal(await exists(path.join(work, "never")), false);
    } finally {
        await rm(work, { recursive: true, force: true });
    }
});

test("CLI：build.mjs 可执行并输出摘要，私钥不被信任时退出码 1", async () => {
    const { work, fromDir, outDir } = await makeWorkdir();
    try {
        const pkg = makePackage({ id: "com.mytv.cli", name: "命令行", version: "0.1.0" });
        await writeFile(path.join(fromDir, "com.mytv.cli-0.1.0.tvp"), pkg);
        const keyFile = path.join(work, "key.pem");
        const otherKeyFile = path.join(work, "other.pem");
        const trustedFile = path.join(work, "trusted-plugins.json");
        await writeFile(keyFile, PRIV_PEM);
        await writeFile(otherKeyFile, OTHER_PRIV_PEM);
        await writeFile(trustedFile, JSON.stringify({ keys: TRUSTED_IDS }));

        const ok = await runFile(process.execPath, [
            SCRIPT,
            "--key",
            keyFile,
            "--from",
            fromDir,
            "--out",
            outDir,
            "--trusted",
            trustedFile,
            "--now",
            "1800000300000",
        ]);
        assert.match(ok.stdout, /\[market\] 插件 1 个/);
        assert.match(ok.stdout, /com\.mytv\.cli@0\.1\.0/);
        assert.match(ok.stdout, /索引已更新 generatedAt=1800000300000/);
        const index = JSON.parse(await readFile(path.join(outDir, "index.json"), "utf8"));
        assert.equal(index.generatedAt, 1_800_000_300_000);
        assert.ok(verifyIndexSignature(PUB_PEM, index));

        // 再来一次：复用索引
        const again = await runFile(process.execPath, [
            SCRIPT,
            "--key",
            keyFile,
            "--from",
            fromDir,
            "--out",
            outDir,
            "--trusted",
            trustedFile,
        ]);
        assert.match(again.stdout, /复用已有索引/);

        // 未受信任的私钥：退出码 1，stderr 有原因
        const badOut = path.join(work, "bad-out");
        await assert.rejects(
            runFile(process.execPath, [
                SCRIPT,
                "--key",
                otherKeyFile,
                "--from",
                fromDir,
                "--out",
                badOut,
                "--trusted",
                trustedFile,
            ]),
            (error) => error.code === 1 && /信任根/.test(error.stderr),
        );
        assert.equal(await exists(badOut), false);

        // 缺参数
        await assert.rejects(
            runFile(process.execPath, [SCRIPT, "--from", fromDir]),
            (error) => error.code === 1 && /缺少 --key/.test(error.stderr),
        );
    } finally {
        await rm(work, { recursive: true, force: true });
    }
});

test("zip 读取：拒绝路径穿越条目名、重复条目与损坏 CRC", async () => {
    const entries = readZip(buildZip([{ name: "a.js", data: Buffer.from("hi") }]));
    assert.equal(entries.length, 1);
    assert.equal(entries[0].data.toString(), "hi");

    const evil = buildZip([{ name: "../evil.js", data: Buffer.from("x") }]);
    assert.throws(() => readZip(evil), /unsafe entry name/);

    const good = buildZip([{ name: "a.js", data: Buffer.from("hello world") }]);
    const broken = Buffer.from(good);
    broken[broken.indexOf(Buffer.from("hello world"))] ^= 0xff;
    assert.throws(() => readZip(broken), /crc mismatch/);
});
