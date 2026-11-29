# DESIGN-TOKENS

本文件的结构按 W9-01a 任务文档附录 A 编写。§1–§6 的数值逐项抄自 `core/ui/src/main/java/com/yoyo/reminder/core/ui/theme/Tokens.kt`，没有任何手编。

- 两处不一致时，以代码为准；改代码时要同步改本文件。
- 业务页面只能通过 `YoyoTheme.colors`、`type`、`spacing`、`radius`、`elevation`、`motion` 取值，不得写原始颜色或 dp。

## 1. Color

浅色、深色两套，代码中的变量名分别为 `LightColors`、`DarkColors`。

附录 A 列出的语义名与代码中实际字段名的对应关系：

| 附录 A 名称 | 代码中的字段 |
|---|---|
| `onSurface` | `textPrimary` |
| `surfaceVariant` | 没有同名字段，最接近的是 `surfaceRaised`、`surfaceSunken` |
| 其余 | 与代码同名 |

| Token | 浅色 | 深色 |
|---|---|---|
| primary | `#2E7D6B` | `#8DD5C1` |
| onPrimary | `#FFFFFF` | `#00382D` |
| primaryContainer | `#CDEBE2` | `#125244` |
| onPrimaryContainer | `#0B3B30` | `#CDEBE2` |
| accent | `#F2B544` | `#F2C46B` |
| onAccent | `#2A1E00` | `#2A1E00` |
| accentContainer | `#FCE7B8` | `#5A4300` |
| onAccentContainer | `#3A2800` | `#FCE7B8` |
| success | `#2E7D32` | `#81C784` |
| warning | `#9A6B12` | `#F2C46B` |
| warningContainer | `#FCE7B8` | `#5A4300` |
| onWarningContainer | `#3A2800` | `#FCE7B8` |
| danger | `#B3261E` | `#FFB4AB` |
| dangerContainer | `#FFDAD6` | `#93000A` |
| onDangerContainer | `#410E0B` | `#FFDAD6` |
| background | `#F8F6F1` | `#121412` |
| surface | `#FFFFFF` | `#1C1E1C` |
| surfaceRaised | `#F3F1EB` | `#242624` |
| surfaceSunken | `#E9E7E0` | `#0D0F0D` |
| outline | `#8A8F88` | `#8C918A` |
| divider | `#DCDDD5` | `#3A3D39` |
| textPrimary（即 onSurface） | `#1B1C19` | `#E3E3DE` |
| textSecondary | `#55594F` | `#BEC2BA` |
| textDisabled | `#9A9D95` | `#7D817A` |
| holiday | `#C2415C` | `#FFB1BF` |
| workday | `#3F6FD8` | `#AAC7FF` |
| sourceEvent | `#2E7D6B` | `#8DD5C1` |
| sourceCourse | `#9A6B12` | `#F2C46B` |
| sourceHoliday | `#C2415C` | `#FFB1BF` |
| alarmBackground | `#103A31` | `#0B2A23` |
| onAlarm | `#FFFFFF` | `#FFFFFF` |
| scrim | `#99000000` | `#CC000000` |

**用户可选色板**（清单和课程使用，两套主题共用）：`#3F6FD8` `#E0823D` `#2E7D6B` `#8E5BD0` `#D0506A` `#5A8F3C` `#2A9DB5` `#B5852A`

## 2. Type

代码里没有 `mono` 档，第六档是 `subtitle`。

| Token | 字号 | 行高 | 字重 | 其他 |
|---|---|---|---|---|
| display | 32sp | 40sp | SemiBold | |
| title | 22sp | 28sp | SemiBold | |
| subtitle | 17sp | 24sp | Medium | |
| body | 15sp | 22sp | Normal | |
| caption | 13sp | 18sp | Normal | |
| label | 11sp | 14sp | Medium | 字距 0.3sp |
| clock（仅闹钟页表盘） | 72sp | 80sp | Light | |

## 3. Spacing

以 4dp 为基准的六档：

| xs | s | m | l | xl | xxl |
|---|---|---|---|---|---|
| 4dp | 8dp | 12dp | 16dp | 24dp | 32dp |

附加值：

| Token | 值 | 用途 |
|---|---|---|
| touch | 48dp | 最小触控区域 |
| none | 0dp | |
| gridRow | 58dp | 课程表网格的行高 |
| gridLabel | 40dp | 课程表网格的列宽 |
| hairline | 1dp | |

## 4. Radius

| small | medium | large | full |
|---|---|---|---|
| 8dp | 12dp | 16dp | 999dp（全圆） |

## 5. Elevation

| none | low | medium | high |
|---|---|---|---|
| 0dp | 0.5dp | 2dp | 6dp |

## 6. Motion

- 时长：short 150ms、medium 200ms、long 300ms；
- 缓动：统一用 `CubicBezier(0.2, 0, 0, 1)`；
- 打开“减少动效”后，三个时长全部变为 0。

### 6.1 拖拽弹簧 `MotionToken.dragSpring`（W9-01d）

底部导航选中滑块的拖拽、课程表长按拖拽课程，两处都引用这一组参数，不各写一套。

| 阶段 | 阻尼比 | 刚度 | 说明 |
|---|---|---|---|
| 拿起（lift） | 0.80 | 900 | 长按后浮起 |
| 跟手（follow） | 0.85 | 1400 | 跟随手指 |
| 落位（settle） | 0.58 | 520 | 松手后落到目标位置，带轻微回弹 |

拿起时缩放到 `liftScale` = 1.05，同时阴影加深。

## 7. Glass（v2.5 新增，W9-01a）

实现在 `core/ui/.../glass/`，参数定义在 `GlassToken.kt`。所有玻璃容器必须从下面三档中取一档，业务页面不得写裸值。

| Token | 用途 | 模糊半径 | 折射带宽 | 折射位移 | 高光强度 | 色散 | 染色透明度 | 高光边宽 | 运动放大倍数 |
|---|---|---|---|---|---|---|---|---|---|
| GlassTokens.Small | 标签、按钮、统计小卡 | 12dp | 10dp | 5dp | 0.50 | 0.010 | 0.06 | 0.8dp | 1.0 |
| GlassTokens.Medium | 常规卡片 | 18dp | 20dp | 9dp | 0.60 | 0.012 | 0.08 | 1.0dp | 1.3 |
| GlassTokens.Large | 面板、浮层、导航浮岛 | 24dp | 30dp | 13dp | 0.70 | 0.014 | 0.10 | 1.2dp | 1.6 |

> 表中各列依次对应 `GlassToken` 的字段：`blurRadius`、`refractionBand`、`refraction`、`specular`、`chroma`、`tintAlpha`、`bezelWidth`、`motionScale`。

### 7.1 分级与降级

| 条件 | GlassLevel | 表现 |
|---|---|---|
| SDK < 31 | NONE | 半透明纯色 + 渐变描边 |
| 内存 < 4GB | FAKE | 同上 |
| SDK 31 / 32，且内存 ≥ 4GB | BLUR | 背景模糊 + 渐变描边，无折射 |
| SDK ≥ 33，且内存 ≥ 4GB | LENS | 模糊 + 边缘折射 + 色散 + 镜面高光 |

开关：有效值 = 远程 `decorativeBlur` **或** 设置页“液态玻璃”本地开关，两者默认都为开（决策 D-003）。开关为关时，所有容器降为廉价档（FAKE），且不截取背景快照（决策 D-001）。

### 7.2 使用规则

1. 滚动列表里的项可以开 `live`：背景快照整页只有一份，按 `(version, blurPx)` 共享缓存（决策 D-002）。
2. 同一屏的玻璃容器不超过 12 个，其中完整折射档（LENS）不超过 6 个（W9-01b）。由 `GlassBudget` 自动执行：超出 6 个折射名额的降为简化档；超出 12 个的降为廉价档，不再采样背景。
3. 高度低于 48dp 的玻璃一律使用简化档：只做模糊和描边，不做边缘折射（W9-01b）。
4. 玻璃上的文字和图标单独一层绘制，不参与折射。
5. 只在运动时出现的色散保留：运动时 chroma 与 refraction 乘以运动系数，chroma 上限 0.02。
6. 不支持玻璃融合（morph）：Android 没有系统级的等价能力。
7. 列表的每一行是一块独立的胶囊玻璃（`YoyoGlassRow`），行与行之间留 8dp 空隙（`YoyoRowStack`），不画内部分隔线；分组标题保持纯文字，不做玻璃（W9-01b）。

## 8. 基础组件

附录 A 列出了 19 个组件，下表是它们在仓库中的现状，不存在的如实标注，没有为此新建。

| 附录 A 名称 | 仓库现状 |
|---|---|
| YoyoCard | 已有 |
| YoyoSheet | 已有 |
| YoyoTopBar | 已有 |
| YoyoListRow | 已有（另有 YoyoNavRow、YoyoEntryRow） |
| YoyoButton | 已有，参数 `variant`、`emphasis`、`enabled`、`loading` |
| YoyoChip | 已有 |
| YoyoDialog | 已有 |
| YoyoEmptyState | 已有 |
| YoyoErrorState | 已有 |
| YoyoSkeleton | 已有（另有 YoyoSkeletonList） |
| YoyoBadge | 已有，参数 `tone` |
| YoyoTextField | 已有 |
| YoyoSwitch | 以 YoyoSwitchRow 的形式存在 |
| YoyoPicker | 不存在（日期、时间选择器在业务模块中实现） |
| YoyoSnackbar | 不存在（使用 Material 的 `SnackbarHost`） |
| YoyoBanner | 不存在 |
| YoyoFab | 不存在（平板上使用 Material 的 `FloatingActionButton`） |
| YoyoNavigation | 以 LiquidGlassBar 的形式存在 |
| YoyoSwipeRow | 不存在（首页内部的私有函数 `SwipeRow`） |

仓库中另有附录 A 未列出的组件：YoyoSegmented、YoyoStat、YoyoRowsCard、YoyoSectionHeader、YoyoDivider、YoyoChipFlow、ColorDot、GlassSurface。

## 9. Capsule（W9-01c）

全 App 的胶囊都用 `YoyoCapsule` 组件。令牌是 `CapsuleToken`，通过 `YoyoTheme.capsule` 读取。业务页面只传尺寸档，不写裸值。

| 档位 | 高度 | 用途 |
|---|---|---|
| `CapsuleSize.SMALL` | 28dp | 标签：「已保存」、事件类型（事件 / 节日 / 停课） |
| `CapsuleSize.MEDIUM` | 36dp | 按钮：首页深浅色切换 |
| `CapsuleSize.LARGE` | 44dp | 底部导航选中滑块 |

- 圆角一律等于高度的一半。
- 边缘是一条 1px 的内高光边，上亮下暗（`drawCapsuleEdge`）。底部导航的选中滑块也用这一条边。
- 可点击的胶囊：按下时缩放到 `pressedScale` = 0.96，高光向下移动 `highlightShift` = 1dp。触控区域至少 48dp。

## 10. 课程配色方案（W9-01d）

共 8 套，每套 8 色，代码见 `core/ui/.../theme/CourseSchemes.kt`。

- **存储**：课程把方案中的浅色值存进现有的 `courses.color` 列，不改数据库结构。
- **深色模式**：渲染时按下表换成对应的深色值。
- **深色值的生成规则**（代码与本表同源生成）：HSL 亮度取 min(0.80, 0.70 + (L − 0.5) × 0.3)，饱和度乘 0.78。不在方案内的旧颜色也按同一规则换算。

| 方案 | 键 | 浅色（存储值） | 深色（渲染值） |
|---|---|---|---|
| 经典 | `classic` | `#3F6FD8` `#E0823D` `#2E7D6B` `#8E5BD0` `#D0506A` `#5A8F3C` `#2A9DB5` `#B5852A` | `#90A8DC` `#E0B18E` `#86C6B7` `#B59BD7` `#D897A4` `#A3C690` `#86C8D5` `#D5BA86` |
| 晨雾 | `mist` | `#6F93C4` `#8FAF9A` `#C4949A` `#9C8FC6` `#7FB0BD` `#C2A47A` `#8E9BAA` `#AE8DB3` | `#A4B7D1` `#B3C5B9` `#CEB2B5` `#B7AFD0` `#ABC5CC` `#CFBFA8` `#B4BBC3` `#C4B2C7` |
| 森林 | `forest` | `#2E7D5B` `#7FA33A` `#3F8FA0` `#A68A3D` `#5E6FB0` `#B0654A` `#5F9C8A` `#8C5E9E` | `#86C6AA` `#B7CC8F` `#92C0C9` `#CBBC91` `#A1A9C9` `#CAA699` `#A3C1B8` `#B9A3C1` |
| 海湾 | `bay` | `#1F6FB2` `#2A9DB5` `#3FA698` `#5A7FD6` `#3D5A99` `#5E9FD0` `#2E8C9E` `#7484C4` | `#7EB0D9` `#86C8D5` `#92CBC3` `#99ADDA` `#91A2C8` `#9CBED7` `#87C3CF` `#A6AED0` |
| 落日 | `sunset` | `#E0603D` `#E8913A` `#D9485F` `#E5A92E` `#C2577E` `#DB7563` `#B5664A` `#CF9447` | `#E0A08E` `#E4B88C` `#DC939F` `#E2C589` `#D19CAF` `#DDA59B` `#CCA799` `#D7BA95` |
| 莫兰迪 | `morandi` | `#A3877A` `#86998A` `#978AA6` `#AC9B80` `#8193A4` `#A6868F` `#8D9A76` `#7C8A98` | `#C1B3AD` `#B3BCB5` `#B9B3C1` `#C5BCAE` `#AFB8C1` `#C2B1B6` `#B7BEAC` `#AFB6BC` |
| 糖果 | `candy` | `#F2557A` `#F58A2E` `#2FAEDB` `#4DBD6B` `#9E6BF2` `#E0AE1F` `#2BBCAE` `#E85DBD` | `#E991A6` `#EAB486` `#8BC8DD` `#99CFA8` `#B798E9` `#E0C885` `#88D6CF` `#E496CC` |
| 极光 | `aurora` | `#6A4BC4` `#2BA393` `#3F7FE0` `#9B4FD1` `#2F9E66` `#3BA8CC` `#7E5BDB` `#1E8A8A` | `#A798D2` `#85D1C7` `#8FAFE0` `#BD97D8` `#88CEAB` `#91C5D6` `#AB99DD` `#79D2D2` |

- **单门课选色**：在编辑课程页从任意方案中挑一个颜色（`YoyoSchemePicker`）。
- **整套套用**：在课程表菜单的「配色方案」中点选一套（`YoyoSchemeList`），本学期全部课程按创建顺序依次换成这套颜色，课程多于 8 门时循环使用。
- **课程方块**：液态玻璃（GlassTokens.Small），玻璃下面是课程自己的颜色，浅色模式透明度 0.42，深色模式 0.46。停课时改为灰色（surfaceSunken，透明度 0.70），保留玻璃的描边。
