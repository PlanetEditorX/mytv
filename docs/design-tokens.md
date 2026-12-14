# 设计 Token

唯一事实源：`design/tokens.json`。Kotlin 侧镜像在 `ui/theme/src/main/kotlin/com/mytv/ui/theme/Tokens.kt`。
两者由 `TokensParityTest` 强校验：改一边不改另一边，构建直接失败。

## 色彩（深色优先）

| token | 值 | 用途 |
|---|---|---|
| background | `#0E0E12` | 页面底色 |
| surface | `#16161C` | 导航栏 / 卡片底 |
| surfaceElevated | `#1E1E26` | 选中态 / 悬浮层 |
| onSurface | `#E8E8EE` | 主文字 |
| onSurfaceMuted | `#9A9AA6` | 次要文字 |
| primary | `#7BB8FF` | 强调色 |
| onPrimary | `#0A0A0F` | 强调色上的文字 |
| focusRing | `#7BB8FF` | 焦点环 |
| success / warning / error | `#5AC37A` / `#E8B44A` / `#E86A6A` | 状态 |
| scrim | `#CC000000` | 遮罩 |

对比度：onSurface 对 background ≈ 15:1；onSurfaceMuted 对 background ≈ 6.5:1（均高于 WCAG AA 4.5:1）。

## 间距（dp）

`4 / 8 / 12 / 16 / 24 / 32 / 48`，禁止出现 5、10、15 这类非阶梯值。

## 圆角

`6 / 10 / 16 / 999(pill)`。

## 字阶（10-foot 可读性，最小 14sp）

| 名称 | size / lineHeight / weight |
|---|---|
| display | 44 / 52 / 600 |
| title | 28 / 34 / 600 |
| headline | 22 / 28 / 600 |
| body | 18 / 26 / 400 |
| label | 16 / 22 / 500 |
| caption | 14 / 20 / 400 |

## 焦点与动效

- 焦点环：3dp 实线，颜色 `#7BB8FF`。
- 动效时长：fast 120ms / normal 200ms / slow 300ms；超过 300ms 的过渡视为过慢。

## 布局

| token | 值 | 说明 |
|---|---|---|
| navRailWidth | 280dp | 左侧导航宽度 |
| navItemHeight | 68dp | 导航项高度（≥ 48dp 可点区） |
| minTouchTarget | 48dp | 最小可点区域 |
| safeArea | 48dp | 电视安全区内边距（1920×1080 下留 5%） |
