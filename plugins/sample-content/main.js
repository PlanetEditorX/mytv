const BASE = "https://example.com/api";

function toItem(raw) {
    return {
        id: String(raw.id),
        title: raw.name,
        cover: raw.cover,
        year: raw.year,
        summary: raw.summary,
    };
}

export async function search(ctx, { keyword, page }) {
    const url = `${BASE}/search?q=${encodeURIComponent(keyword)}&p=${page}`;
    const res = await ctx.http.get(url);
    if (res.status !== 200) {
        ctx.log.warn(`search failed status=${res.status}`);
        return { items: [], hasMore: false };
    }
    const data = await res.json();
    return { items: data.list.map(toItem), hasMore: Boolean(data.hasMore) };
}

export async function detail(ctx, { id }) {
    const res = await ctx.http.get(`${BASE}/detail?id=${encodeURIComponent(id)}`);
    const data = await res.json();
    return toItem(data);
}

export async function episodes(ctx, { id }) {
    const res = await ctx.http.get(`${BASE}/episodes?id=${encodeURIComponent(id)}`);
    const data = await res.json();
    return {
        episodes: data.list.map((raw) => ({
            index: raw.index,
            title: raw.name,
            url: raw.url,
        })),
    };
}

export async function play(ctx, { id, episode }) {
    const cached = await ctx.cache.get(`play:${id}:${episode ?? 0}`);
    if (cached) {
        return { url: cached };
    }
    const url = `https://example.com/play/${id}/${episode ?? 0}.m3u8`;
    await ctx.cache.set(`play:${id}:${episode ?? 0}`, url);
    return { url };
}

export async function recommend(ctx, { type, page }) {
    const res = await ctx.http.get(`${BASE}/recommend?type=${encodeURIComponent(type)}&p=${page}`);
    const data = await res.json();
    return { items: data.list.map(toItem), hasMore: Boolean(data.hasMore) };
}
