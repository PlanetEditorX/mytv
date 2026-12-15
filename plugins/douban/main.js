const BASE = "https://m.douban.com/rexxar/api/v2";
const HEADERS = {
    "User-Agent":
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
    Referer: "https://m.douban.com/",
    Accept: "application/json",
};
const PAGE_SIZE = 30;

function safeJson(text) {
    try {
        return JSON.parse(String(text));
    } catch (error) {
        return null;
    }
}

function plain(raw) {
    return String(raw || "")
        .replace(/<[^>]*>/g, " ")
        .replace(/\s+/g, " ")
        .trim();
}

export async function getJson(ctx, url) {
    const key = "douban:json:" + url;
    const cached = await ctx.cache.get(key);
    if (cached) {
        return safeJson(cached);
    }
    const res = await ctx.http.get(url, { headers: HEADERS });
    if (!res || res.status !== 200) {
        ctx.log.warn("豆瓣请求失败 status=" + (res ? res.status : 0) + " url=" + url);
        return null;
    }
    const text = await res.text();
    const data = safeJson(text);
    if (!data) {
        ctx.log.warn("豆瓣返回不是 JSON：" + url);
        return null;
    }
    await ctx.cache.set(key, text);
    return data;
}

function itemKind(raw, fallback) {
    const type = String(raw.type || raw.target_type || "");
    if (type === "movie") {
        return "movie";
    }
    if (type === "tv") {
        return "tv";
    }
    return fallback === "movie" ? "movie" : "tv";
}

function toItem(raw, fallbackKind) {
    if (!raw || typeof raw !== "object") {
        return null;
    }
    const id = String(raw.id || "").trim();
    const title = plain(raw.title);
    if (!id || !title) {
        return null;
    }
    const pic = raw.pic && typeof raw.pic === "object" ? raw.pic : {};
    const rating = raw.rating && typeof raw.rating.value === "number" ? raw.rating.value : 0;
    return {
        id: itemKind(raw, fallbackKind) + ":" + id,
        title: title,
        cover: String(pic.normal || pic.large || raw.cover_url || ""),
        year: String(raw.year || ""),
        rating: rating,
        summary: plain(raw.intro || raw.card_subtitle || ""),
    };
}

export async function parseList(ctx, url, fallbackKind) {
    const data = await getJson(ctx, url);
    const list = data && Array.isArray(data.items) ? data.items : [];
    const items = [];
    for (let i = 0; i < list.length; i += 1) {
        const element = list[i];
        const raw = element && element.target && element.target.id ? element.target : element;
        const item = toItem(raw, fallbackKind);
        if (item) {
            items.push(item);
        }
    }
    return items;
}

export async function recommend(ctx, args) {
    const type = String(args.type || "");
    const kind = type === "movie" ? "movie" : "tv";
    const page = Math.max(1, Number(args.page) || 1);
    const start = (page - 1) * PAGE_SIZE;
    const tag = type === "anime" ? "&tags=" + encodeURIComponent("动画") : "";
    const url = BASE + "/" + kind + "/recommend?start=" + start + "&count=" + PAGE_SIZE + "&sort=recommend" + tag;
    const items = await parseList(ctx, url, kind);
    ctx.log.info("豆瓣推荐 type=" + type + " page=" + page + " items=" + items.length);
    return { items: items, hasMore: items.length >= PAGE_SIZE };
}

export async function search(ctx, args) {
    const keyword = String(args.keyword || "").trim();
    if (!keyword) {
        return { items: [], hasMore: false };
    }
    const data = await getJson(ctx, BASE + "/search?q=" + encodeURIComponent(keyword));
    const subjects = data && data.subjects && Array.isArray(data.subjects.items) ? data.subjects.items : [];
    const items = [];
    for (let i = 0; i < subjects.length; i += 1) {
        const element = subjects[i];
        const raw = element && element.target ? element.target : element;
        const item = toItem(raw, "tv");
        if (item) {
            items.push(item);
        }
    }
    if (items.length > 0) {
        return { items: items, hasMore: items.length >= PAGE_SIZE };
    }
    const fallback = await parseList(ctx, BASE + "/search/movie?q=" + encodeURIComponent(keyword), "movie");
    return { items: fallback, hasMore: fallback.length >= PAGE_SIZE };
}

export async function detail(ctx, args) {
    const id = String(args.id || "");
    const sep = id.indexOf(":");
    if (sep <= 0) {
        throw new Error("豆瓣条目 id 需形如 movie:123");
    }
    const kind = id.substring(0, sep) === "movie" ? "movie" : "tv";
    const vodId = id.substring(sep + 1);
    const data = await getJson(ctx, BASE + "/" + kind + "/" + encodeURIComponent(vodId));
    const item = toItem(data, kind);
    if (!item) {
        throw new Error("豆瓣未找到条目：" + id);
    }
    return item;
}
