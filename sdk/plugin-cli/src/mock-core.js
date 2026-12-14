/**
 * 本地 mock core：模拟核心提供的受限 ctx，用于 plugin-cli test。
 * fixtures/mock.json 结构：
 *   { "http": { "<完整 URL>": { "status": 200, "headers": {}, "body": "..." } }, "cache": {} }
 */
export function createMockContext({ fixtures, logs, now = () => Date.now() }) {
    const httpFixtures = (fixtures && fixtures.http) || {};
    const cacheStore = new Map(Object.entries((fixtures && fixtures.cache) || {}));

    function respond(url) {
        const hit = httpFixtures[url];
        if (!hit) {
            return {
                status: 404,
                headers: {},
                async text() {
                    return "";
                },
                async json() {
                    throw new Error(`mock core: no fixture for ${url}`);
                },
            };
        }
        const body = typeof hit.body === "string" ? hit.body : JSON.stringify(hit.body);
        return {
            status: hit.status ?? 200,
            headers: hit.headers || {},
            async text() {
                return body;
            },
            async json() {
                return JSON.parse(body);
            },
        };
    }

    return {
        http: {
            async get(url) {
                logs.push(`http.get ${url}`);
                return respond(url);
            },
            async post(url) {
                logs.push(`http.post ${url}`);
                return respond(url);
            },
            async getAll(urls) {
                logs.push(`http.getAll x${urls.length}`);
                return urls.map((url) => respond(url));
            },
        },
        cache: {
            async get(key) {
                return cacheStore.has(key) ? cacheStore.get(key) : null;
            },
            async set(key, value) {
                cacheStore.set(key, value);
            },
        },
        log: {
            debug(message) {
                logs.push(`debug ${message}`);
            },
            info(message) {
                logs.push(`info ${message}`);
            },
            warn(message) {
                logs.push(`warn ${message}`);
            },
            error(message) {
                logs.push(`error ${message}`);
            },
        },
        i18n: {
            t(key, fallback) {
                return fallback ?? key;
            },
        },
        now,
    };
}
