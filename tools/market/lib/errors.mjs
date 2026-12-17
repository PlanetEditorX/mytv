/** 市场构建工具统一错误。 */
export class MarketError extends Error {
    constructor(code, message) {
        super(message);
        this.name = "MarketError";
        this.code = code;
    }
}
