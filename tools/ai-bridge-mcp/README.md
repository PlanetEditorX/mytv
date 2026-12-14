# mytv AI Bridge MCP

把 mytv 的 AI Bridge（`/v1/*`）封装成 MCP 工具，供 AI 客户端直接调用。

当前状态：**契约骨架**。工具已声明、协议已实现；真正的 `/v1` HTTP 服务在 P1 落地，
未配置 `MYTV_BRIDGE_URL` 时所有工具返回 `not_implemented`。

## 工具

| 工具 | 作用 |
|---|---|
| `tv_state` | 当前页面 / 焦点 / 播放 / 线路 / supervisor 状态 |
| `tv_ui_tree` | 语义 UI 树（扁平节点，含语义 id） |
| `tv_key` | 发送遥控器按键 |
| `tv_tap` | 按语义节点 id 点击（坐标兜底） |
| `tv_logs` | 读取结构化事件 |
| `tv_run_recipe` | 回放测试配方 |

## 运行

```bash
# 零依赖，直接跑
node bin/mytv-mcp.js

# 指向设备上的 AI Bridge
MYTV_BRIDGE_URL=http://192.168.1.11:8686 MYTV_BRIDGE_TOKEN=<配对 token> node bin/mytv-mcp.js
```

MCP 客户端配置示例：

```json
{
  "mcpServers": {
    "mytv": {
      "command": "node",
      "args": ["D:/mytv/tools/ai-bridge-mcp/bin/mytv-mcp.js"],
      "env": { "MYTV_BRIDGE_URL": "http://192.168.1.11:8686" }
    }
  }
}
```

## 自测

```bash
cd tools/ai-bridge-mcp && npm test
```

覆盖：tools/list、initialize、未配置时的 not_implemented、未知工具、通知无响应、非法 JSON。
