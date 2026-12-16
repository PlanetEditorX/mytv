const MAX_DEPTH = 3;
const MAX_SITES = 6;
const MAX_RECOMMEND_SITES = 3;
const PAGE_SIZE = 30;
const DEFAULT_CONFIG = "https://box.example.com/config.json";
const UA_INIT = { headers: { "User-Agent": "okhttp/3.8.1" } };

function isHttp(url) {
    return typeof url === "string" && /^https?:\/\//i.test(url.trim());
}

function safeJson(text) {
    try {
        return JSON.parse(String(text));
    } catch (error) {
        return null;
    }
}

function plainText(raw) {
    return String(raw || "")
        .replace(/<[^>]*>/g, " ")
        .replace(/\s+/g, " ")
        .trim();
}

function apiUrl(api, query) {
    const sep = api.indexOf("?") >= 0 ? "&" : "?";
    return api + sep + query;
}

function configUrl(args) {
    const fromArgs = args && typeof args.config === "string" ? args.config.trim() : "";
    return fromArgs || DEFAULT_CONFIG;
}

export async function readConfig(ctx, url) {
    const key = "tvbox:cfg:" + url;
    const cached = await ctx.cache.get(key);
    if (cached) {
        return safeJson(cached);
    }
    const res = await ctx.http.get(url, UA_INIT);
    if (!res || res.status !== 200) {
        ctx.log.warn("配置拉取失败 status=" + (res ? res.status : 0) + " url=" + url);
        return null;
    }
    const text = await res.text();
    const parsed = safeJson(text);
    if (!parsed) {
        ctx.log.warn("配置不是合法 JSON：" + url);
        return null;
    }
    await ctx.cache.set(key, text);
    return parsed;
}

function collectSites(ctx, sites, out) {
    for (let i = 0; i < sites.length; i += 1) {
        const site = sites[i];
        if (!site || typeof site !== "object") {
            continue;
        }
        const api = typeof site.api === "string" ? site.api.trim() : "";
        if (!isHttp(api)) {
            ctx.log.debug("跳过站点「" + (site.name || site.key || "") + "」：非 http 接口");
            continue;
        }
        const type = String(site.type === undefined || site.type === null ? 0 : site.type);
        if (type !== "0" && type !== "1") {
            ctx.log.debug("跳过站点「" + (site.name || api) + "」：type=" + type + " 需专用爬虫");
            continue;
        }
        out.push({
            name: String(site.name || site.key || api),
            api: api,
            searchable: String(site.searchable) !== "0",
        });
    }
}

export async function expandChild(ctx, child, depth, seen, out) {
    if (!child || typeof child !== "object") {
        return;
    }
    const url = typeof child.url === "string" ? child.url.trim() : "";
    if (!isHttp(url) || seen[url]) {
        ctx.log.debug("跳过多仓子项「" + (child.name || "") + "」：非 http 或重复");
        return;
    }
    seen[url] = true;
    const root = await readConfig(ctx, url);
    if (root) {
        await collectNode(ctx, root, depth + 1, seen, out);
    }
}

export async function collectNode(ctx, node, depth, seen, out) {
    if (Array.isArray(node)) {
        for (let i = 0; i < node.length; i += 1) {
            await expandChild(ctx, node[i], depth, seen, out);
        }
        return;
    }
    if (!node || typeof node !== "object") {
        return;
    }
    if (Array.isArray(node.urls)) {
        for (let i = 0; i < node.urls.length; i += 1) {
            await expandChild(ctx, node.urls[i], depth, seen, out);
        }
        return;
    }
    if (Array.isArray(node.sites)) {
        collectSites(ctx, node.sites, out);
    }
    if (Array.isArray(node.lives)) {
        ctx.log.info("配置含 " + node.lives.length + " 条直播线路（内容插件不展开直播，仅用 CMS 站点）");
    }
}

export async function loadSites(ctx, args) {
    const rootUrl = configUrl(args);
    if (!isHttp(rootUrl)) {
        ctx.log.warn("TVBox 配置地址不合法：" + rootUrl);
        return [];
    }
    const root = await readConfig(ctx, rootUrl);
    if (!root) {
        return [];
    }
    const seen = {};
    seen[rootUrl] = true;
    const sites = [];
    await collectNode(ctx, root, 0, seen, sites);
    const unique = [];
    const apis = {};
    for (let i = 0; i < sites.length; i += 1) {
        const site = sites[i];
        if (!apis[site.api]) {
            apis[site.api] = true;
            unique.push(site);
        }
    }
    return unique;
}

function encodeId(api, vodId) {
    return encodeURIComponent(api) + "@" + String(vodId);
}

function decodeId(id) {
    const text = String(id || "");
    const at = text.lastIndexOf("@");
    if (at <= 0) {
        return null;
    }
    return { api: decodeURIComponent(text.substring(0, at)), vodId: text.substring(at + 1) };
}

function toItem(site, raw) {
    const vodId = String(raw.vod_id !== undefined && raw.vod_id !== null ? raw.vod_id : raw.id || "");
    if (!vodId) {
        return null;
    }
    const title = plainText(raw.vod_name || raw.name || vodId);
    return {
        id: encodeId(site.api, vodId),
        title: title || vodId,
        cover: String(raw.vod_pic || ""),
        year: String(raw.vod_year || ""),
        summary: plainText(raw.vod_content || raw.vod_remarks || ""),
    };
}

function parseEpisodeGroup(raw) {
    const text = String(raw || "");
    const list = [];
    text.split("#").forEach(function (part) {
        const piece = String(part || "").trim();
        if (!piece) {
            return;
        }
        const idx = piece.lastIndexOf("$");
        if (idx < 0) {
            return;
        }
        const url = piece.substring(idx + 1).trim();
        if (!isHttp(url)) {
            return;
        }
        list.push({
            index: list.length + 1,
            title: piece.substring(0, idx).trim() || "第 " + (list.length + 1) + " 集",
            url: url,
        });
    });
    return list;
}

/** vod_play_url 的每个 $$$ 分组是一条线路，vod_play_from 提供线路名。 */
function parseLines(raw) {
    const urls = String(raw.vod_play_url || "").split("$$$");
    const names = String(raw.vod_play_from || "").split("$$$");
    const lines = [];
    for (let i = 0; i < urls.length; i += 1) {
        const episodes = parseEpisodeGroup(urls[i]);
        if (episodes.length === 0) {
            continue;
        }
        const name = plainText(names[i] || "") || "线路 " + (lines.length + 1);
        lines.push({ index: lines.length + 1, name: name, episodes: episodes });
    }
    return lines;
}

export async function fetchDetail(ctx, id) {
    const cached = await ctx.cache.get("tvbox:detail:" + id);
    if (cached) {
        return safeJson(cached);
    }
    const target = decodeId(id);
    if (!target) {
        return null;
    }
    const urls = [
        apiUrl(target.api, "ac=detail&ids=" + encodeURIComponent(target.vodId)),
        apiUrl(target.api, "ac=videolist&ids=" + encodeURIComponent(target.vodId)),
    ];
    const responses = await ctx.http.getAll(urls);
    for (let i = 0; i < responses.length; i += 1) {
        const res = responses[i];
        if (!res || res.status !== 200) {
            continue;
        }
        const data = safeJson(await res.text());
        if (data && Array.isArray(data.list) && data.list.length > 0) {
            await ctx.cache.set("tvbox:detail:" + id, JSON.stringify(data.list[0]));
            return data.list[0];
        }
    }
    return null;
}

export async function recommend(ctx, args) {
    const type = String(args.type || "");
    const page = args.page;
    const sites = (await loadSites(ctx, args)).slice(0, MAX_RECOMMEND_SITES);
    if (sites.length === 0) {
        ctx.log.warn("TVBox 配置未提供可用 CMS 站点");
        return { items: [], hasMore: false };
    }
    const pg = Math.max(1, Number(page) || 1);
    const urls = sites.map(function (site) {
        return apiUrl(site.api, "ac=videolist&pg=" + pg);
    });
    const responses = await ctx.http.getAll(urls);
    const items = [];
    let hasMore = false;
    for (let i = 0; i < responses.length; i += 1) {
        const res = responses[i];
        if (!res || res.status !== 200) {
            continue;
        }
        const data = safeJson(await res.text());
        if (!data || !Array.isArray(data.list)) {
            continue;
        }
        const pageCount = Number(data.pagecount || 0);
        if (pageCount > 0 ? pg < pageCount : data.list.length >= PAGE_SIZE) {
            hasMore = true;
        }
        for (let j = 0; j < data.list.length; j += 1) {
            const item = toItem(sites[i], data.list[j]);
            if (item) {
                items.push(item);
            }
        }
    }
    ctx.log.info("recommend type=" + type + " page=" + pg + " items=" + items.length);
    return { items: items.slice(0, PAGE_SIZE), hasMore: hasMore };
}

export async function search(ctx, args) {
    const keyword = String(args.keyword || "").trim();
    if (!keyword) {
        return { items: [], hasMore: false };
    }
    const allSites = await loadSites(ctx, args);
    const sites = allSites
        .filter(function (site) {
            return site.searchable;
        })
        .slice(0, MAX_SITES);
    if (sites.length === 0) {
        ctx.log.warn("TVBox 配置未提供可搜索站点");
        return { items: [], hasMore: false };
    }
    const pg = Math.max(1, Number(args.page) || 1);
    const urls = sites.map(function (site) {
        return apiUrl(site.api, "ac=videolist&wd=" + encodeURIComponent(keyword) + "&pg=" + pg);
    });
    const responses = await ctx.http.getAll(urls);
    const items = [];
    let hasMore = false;
    for (let i = 0; i < responses.length; i += 1) {
        const res = responses[i];
        if (!res || res.status !== 200) {
            continue;
        }
        const data = safeJson(await res.text());
        if (!data || !Array.isArray(data.list)) {
            continue;
        }
        const pageCount = Number(data.pagecount || 0);
        if (pageCount > 0 ? pg < pageCount : data.list.length >= PAGE_SIZE) {
            hasMore = true;
        }
        for (let j = 0; j < data.list.length; j += 1) {
            const item = toItem(sites[i], data.list[j]);
            if (item) {
                items.push(item);
            }
        }
    }
    ctx.log.info("search keyword=" + keyword + " sites=" + sites.length + " items=" + items.length);
    return { items: items, hasMore: hasMore };
}

export async function detail(ctx, { id }) {
    const raw = await fetchDetail(ctx, id);
    const target = decodeId(id);
    if (!raw || !target) {
        throw new Error("未找到条目：" + id);
    }
    return toItem({ api: target.api }, raw);
}

export async function episodes(ctx, { id }) {
    const raw = await fetchDetail(ctx, id);
    if (!raw) {
        return { episodes: [], lines: [] };
    }
    const lines = parseLines(raw);
    const first = lines.length > 0 ? lines[0].episodes : [];
    return {
        episodes: first.map(function (ep) {
            return { index: ep.index, title: ep.title, url: ep.url };
        }),
        lines: lines.map(function (line) {
            return {
                index: line.index,
                name: line.name,
                episodes: line.episodes.map(function (ep) {
                    return { index: ep.index, title: ep.title, url: ep.url };
                }),
            };
        }),
    };
}

export async function play(ctx, { id, episode, line }) {
    const index = Math.max(1, Number(episode) || 1);
    const requestedLine = Math.max(1, Number(line) || 1);
    const key = "tvbox:play:" + id + ":" + requestedLine + ":" + index;
    const cached = await ctx.cache.get(key);
    if (cached) {
        return { url: cached, line: requestedLine };
    }
    const raw = await fetchDetail(ctx, id);
    if (!raw) {
        throw new Error("未找到条目：" + id);
    }
    const lines = parseLines(raw);
    if (lines.length === 0) {
        throw new Error("没有可用播放地址");
    }
    const chosen = lines[Math.min(requestedLine - 1, lines.length - 1)];
    const target = chosen.episodes[Math.min(index - 1, chosen.episodes.length - 1)];
    await ctx.cache.set(key, target.url);
    return { url: target.url, line: chosen.index, lineName: chosen.name };
}
