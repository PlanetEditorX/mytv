import Ajv from "ajv";
import { readFile, readdir, stat } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const SPEC_DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../../plugin-spec");

let cachedValidator = null;

async function loadValidator() {
    if (cachedValidator) {
        return cachedValidator;
    }
    const permissions = JSON.parse(await readFile(path.join(SPEC_DIR, "permissions.schema.json"), "utf8"));
    const manifest = JSON.parse(await readFile(path.join(SPEC_DIR, "manifest.schema.json"), "utf8"));
    const ajv = new Ajv({ allErrors: true, strict: false });
    ajv.addSchema(permissions);
    cachedValidator = ajv.compile(manifest);
    return cachedValidator;
}

export function formatErrors(errors) {
    return (errors || [])
        .map((error) => `${error.instancePath || "/"} ${error.message}`)
        .join("; ");
}

export async function validateManifest(manifest) {
    const validate = await loadValidator();
    const ok = validate(manifest);
    return { ok, message: ok ? "" : formatErrors(validate.errors) };
}

export async function readJson(file) {
    return JSON.parse(await readFile(file, "utf8"));
}

export async function collectFiles(rootDir, options = {}) {
    const exclude = new Set(options.exclude || []);
    const results = [];

    async function walk(current, prefix) {
        const names = await readdir(current);
        for (const name of names.sort()) {
            if (name === "node_modules" || name === "dist" || name === ".git" || name.startsWith(".")) {
                continue;
            }
            const absolute = path.join(current, name);
            const relative = prefix ? `${prefix}/${name}` : name;
            if (exclude.has(relative)) {
                continue;
            }
            const info = await stat(absolute);
            if (info.isDirectory()) {
                await walk(absolute, relative);
            } else if (info.isFile()) {
                results.push({ name: relative, data: await readFile(absolute), mode: info.mode });
            }
        }
    }

    await walk(rootDir, "");
    return results;
}

export { SPEC_DIR };
