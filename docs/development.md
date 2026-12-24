# 开发文档

> 项目介绍、下载和快速编译见根目录的 [README](../README.md)。

最初只有纯 Kotlin 核心（`:core-model` / `:core-domain`，见后文各节）。v0.2 起按 PRD v2.3 第 1 章补齐了 Android 多模块工程，见下一节。

## Android 工程（v0.2）

### 构建与测试

```bash
./gradlew assembleDebug                                    # 全部模块，输出 app/build/outputs/apk/debug/app-debug.apk
./gradlew :core-model:test :core-domain:test testDebugUnitTest   # 全部单元测试（JUnit5 + vintage 运行原 JUnit4 用例，Robolectric）
./gradlew :app:lintDebug                                   # Android lint
./gradlew :app:installProfile                              # 测流畅度用：关闭调试的 debug 包，接近正式版性能；同签名覆盖安装，数据保留
./gradlew :app:connectedE2eAndroidTest                     # 端到端测试（真机/模拟器；装成独立的 com.yoyo.reminder.e2e，不碰已装 App 的数据）
./gradlew :core-ui:connectedDebugAndroidTest               # 基础组件 Compose UI 测试
./gradlew :app:generateReleaseBaselineProfile              # 生成 Baseline Profile（Android 13+ 真机或模拟器）
./gradlew :app:bundleRelease                               # 上架用 AAB（R8 压缩混淆；签名见 keystore.properties.example）
GRADLE_LIB=<gradle-8.14.3>/lib tools/build.sh              # 原有离线门禁：静态检查 + 核心模块测试
```

在 Android Studio 里测试、打包、上架的完整步骤见 [docs/android-studio-release.md](android-studio-release.md)。

服务端部署（PocketBase、Nginx、域名与 HTTPS）和整体上线顺序见 [docs/deployment.md](deployment.md)。

**测流畅度请用 `profile` 包**，不要用 debug 包：debug 包开着调试、不加载 Compose 的基线配置，切换页面时会多出数倍的卡顿，测出来的数据不能代表用户实际体验。装好后执行 `adb shell cmd package compile -f -m speed-profile com.yoyo.reminder`，按用户从应用商店安装后的方式编译。

需要 JDK 17、Android SDK（platform 35、build-tools 35.0.0）；`local.properties` 中设置 `sdk.dir`。

### 模块（PRD 1.4）

| 模块 | 内容 |
| --- | --- |
| `:core-model` `:core-domain` | 原纯 Kotlin 核心；新增 `IcsExporter`（R27.5） |
| `:core-ui` | Design Token（颜色/字号/间距/圆角/阴影/动效，深浅两套）、11 个基础组件及扩展、导航契约、日期文案 |
| `:core-data` | Room（20 张表、按 namespace 隔离、标题与备注 Keystore 字段加密、导出 schema、迁移测试）、DataStore 偏好、Repository（快照 + 差量事务写入 + 保存状态）、用例（事件/清单/课程/节日/导入/备份）、Agenda 门面、ICU 农历适配、旧版 JSON 数据一次性迁移、草稿、诊断日志、搜索、健康检查 |
| `:core-notification` | 调度器（AlarmBudget、三档 API、请求码、DeliveryLog、补课摘要）、通知（R26.1 渠道 task/course/holiday/snooze/service、锁屏隐藏详情）、应用自播铃声与前台响铃服务、全屏闹钟页、开机/升级/改时区/权限变化接收器、Direct Boot |
| `:feature-today` | 首页（提示条、补课摘要、今日计划三分组、未来 7 天、首启引导、滑动操作、下拉刷新）、补课列表 |
| `:feature-calendar` | 月历（休/班、农历/节日、最多 3 个标记 +N、长按 300ms 拖拽改期、边缘 500ms 翻月、当日浮层） |
| `:feature-event` | 事件详情（触发记录）、编辑（全部重复规则、结束条件、相对/绝对/自定义提醒、闰月策略、预览、改此次/此后/全部、草稿、单飞）、快速创建浮层、搜索、批量操作、清单管理 |
| `:feature-holiday` | 节日中心、分类设置与单条开关 |
| `:feature-timetable` | 周课表（冲突并列、长按 500ms 拖拽调课）、课程编辑（冲突确认）、学期管理、导入入口/预览/结果 |
| `:feature-settings` | 隐私协议、设置总览与五项健康检查、送达自检、权限引导、厂商引导、稍后提醒、异常与恢复、外观、关于与隐私、小组件配置、反馈与诊断导出、备份恢复与 ICS 导出 |
| `:widget` | Glance 小组件 2×2/4×2/4×4，锁屏隐藏，数据变化驱动刷新 |
| `:app` | Hilt Application（隐私同意 → 初始化 → 业务）、单 Activity、自适应导航（<600 底栏 / 600–839 侧轨 / ≥840 侧轨 + 右侧详情）、深链 |

### v0.2 未做（及原因）

- **云同步、冲突处理界面**（R31/R32/R38 的界面部分）：还没有同步接口。账号（邮箱注册并设置密码，密码或验证码登录）、退出与注销已接入自建 PocketBase（见 `docs/decisions/ACCOUNT-decisions.md`、`docs/api-contract.yaml`），本地数据暂不按账号隔离。
- **节日数据包联网更新**：同样依赖服务端；使用随包内置数据（含校验和）。
- **2008–2025 历史节假日数据**：没有核实过的数据源，继续标为不可用。（二十四节气已在 v0.2 补上，见下方「节假日数据」。）
- **分享码、OCR、自然语言等**：P1b/P1c，不在第一版。
- **Kover 覆盖率门禁**：未配置（detekt / ktlint 已接入，存量代码冻结在 `config/` 下的基线里）。
- **Baseline Profile**：已生成（`app/src/release/generated/baselineProfiles/`，红米 K80 实测冷启动中位数 400.8 → 357.3 ms）。启动流程或主要页面改动后要重新生成，步骤见 docs/android-studio-release.md。
- **真机验证**：v0.2 尚未安装到真机。

## 运行

```bash
tools/build.sh          # 静态检查 → 编译 :core-model → 编译 :core-domain → 编译并运行全部测试
tools/build.sh Holiday  # 只运行类名包含 Holiday 的测试
```

- 编译器：Gradle 8.14.3 自带的 Kotlin 2.0.21（与 PRD 1.1 的 Kotlin 2.0.x 一致），`-jvm-target 17 -Werror`（任何警告都算构建失败）。
- 测试：JUnit 4.13.2。PRD 要求纯 Kotlin 模块用 JUnit5，但本环境只有 JUnit4，测试写法可以直接迁移。
- `tools/check.sh` 替代计划第 4 节中本环境能跑的 CI 门禁：依赖白名单（只允许 JDK、Kotlin 标准库、kotlinx.serialization）、模块边界（model 不得依赖 domain，禁止 Android/GMS 导入）、禁止 TODO/FIXME、只能通过 `TimeProvider` 读时钟（R27.7）。
- 依赖：只用了白名单内的 kotlin-stdlib、kotlinx-serialization-json（运行时 API）、JDK 的 `java.time` 与 `javax.crypto`。

当前结果：**153 个测试全部通过**。测试的有效性另做了故障注入验证：往代码里注入 9 处错误，其中 8 处（BYSETPOS 偏移、负数 BYMONTHDAY、COUNT 与 EXDATE 的先后、调休日、通知分组边界、静默提醒错过判定、法定假日停课、备份头部认证）被测试发现，构建以退出码 1 失败；剩下 1 处（第 N 个星期几的跨月保护）是不改变行为的等价变异。

## 代码结构与对应的计划任务

| 包 | 内容 | 计划任务 | 主要验收用例（PRD 第 27 章） |
| --- | --- | --- | --- |
| `core/model` | 31.4.1 全部实体、枚举、`TimeProvider`、`TimeConstants`；字段命名规则由测试强制 | W1-05 | 1.6 命名规则 |
| `domain/holiday` | 内置节假日包（2026、2027 官方安排，带 SHA-256）、远程包校验与回退、变化年份识别；节日分类、默认策略、一键开启、提前量、跨年保留 userDisabled | W1-07、W3-09、W4-01~03 | A4、R28.5、C6~C11 |
| `domain/rule` | RRULE 受限子集解析与展开（3.1 六步）、3.2 全部边界、DST、跨零点、时区语义、nextOccurrence + LRU | W2-01 | 3.2、A13 |
| `domain/workday` | 工作日引擎（3.5 优先级）、缺年降级、每月最后工作日、仅工作日 | W2-02 | A3 依赖 |
| `domain/lunar` | 农历端口 + 闰月策略（SKIP/FALLBACK），30 日夹取 | W2-03 | A5、A13 |
| `domain/scheduling` | 选级（T5）、幂等键（T21）、全局闹钟预算 ≤200（T1）、请求码分配、精确闹钟撤销检测（T2）、生命周期重建策略 | W2-06、W2-07 | D16、D17、A7（策略层） |
| `domain/reminder` | 提醒实例规划（全天 09:00 锚点、单次完成/推迟/跳过、多档提醒 ≤5）、稍后与升级态、改此后全部/结束重复 | W2-06、W3-02、W3-04 | A10、A11、A12 |
| `domain/delivery` | DeliveryLog 归档与重建差异、时间回拨防重复、错过判定、补课队列、送达率口径（12.2/T17/C20/C21） | W3-05、W3-06 | A6、A15、D9（计算部分） |
| `domain/home` | 今日计划聚合与去重、按来源的可用操作、首页提示条优先级 | W3-03、W3-07 | B10、B15（聚合部分） |
| `domain/timetable` | 周次解析（3.4）、学期周次、课程排程、法定假日停课、调休日按某天课表、连续节次只提醒一次、单次停课/调课、冲突检测、提醒文案 | W5-01~02 | A2、A3、A6 |
| `domain/importing` | 编码识别（UTF-8/BOM/GBK）、RFC4180 CSV、模板与列映射、逐行错误、导入幂等；ics 导入（逐事件报错、忽略项汇总、TZID/VTIMEZONE） | W6-01~02 | A1（计算部分）、R28.1~R28.4 |
| `domain/backup` | `.yoyobackup` 格式（PBKDF2-HMAC-SHA256 60 万次 + AES-256-GCM，头部作 AAD）、恢复校验、合并/替换、失败回滚、只影响目标命名空间 | W6-06 | A16、A17、D15 |
| `domain/lists` | 删除自定义清单转入收件箱、5 秒撤销 | W2-05 | A14 |
| `domain/account` | 账号切换步骤与命名空间隔离、设备标识（安装 ID + ANDROID_ID 加盐哈希，无 App Set ID）、注销冷静期（已不使用，注销改为立即删除，见 ACCOUNT-decisions A-001）、验证码节流、401 刷新一次、游客合并、登录与注册表单校验（邮箱、8 位验证码、密码） | W7-02~04 | D4（逻辑部分）、D11 |
| `domain/sync` | Outbox 合并（R38）、冲突保留双方与选择、同步四态、退避与超时、保存状态与单飞、远程配置默认值、版本门、时钟偏差 | W8-01~04 | D12 |
| `domain/compliance` | 隐私闸门与本地基础模式、权限申请时机与 MVP 清单、降级矩阵、诊断脱敏导出、无自由文本的指标与退出统计 | W9-03~05 | D1~D3（逻辑部分）、D13 |
| `domain/validation` | 字段上限（按码点计数，不截断） | W2-04 | 29.3 |

## PRD 没写清、实现时做的决定

这些决定已写在代码注释里，需要产品确认后同步进 PRD 或 SECURITY-IMPL.md：

1. **农历日夹取**：目标是“三十”但当月只有 29 天时，取当月最后一天（保证“除夕”落在腊月最后一天）。
2. **Event 增加 `lunarAnchor`**：C11 要求生日、纪念日存为农历年重复的 Event，但 31.4.1 没给存农历月日的字段。
3. **调休上班日“按某天课表上课”**：当天只用所选星期几的课表，不再叠加周末本来的课；周次取当天的实际周次。
4. **送达率分母**：实例要等它所属级别的准时窗口过完才计入分母，避免把还没到截止时间的提醒算成失败。
5. **备份口令至少 8 位**；KDF 迭代次数写在文件头里，读取时按文件头的值；测试里除生产参数用例外，其余用 12 万次以缩短测试时间。
6. **ics 自定义时区**：只信任 IANA 时区名，或只有 STANDARD、固定偏移的 VTIMEZONE；带夏令时规则的自定义时区按“未知时区”报错。
7. **公历节日与法定假日同名同日**（元旦、劳动节、国庆节）：只按法定假日提醒一次。

v0.2 Android 实现中新增、需要确认的决定：

8. **铃声由应用播放**：Android 15 通知降噪与 HyperOS 改写渠道会吞掉渠道铃声，所以渠道本身无声，闹钟级用前台服务播放系统闹钟铃声（最长 10 分钟），响铃级播放一次通知铃声并跟随静音/勿扰。用户在系统里改渠道铃声不会生效；应用内自选铃声（R26.9）尚未做。
9. **通知渠道按来源划分**（R26.1：task/course/holiday/snooze/service），提醒方式（闹钟/响铃/静默）由应用控制，不再对应渠道。
10. **"日程正文加密"范围**：事件标题、备注、草稿、提醒实例与送达记录中的标题用 Android Keystore 的 AES-GCM 加密，按 namespace 分密钥；课程名/教室未加密（R31.6 原文是"课程备注"，模型中没有该字段）。
11. **新安装不再预置示例数据**，按 R35 显示首启引导；只内置"收件箱"。0.1 版的 JSON 数据在首次启动时迁入 Room，原文件改名为 `*.migrated` 保留。
12. **学期"归档"= 非当前学期**；模型没有单独的归档字段。复制学期会复制节次、课程与时段，不复制停课/调课例外。
13. **"推迟"提供 1 小时 / 到明天两档**；日历拖拽改期对重复事件只改这一次。
14. **课程拖拽松手后询问"仅本周调课"或"修改课表"**；跨周拖拽不支持。
15. **送达自检的不可达时段与权限覆盖率**：系统没有可读的历史，暂不计入，送达率按全部到期实例计算。
16. **小组件更新**：内容在 Glance 会话内随数据、偏好和每分钟时钟重算（以前只在首次计算一次，会话存活时一直显示旧快照）；排序为定时事项 → 未定时/全天事项 → 节日节气；窄尺寸按实际高度显示多条。
17. **隐私"不同意，仅本地查看"**：进入本地模式，功能与同意后相同（本应用无任何采集）；"不同意并退出"直接退出。
18. **响铃模式的顶部横幅**：手机亮屏解锁使用中时，响铃提醒附带全屏意图，由 Android 统一显示为常驻顶部横幅（各品牌通用，不依赖 HyperOS「悬浮通知」开关）；锁屏或熄屏时仍是普通通知，不会弹出全屏页。
19. **闹钟操作响应**：点「完成 / 稍后」或划掉通知时立即停铃、收起通知；记录和重排提醒在后台完成。提醒触发后在通知发出、开始响铃时就释放广播，不再让后续点击排队等待。同一条提醒的重复操作直接忽略。
20. **首页错过提醒横幅**：只统计「还没看过」的错过提醒；打开补课列表或点横幅上的 × 即视为已看，有新的错过提醒才会再出现。首页「错过」统计数字不受影响。
21. **节日范围**：在原有基础上补充情人节、消费者权益日、愚人节、世界地球日、护士节、母亲节、父亲节、抗战胜利纪念日、万圣节、感恩节、国家公祭日、平安夜、圣诞节，以及龙抬头、上巳节、寒食节、中元节、寒衣节、下元节、北方小年、南方小年。全部由内置规则计算，不调用任何厂商日历接口；可在节日中心逐条关闭。
22. **底部导航（液态玻璃）**：参照参考视频实现。手机上是悬浮的磨砂胶囊，选中项下面是浅灰色胶囊底，中间是绿色渐变的「+」横向胶囊（新建）。按住导航栏左右拖动时，胶囊底会变成一块透明玻璃透镜跟着手指走，透镜下的图标和「+」会被放大并变绿，边缘带淡淡的彩虹光；松手或点击时，透镜滑到目标后带一点回弹缩回胶囊底。为保证流畅：透镜先动，等快到位时才切换页面（避免新页面加载卡住动画）；透镜每帧只重画、不重新生成界面；背景模糊只处理导航栏大小的区域（Android 12+；更早的系统改用更不透明的底色）。开启「减少动效」时直接切换。实现见 `core/ui/.../component/LiquidGlassBar.kt`。 颜色、尺寸、阴影等参数取自参考截图的逐像素测量，完整的参数表、Figma 样式规范和 Flutter 参考实现见 `docs/liquid-glass-nav/`。

23. **账号**：登录与注册分开：用邮箱验证码注册并设置密码，之后用密码或验证码登录，忘记密码可用验证码重设；注销账号立即删除，不再有七天冷静期；断网保持登录；本地基础模式不需要账号；本地数据暂不按账号隔离。详见 `docs/decisions/ACCOUNT-decisions.md`。

## 本环境做不到、仍需在 Android 工程中完成的

- **Android 代码**：Gradle 多模块工程、Compose 界面（28 页与 S1~S10）、导航、Design Token 与 19 个组件、AlarmManager/前台服务/通知渠道调用、Room 与迁移测试、Glance 小组件、Direct Boot、深链、无障碍、视觉精修。
- **ICU 农历适配器**：领域层只依赖 `LunarCalendarPort`。测试替身的春节日期是真实的，月长是简化值，所以 ICU 的真实月长要在 Android 端测试里验证。
- **数据**：法定节假日内置包只有已核实的 2026、2027 两年；2008~2025 年的历史数据还没做。**二十四节气**按天文算法计算（Meeus《Astronomical Algorithms》：截断 VSOP87 + 章动 + 光行差 + ΔT，见 `core/domain/.../holiday/SolarTerms.kt`），按北京时间（UTC+8）取日期，覆盖 1900~2100 年，超出范围标为不可用、不外推。单元测试 `SolarTermsTest` 用香港天文台 2025~2035 年农历对照表逐个核对全部 264 个节气日期，并核对 2025 年两分两至时刻误差不超过 2 分钟。
- **门禁工具**：lint、detekt、ktlint、Kover 覆盖率在本环境不可用。
- **后端、真机送达率实验、资质与提审、W0 的决策事项**：都需要真实服务器、设备和人员。

## 目录

```
tools/build.sh, tools/check.sh
core/model/src/main/kotlin/...      实体与时间抽象
core/model/src/test/kotlin/...      模型测试
core/domain/src/main/kotlin/...     领域逻辑（16 个包）
core/domain/src/main/resources/...  内置节假日数据
core/domain/src/test/kotlin/...     领域测试
```
