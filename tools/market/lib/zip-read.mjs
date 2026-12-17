import { inflateRawSync } from "node:zlib";
import { MarketError } from "./errors.mjs";

const EOCD_SIG = 0x06054b50;
const CENTRAL_SIG = 0x02014b50;
const LOCAL_SIG = 0x04034b50;

const CRC_TABLE = (() => {
    const table = new Int32Array(256);
    for (let i = 0; i < 256; i += 1) {
        let c = i;
        for (let k = 0; k < 8; k += 1) {
            c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
        }
        table[i] = c;
    }
    return table;
})();

export function crc32(buffer) {
    let crc = -1;
    for (let i = 0; i < buffer.length; i += 1) {
        crc = (crc >>> 8) ^ CRC_TABLE[(crc ^ buffer[i]) & 0xff];
    }
    return (crc ^ -1) >>> 0;
}

function fail(message) {
    throw new MarketError("E_PACKAGE_INVALID", `zip: ${message}`);
}

function assertSafeName(name) {
    if (
        !name ||
        name.startsWith("/") ||
        name.includes("\\") ||
        name.includes("\u0000") ||
        name.split("/").includes("..")
    ) {
        fail(`unsafe entry name ${JSON.stringify(name)}`);
    }
}

/**
 * 读取 zip（STORE / DEFLATE），只返回文件条目（跳过目录标记）。
 * 做路径安全、大小上限、CRC 校验，防止恶意包在构建机解压出问题。
 * @param {Buffer} buffer
 * @param {{maxEntries?: number, maxTotalBytes?: number, maxEntryBytes?: number}} [options]
 * @returns {{name: string, data: Buffer}[]}
 */
export function readZip(buffer, options = {}) {
    const maxEntries = options.maxEntries ?? 256;
    const maxTotalBytes = options.maxTotalBytes ?? 32 * 1024 * 1024;
    const maxEntryBytes = options.maxEntryBytes ?? 8 * 1024 * 1024;
    if (!Buffer.isBuffer(buffer) || buffer.length < 22) {
        fail("not a zip archive");
    }
    let eocd = -1;
    const lowest = Math.max(0, buffer.length - 22 - 65535);
    for (let i = buffer.length - 22; i >= lowest; i -= 1) {
        if (buffer.readUInt32LE(i) === EOCD_SIG) {
            eocd = i;
            break;
        }
    }
    if (eocd < 0) {
        fail("end of central directory not found");
    }
    const count = buffer.readUInt16LE(eocd + 10);
    const cdSize = buffer.readUInt32LE(eocd + 12);
    const cdOffset = buffer.readUInt32LE(eocd + 16);
    if (count === 0xffff || cdOffset === 0xffffffff || cdSize === 0xffffffff) {
        fail("zip64 is not supported");
    }
    if (count > maxEntries) {
        fail(`too many entries (${count})`);
    }
    if (cdOffset + cdSize > buffer.length) {
        fail("central directory out of range");
    }

    const entries = [];
    const seen = new Set();
    let total = 0;
    let pos = cdOffset;
    for (let i = 0; i < count; i += 1) {
        if (pos + 46 > buffer.length || buffer.readUInt32LE(pos) !== CENTRAL_SIG) {
            fail("bad central directory entry");
        }
        const flags = buffer.readUInt16LE(pos + 8);
        const method = buffer.readUInt16LE(pos + 10);
        const crc = buffer.readUInt32LE(pos + 16);
        const compSize = buffer.readUInt32LE(pos + 20);
        const uncompSize = buffer.readUInt32LE(pos + 24);
        const nameLen = buffer.readUInt16LE(pos + 28);
        const extraLen = buffer.readUInt16LE(pos + 30);
        const commentLen = buffer.readUInt16LE(pos + 32);
        const localOffset = buffer.readUInt32LE(pos + 42);
        if (flags & 0x0001) {
            fail("encrypted entries are not supported");
        }
        const name = buffer.subarray(pos + 46, pos + 46 + nameLen).toString("utf8");
        pos += 46 + nameLen + extraLen + commentLen;
        assertSafeName(name);
        if (seen.has(name)) {
            fail(`duplicate entry ${name}`);
        }
        seen.add(name);
        if (name.endsWith("/")) {
            continue;
        }
        if (uncompSize > maxEntryBytes) {
            fail(`entry too large: ${name}`);
        }
        total += uncompSize;
        if (total > maxTotalBytes) {
            fail("archive too large when extracted");
        }
        if (localOffset + 30 > buffer.length || buffer.readUInt32LE(localOffset) !== LOCAL_SIG) {
            fail(`bad local header for ${name}`);
        }
        const localNameLen = buffer.readUInt16LE(localOffset + 26);
        const localExtraLen = buffer.readUInt16LE(localOffset + 28);
        const dataStart = localOffset + 30 + localNameLen + localExtraLen;
        if (dataStart + compSize > buffer.length) {
            fail(`entry data out of range: ${name}`);
        }
        const raw = buffer.subarray(dataStart, dataStart + compSize);
        let data;
        if (method === 0) {
            data = Buffer.from(raw);
        } else if (method === 8) {
            try {
                data = inflateRawSync(raw, { maxOutputLength: maxEntryBytes });
            } catch (error) {
                fail(`inflate failed for ${name}: ${error.message}`);
            }
        } else {
            fail(`unsupported compression method ${method} for ${name}`);
        }
        if (data.length !== uncompSize) {
            fail(`size mismatch for ${name}`);
        }
        if (crc32(data) !== crc) {
            fail(`crc mismatch for ${name}`);
        }
        entries.push({ name, data });
    }
    return entries;
}
