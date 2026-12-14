/**
 * mytv 内容插件 API v1
 *
 * 插件入口固定为 main.js（ESM），按 manifest.capabilities 导出对应函数。
 * 运行时为沙箱：只能使用 ctx 暴露的能力，无文件系统、无原生、无任意网络。
 */

export interface PluginContext {
    /** 受限 HTTP：域名必须在 manifest.permissions.network 白名单内，由核心代理并记录耗时 */
    http: {
        get(url: string, init?: HttpInit): Promise<HttpResponse>;
        post(url: string, body: string, init?: HttpInit): Promise<HttpResponse>;
        /** 宿主并发拉取（最多 4 路），顺序与入参一致。P3 起可用。 */
        getAll(urls: string[]): Promise<HttpResponse[]>;
    };
    /** 本地键值缓存；需 manifest.permissions.cache = true */
    cache: {
        get(key: string): Promise<string | null>;
        set(key: string, value: string, ttlMs?: number): Promise<void>;
    };
    log: {
        debug(message: string): void;
        info(message: string): void;
        warn(message: string): void;
        error(message: string): void;
    };
    i18n: {
        t(key: string, fallback?: string): string;
    };
    /** 毫秒时间戳（沙箱时钟） */
    now(): number;
}

export interface HttpInit {
    headers?: Record<string, string>;
    timeoutMs?: number;
}

export interface HttpResponse {
    status: number;
    headers: Record<string, string>;
    text(): Promise<string>;
    json<T = unknown>(): Promise<T>;
}

export interface MediaItem {
    id: string;
    title: string;
    cover?: string;
    year?: number;
    rating?: number;
    summary?: string;
}

export interface Episode {
    index: number;
    title: string;
    /** 直链可省略，由 play() 解析 */
    url?: string;
}

export interface PlayResult {
    url: string;
    headers?: Record<string, string>;
    /** 链接过期时间（epoch ms），可选 */
    expiresAt?: number;
}

export interface PagedResult<T> {
    items: T[];
    hasMore: boolean;
}

export interface SearchParams {
    keyword: string;
    page: number;
}

export interface RecommendParams {
    type: string;
    page: number;
}

export function search(
    ctx: PluginContext,
    params: SearchParams,
): Promise<PagedResult<MediaItem>>;

export function detail(
    ctx: PluginContext,
    params: { id: string },
): Promise<MediaItem>;

export function episodes(
    ctx: PluginContext,
    params: { id: string },
): Promise<{ episodes: Episode[] }>;

export function play(
    ctx: PluginContext,
    params: { id: string; episode?: number },
): Promise<PlayResult>;

export function recommend(
    ctx: PluginContext,
    params: RecommendParams,
): Promise<PagedResult<MediaItem>>;

export function categories(
    ctx: PluginContext,
): Promise<{ categories: string[] }>;
