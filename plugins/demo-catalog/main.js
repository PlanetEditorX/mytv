const CATALOG = [
    { id: "m1", title: "山间来信", year: 2024, kind: "movie", summary: "一封迟到十年的信，把两代人重新连在一起。", episodes: 1 },
    { id: "m2", title: "海边旧事", year: 2023, kind: "movie", summary: "小城的夏天，和一台不肯坏的收音机。", episodes: 1 },
    { id: "s1", title: "夜航船", year: 2025, kind: "series", summary: "十二集的悬疑剧，每集一个乘客。", episodes: 12 },
    { id: "s2", title: "巷口面馆", year: 2022, kind: "series", summary: "一间面馆，三种人生。", episodes: 24 },
    { id: "s3", title: "长夜将明", year: 2026, kind: "series", summary: "一百三十集的长篇悬疑剧，用于验证选集分页。", episodes: 130 },
    { id: "a1", title: "风与纸鸢", year: 2024, kind: "anime", summary: "少年与风筝的夏天。", episodes: 10 },
    { id: "a2", title: "星尘列车", year: 2025, kind: "anime", summary: "开往银河尽头的夜车。", episodes: 13 },
];

function toItem(raw) {
    return {
        id: raw.id,
        title: raw.title,
        year: raw.year,
        cover: `https://example.com/covers/${raw.id}.jpg`,
        summary: raw.summary,
    };
}

export async function recommend(ctx, { type, page }) {
    ctx.log.info(`recommend type=${type} page=${page}`);
    const items = CATALOG.filter((x) => (type === "movie" ? x.kind === "movie" : true)).map(toItem);
    return { items, hasMore: false };
}

export async function search(ctx, { keyword, page }) {
    const hit = CATALOG.filter((x) => x.title.includes(keyword)).map(toItem);
    return { items: hit, hasMore: false };
}

export async function detail(ctx, { id }) {
    const raw = CATALOG.find((x) => x.id === id);
    if (!raw) {
        throw new Error(`unknown id: ${id}`);
    }
    return toItem(raw);
}

export async function episodes(ctx, { id }) {
    const raw = CATALOG.find((x) => x.id === id);
    if (!raw) {
        return { episodes: [] };
    }
    const list = [];
    for (let i = 1; i <= raw.episodes; i += 1) {
        list.push({ index: i, title: `第 ${i} 集`, url: `https://example.com/vod/${raw.id}/${i}.m3u8` });
    }
    return { episodes: list };
}

export async function play(ctx, { id, episode }) {
    const key = `play:${id}:${episode || 1}`;
    const cached = await ctx.cache.get(key);
    if (cached) {
        return { url: cached };
    }
    const url = "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/bipbop_4x3_variant.m3u8";
    await ctx.cache.set(key, url);
    return { url };
}
