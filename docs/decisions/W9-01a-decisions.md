# W9-01a 决策记录

日期：2026-11-23
参与：PM / A1 / A2 / DS
依据：PRD v2.4、tasks/W9-01a-liquid-glass.md v2

## D-001 视觉基准
main@c77b18b 已含上一轮 Glass.kt。放弃「与更早的纯色版逐像素一致」这一基准。
新基准：开关关闭时全部容器渲染为廉价档（半透明纯色 + 渐变描边），且不调用 toImageBitmap()。
该条可被自动化断言。

## D-002 与上一轮的范围关系
本文件在分级规则上取代上一轮；保留运动色散（chroma 与 refraction 乘 motion 系数，上限 0.02）。
LazyColumn 项允许开 live，依据：背景快照整页一份、按 (version, blurPx) 共享缓存，
每项只增加一次 RuntimeShader 绘制。

## D-003 开关来源
有效开关 = RemoteConfigParser.decorativeBlur OR 设置页本地开关，两者默认 true。
不新增网络代码，不改 :core-data。远程通道落地前，解析失败按 true 处理。

## D-004 改动边界
允许：core-ui/glass（新增）、core-ui/component 三个基础组件默认实现、
feature 页面根的 Source 包裹与卡片签名加 modifier/content、app 的 AppShell 与 MainActivity。
禁止：ViewModel / UseCase / Repository / DAO / schema / 导航图 / 资源。

## D-005 首页渲染
首页只渲染一次。LiquidGlassSource 只包背景层与顶栏，卡片自含内容。
v1 文档的 7.1 写法（内容画两遍）作废。

## D-006 测试与目录
JUnit4 断言；代码放 src/main/java 与 src/test/java；不引入 kotlin.test。

## D-007 未测项
仅一台 Redmi（API 37，LENS 档）。Tier C 低端机与 API 31/32 的 BLUR 档标未测，
由 QA 在 PRD 31.4.4 真机矩阵补齐，不阻塞合入。

## D-008 工具链
detekt / ktlint / kover 属于 PRD 1.3 白名单内的「构建与检查插件」，本次配置。
若影响构建时长，拆分为独立 PR chore/gates-detekt-ktlint-kover。
