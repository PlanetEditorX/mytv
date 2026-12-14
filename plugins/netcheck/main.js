const URLS = [
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/bipbop_4x3_variant.m3u8",
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8",
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/gear0/fileSequence0.ts",
];

export async function recommend(ctx, { type, page }) {
    const started = ctx.now();
    const responses = await ctx.http.getAll(URLS);
    const took = ctx.now() - started;
    const items = responses.map((res, index) => ({
        id: `probe-${index}`,
        title: `${index}: HTTP ${res.status} (${res.text().length} bytes)`,
    }));
    ctx.log.info(`getAll ${URLS.length} urls in ${took}ms`);
    return { items, hasMore: false, took };
}

export async function search(ctx, { keyword }) {
    return { items: [], hasMore: false };
}
