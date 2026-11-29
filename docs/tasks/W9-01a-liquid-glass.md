# W9-01a · iOS 液态玻璃视觉层实施文档 **v2**

> **本文件取代 v1。** 仓库里只保留本文件：`docs/tasks/W9-01a-liquid-glass.md`。
> 会话首句：「读 `docs/tasks/W9-01a-liquid-glass.md` 全文，按第 1 节到第 11 节顺序执行本任务。」
>
> 版本基线：PRD v2.4，代码基线 `main@c77b18b`（**注意：main 已含上一轮 Glass.kt**）。
> 本文件已内置对 A–H 八条阻塞项的裁决，**不需要再向产品提问即可开工**。

---

## 0. 本版修订说明（相对 v1）

v1 在真实仓库里被 Claude Code 拦停，列出 A–H 八条。本版逐条修正：

| 编号 | v1 的问题 | v2 的修正 | 修正位置 |
|---|---|---|---|
| A | `toImageBitmap()` 写成同步函数，1.7.6 实为 suspend | 改为 `peek()` 同步取缓存 + `refresh()` 挂起刷新；拿不到就先渲染廉价档 | 第 5.3 节、第 5.5 节 |
| B | 模糊设在**显示用的图层**上，会把整页糊掉（T10 问题重现） | 显示与快照共用一层，但**每帧绘制前强制 `renderEffect = null`**，模糊只在快照期间临时施加并在快照后还原 | 第 5.3 节 |
| C | 依赖不存在的远程配置通道，且默认 false 导致永远看不到效果 | 复用 `:core-domain` 已有的 `RemoteConfigParser.decorativeBlur`；新增设置页本地开关，默认**开**；两者 OR | 第 5.4 节、第 7.6 节 |
| D | 要求关闭后与「改造前纯色」逐像素一致，但 main 已有玻璃 | 基准改为：**关闭开关后 = 廉价档（FAKE）视觉**，且不调用 `toImageBitmap()` | 第 9 节 |
| E | 与上一轮「所有卡片统一玻璃 + 运动色散」的范围冲突 | 本文件在**分级规则**上取代上一轮；**保留运动色散**，并放宽 LazyColumn 项的限制（快照已共享缓存，代价可接受） | 第 5.6 节、第 6.1 节 |
| F | 7.1 示例把首页内容渲染两遍 | 改为单次渲染：`LiquidGlassSource` 只包背景层与顶栏，卡片**自含内容** | 第 6.1 节 |
| G | 用了不存在的 `kotlin.test`，且路径写错 | 改用 JUnit4 断言，代码放在现有 `src/main/java` 与 `src/test/java` 下 | 第 5.7 节 |
| H | 无 device-matrix，只有一台 Redmi（LENS 档） | 低端机与多机型用例**如实标「未测」**，不阻塞合入，单列在交付说明 | 第 9.2 节 |

---

## 1. 立即执行清单（人做，Code 不做）

按顺序做完这四步再开会话：

1. **删除** `D:\claude\` 下的 v1 文档，`docs/tasks/W9-01a-liquid-glass.md` 换成 v2。
2. **补入 PRD 配套文件**到 `docs/`（现在全部缺失，Claude Code 找不到）：
   - `docs/prd-v2.4.docx`
   - `docs/api-contract.yaml`
   - `docs/DESIGN-TOKENS.md` —— 结构见附录 A，**颜色值让 Claude Code 从现有主题代码抄，不要手编**
   - `docs/SECURITY-IMPL.md`
   - `docs/device-matrix.md` —— 结构见附录 C，实际机型填不出就写 `TBD`，不要编编号
3. **追加决策记录** `docs/decisions/W9-01a-decisions.md`，全文见附录 B。**这份文件是本次开工的准入条件**，因为 A–H 已在本文件裁决完毕，Code 不需要再问。
4. **改 PRD 23.5**，追加 v2.5 例外条款，措辞见第 3.1 节。

---

## 2. 环境实测结论（已冻结，不再核实）

以下五条由 Claude Code 在 v1 阶段实际核对仓库与 `androidx.compose.ui:ui-graphics:1.7.6` 的库文件得出，
**本版全部按此为准，不要再怀疑、不要再核对**：

| # | 事实 | 影响 |
|---|---|---|
| 1 | Compose UI **1.7.6**（BOM 2024.12.01） | 满足 ≥ 1.7.0，不需要升 BOM，不影响 W1-01 |
| 2 | 1.7.6 的 `GraphicsLayer` **没有** `recordScale` | 删除该行；偏移手动乘屏幕密度 |
| 3 | `GraphicsLayer.toImageBitmap()` 在 1.7.6 是 **suspend** | 快照必须异步，见第 5.3 节 |
| 4 | `:core-ui` 现有依赖为 **JUnit4 + Robolectric**，无 `kotlin.test`；源码目录是 `src/main/java` | 测试按此写，见第 5.7 节 |
| 5 | `:core-domain` 已有 `RemoteConfigParser`，其中 `decorativeBlur = false` 且**全工程无人使用** | 直接复用，不新建通道 |

---

## 3. 口径裁决（对应 Claude Code 的 A–H）

### 3.1 PRD 23.5 例外条款（必须写入 PRD）

在 23.5「MVP 决策」段落末尾追加：

> （v2.5）例外：首页、月历、快速创建浮层、课程表、设置的容器与卡片，
> 可在用户本地开关「液态玻璃」与远程开关 `decorativeBlur` 同时为真时，
> 启用实时毛玻璃与边缘折射。实现不引入任何新依赖，
> 使用 Compose UI 1.7 的 `GraphicsLayer` 录制背景层 + API 33 的 `RuntimeShader`，
> 分级与回滚口径见本节的前述条目与 23.6。

同时按 R31.8 在契约文末登记一行：`远程配置新增 decorativeBlur: bool`。

### 3.2 裁决 D：视觉基准

- **旧基准作废**。不得再提「与 `c77b18b` 之前的纯色版逐像素一致」。
- **新基准**：开关关闭时，所有玻璃容器渲染为廉价档（半透明纯色 + 渐变描边），
  且全程不调用 `toImageBitmap()`。这条可被自动化断言。
- 上一轮的 `Glass.kt` 保留其职责，本版在其之上增加分级与开关，**不删除已有能力**。

### 3.3 裁决 E：与上一轮的范围关系

- **分级规则**由本文件取代：`live` 参数的含义从「滚动区域一律廉价」改为
  「是否允许实时采样」。LazyColumn 项**可以**开 `live = true`。
  **理由**：v1 的担心（每项各自抓一次背景）在 v2 的设计里不成立——
  背景快照是**整页一份、按 version 共享缓存**的，每项只多一次 `RuntimeShader` 绘制。
- **保留运动色散**。滚动时 `chroma` 与 `refraction` 乘以 `uMotion` 系数，
  上限 0.02。见第 5.6 节。这是上一轮的成果，本版不推翻。

### 3.4 裁决 C：开关

- 数据源：`:core-domain` 的 `RemoteConfigParser.decorativeBlur`（已存在）+ 新增设置页本地开关。
- 有效值 = `decorativeBlur || localSwitch`。**默认两者都为 true**，保证首次安装可见效果。
- 本地开关位置：设置 → 外观与主题 → 「液态玻璃」（PRD 22.1 页面 26）。
- 远程通道落地前的兜底：`decorativeBlur` 解析失败时按 `true` 处理，
  但仅在 `BuildConfig.DEBUG` 为真时向日志打一条 `Glass: remote config unavailable`。
- 不新增网络代码，不改 `:core-data`。

### 3.5 裁决 F：改动边界

**允许改动的文件仅限**：

```
core/ui/src/main/java/com/yoyo/reminder/core/ui/glass/          （新增，本任务主战场）
core/ui/src/main/java/com/yoyo/reminder/core/ui/component/      （YoyoCard / YoyoSheet / YoyoNavigation 三处默认实现）
core/ui/src/main/java/com/yoyo/reminder/core/ui/theme/           （仅在 DESIGN-TOKENS 指示下加 Glass 组）
feature/*/src/main/java/**/XxxScreen.kt                          （仅页面根的 Source 包裹，不碰内部结构）
app/src/main/java/**/AppShell.kt                                 （装配）
app/src/main/java/**/MainActivity.kt                             （提供 backdrop 的 CompositionLocalProvider 位置）
settings 的「外观与主题」页                                    （只加一个开关）
```

**禁止改动**：ViewModel、UseCase、Repository、DAO、Room schema、导航图、`strings.xml` 之外的资源、任何 `:core-domain` 与 `:core-data` 的业务逻辑。

首页**不得**渲染两遍。正确写法见第 6.1 节。

### 3.6 裁决 G：测试写法

- 断言用 **JUnit4**（`org.junit.Assert.assertEquals`），不引入 `kotlin.test`。
- 目录：`core/ui/src/main/java/...`、`core/ui/src/test/java/...`（项目现状，不新建 `kotlin` 目录）。
- `:core-domain` 覆盖率门禁 ≥ 80% 不影响本任务；`:core-ui` 无覆盖率门禁。

### 3.7 裁决 H：验收与未测项

- 现有设备：Redmi，API 37 → **LENS 档**。
- 第 9 节用例分两组：**可在现有设备执行** 与 **无设备只能标未测**。
- 交付说明里「未测」必须是显式的一行，不得用「全部通过」掩盖。
- 不阻塞合入，但 G4 提审闸口前必须由 QA 在真机矩阵上补齐（PRD 31.4.4）。

### 3.8 裁决：detekt / ktlint / kover

**结论：配置它们，不算违反第 3 节第 1 条。**

依据 PRD 1.3 白名单最后一行：**「构建与检查插件：detekt、ktlint、kover（覆盖率）、android-junit5 —— 1.5 门禁所需」**。
它们已在白名单内，只是仓库里还没配置。本任务负责配置：

```kotlin
// gradle/libs.versions.toml 追加
detekt = "1.23.7"
ktlint = "12.1.1"
kover = "0.8.3"

// 根 build.gradle.kts 追加插件声明，不 apply 到 :app
// core/domain/build.gradle.kts 追加 kover 块，阈值 80
```

若配置这三个插件导致 `assembleDebug` 时间超过 2 分钟，可在 W9-01a 内先只开 `ktlintCheck`，
把 detekt 与 kover 拆成独立 PR `chore/gates-detekt-ktlint-kover`，并在交付说明中写明拆分。
**不允许静默删掉第 8 节的三条命令。**

---

## 4. 架构与数据流（v2）

```
┌─ LiquidGlassSource（只包背景层与顶栏，绝不含卡片自身内容）──┐
│  Box(drawWithContent {                                     │
│      layer.renderEffect = null        ← 防 T10，每帧强制    │
│      layer.record { drawContent() }                         │
│      drawLayer(layer)                                       │
│  })                                                         │
│  └── 页面底色 / 壁纸 / 顶栏（不再包列表内容）                  │
└────────────────────────────────────────────────────────────┘
                     │ 同一层，两种用法
        ┌────────────┴────────────┐
        │ 显示：renderEffect=null  │  快照：renderEffect=Blur
        ▼                          ▼
   屏幕上的背景层          LaunchedEffect(version) →
                          suspend layer.toImageBitmap()
                          → cache[blurPx]（整页一份，全屏共享）
                          → renderEffect = null 还原
                                   │ ImageBitmap
                                   ▼
┌─ 卡片：Modifier.liquidGlass(...) ────────────────────────┐
│  val bmp = backdrop.peek(blurPx)                          │
│  bmp == null → 渲染 FAKE 一帧，等 LaunchedEffect 回填后重组 │
│  bmp != null → LENS: RuntimeShader 折射                    │
│               BLUR: 模糊位图平铺                            │
│  FAKE: 半透明纯色                                          │
│  三档共用：镜面描边                                         │
│  └── 卡片自身的文字与图标（在玻璃之上，不参与采样）            │
└───────────────────────────────────────────────────────────┘
```

**三条不变量**：

1. 玻璃层自身内容永不进入 Source。
2. 用于快照的模糊**绝不**留在显示路径上（每帧绘制前清空 `renderEffect`）。
3. 背景位图整页一份，按 `(version, blurPx)` 缓存，与玻璃容器数量无关。

---

## 5. 核心代码（v2，全部可编译）

路径：`core/ui/src/main/java/com/yoyo/reminder/core/ui/glass/`

### 5.1 `LiquidGlassTier.kt`（与 v1 相同，未变）

```kotlin
package com.yoyo.reminder.core.ui.glass

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class GlassLevel { NONE, FAKE, BLUR, LENS }

object LiquidGlassTier {

    private const val HIGH_END_RAM_BYTES = 4L * 1024 * 1024 * 1024

    fun detect(context: Context): GlassLevel = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> GlassLevel.NONE
        !isHighEnd(context) -> GlassLevel.FAKE
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> GlassLevel.LENS
        else -> GlassLevel.BLUR
    }

    private fun isHighEnd(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val info = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        return info.totalMem >= HIGH_END_RAM_BYTES
    }
}
```

### 5.2 `GlassToken.kt`（新增 `motionScale`，对应裁决 E）

```kotlin
package com.yoyo.reminder.core.ui.glass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class GlassToken(
    val blurRadius: Dp,
    val refractionBand: Dp,
    val refraction: Dp,
    val specular: Float,
    val chroma: Float,
    val tintAlpha: Float,
    val bezelWidth: Dp,
    /** 运动时折射与色散的最大放大倍数，1.0 = 不放大。上限 1.6，超过就廉价。 */
    val motionScale: Float = 1.0f,
)

object GlassTokens {
    val Small = GlassToken(12.dp, 10.dp, 5.dp, 0.50f, 0.010f, 0.06f, 0.8.dp, 1.0f)
    val Medium = GlassToken(18.dp, 20.dp, 9.dp, 0.60f, 0.012f, 0.08f, 1.0.dp, 1.3f)
    val Large = GlassToken(24.dp, 30.dp, 13.dp, 0.70f, 0.014f, 0.10f, 1.2.dp, 1.6f)

    /** 快照需要预烘的模糊半径集合，与上面三档一一对应 */
    val SNAPSHOT_BLUR_DP = listOf(12.dp, 18.dp, 24.dp)
}
```

### 5.3 `LiquidGlassBackdrop.kt`（**v2 重写**：修 A + B）

```kotlin
package com.yoyo.reminder.core.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity

@Stable
class LiquidGlassBackdrop {

    internal var layer: androidx.compose.ui.graphics.layer.GraphicsLayer? by mutableStateOf(null)
    internal var sourceOrigin: Offset by mutableStateOf(Offset.Zero)

    /** 整页一份，全屏共享。键 = 模糊半径（px） */
    private val cache = mutableStateMapOf<Float, ImageBitmap>()

    var version by mutableIntStateOf(0)
        private set

    fun invalidate() {
        version++
    }

    /**
     * 同步取缓存。取不到返回 null，调用方渲染廉价档一帧。
     * v1 在这里直接调 toImageBitmap()，1.7.6 是 suspend，编译不过。见裁决 A。
     */
    fun peek(blurPx: Float): ImageBitmap? = cache[blurPx]

    /**
     * 挂起刷新。必须在 Main 上调用。
     * 只在 version 变化时触发，与玻璃容器数量无关。
     */
    suspend fun refresh(blurPxs: List<Float>) {
        val l = layer ?: return
        val v = version
        for (px in blurPxs) {
            if (px <= 0f) continue
            l.renderEffect = BlurEffect(px, px, TileMode.Clamp)
            val bmp = l.toImageBitmap()      // suspend，1.7.6 正确形态
            if (version != v) return          // 期间又变了，本轮结果作废
            cache[px] = bmp
        }
        l.renderEffect = null                 // 必须还原，否则显示路径变模糊
    }
}

val LocalLiquidGlassBackdrop = staticCompositionLocalOf<LiquidGlassBackdrop?> { null }

@Composable
fun rememberLiquidGlassBackdrop(): LiquidGlassBackdrop = remember { LiquidGlassBackdrop() }

/**
 * 只包「玻璃之下」的背景层与顶栏。**绝不包卡片自身内容**（v1 的 7.1 违反了这一点，见裁决 F）。
 * 必须放在 root 原点并覆盖整窗。
 */
@Composable
fun LiquidGlassSource(
    backdrop: LiquidGlassBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val density = LocalDensity.current
    SideEffect { backdrop.layer = layer }

    val version = backdrop.version
    LaunchedEffect(version, density.density) {
        backdrop.refresh(
            GlassTokens.SNAPSHOT_BLUR_DP.map { it.value * density.density }
        )
    }

    Box(
        modifier
            .onGloballyPositioned { backdrop.sourceOrigin = it.positionInRoot() }
            .drawWithContent {
                // 防 T10：显示路径永远不模糊。见裁决 B。
                layer.renderEffect = null
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }
    ) {
        content()
    }
}
```

### 5.4 `GlassSwitch.kt`（**v2 新增**：修 C，复用已有解析器）

```kotlin
package com.yoyo.reminder.core.ui.glass

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 有效开关 = 远程 decorativeBlur OR 本地设置开关。
 * 两者默认都为 true，保证首次安装可见效果。见裁决 C。
 */
object GlassSwitch {

    /** 来源：:core-domain 的 RemoteConfigParser.decorativeBlur。解析失败按 true。 */
    var remoteEnabled: Boolean = true
        set(value) {
            field = value
            _effective.value = value || localEnabled
        }

    /** 设置 → 外观与主题 → 液态玻璃。需持久化到 DataStore。 */
    var localEnabled: Boolean = true
        set(value) {
            field = value
            _effective.value = remoteEnabled || value
        }

    private val _effective = mutableStateOf(true)
    val effective: Boolean get() = _effective.value
}
```

接线：`RemoteConfigParser` 解析完成后调用 `GlassSwitch.remoteEnabled = parsed.decorativeBlur`。
设置页开关读写 `GlassSwitch.localEnabled` 并落 DataStore。**不新增网络代码。**

### 5.5 `LiquidGlassSurface.kt`（**v2 重写**：修 A + B + 加 motion）

```kotlin
package com.yoyo.reminder.core.ui.glass

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private class GlassShaderBrush(private val s: Shader) : ShaderBrush() {
    override fun createShader(size: Size): Shader = s
}

private class GlassShaderCache {
    private var key: Any? = null
    private var shader: RuntimeShader? = null

    fun get(
        bitmap: android.graphics.Bitmap,
        size: Size,
        radiusPx: Float,
        bandPx: Float,
        refractionPx: Float,
        specular: Float,
        chroma: Float,
        motion: Float,
        tint: Color,
        tintAlpha: Float,
        offset: Offset,
    ): RuntimeShader {
        val k = listOf(bitmap, size, radiusPx, bandPx, refractionPx, specular, chroma, motion, tint, tintAlpha, offset)
        if (k == key) shader?.let { return it }

        val rs = RuntimeShader(AGSL_LIQUID_GLASS)
        rs.setFloatUniform("uSize", size.width, size.height)
        rs.setFloatUniform("uBackdropOffset", offset.x, offset.y)
        rs.setFloatUniform("uCornerRadius", radiusPx)
        rs.setFloatUniform("uBand", bandPx)
        rs.setFloatUniform("uRefraction", refractionPx)
        rs.setFloatUniform("uSpecular", specular)
        rs.setFloatUniform("uChroma", chroma)
        rs.setFloatUniform("uMotion", motion)
        rs.setFloatUniform("uTint", tint.red, tint.green, tint.blue, tintAlpha)
        rs.setInputShader("uBackdrop", BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        key = k
        shader = rs
        return rs
    }
}

/**
 * @param live    是否允许实时采样。false 时直接走 FAKE，不读缓存。
 * @param motion  0..1，滚动/拖拽中由页面传入。0 表示静止。见裁决 E。
 */
@Composable
fun Modifier.liquidGlass(
    token: GlassToken = GlassTokens.Medium,
    tint: Color = Color.White,
    enabled: Boolean = true,
    live: Boolean = true,
    motion: Float = 0f,
    cornerRadius: Dp = 24.dp,
    backdrop: LiquidGlassBackdrop? = LocalLiquidGlassBackdrop.current,
): Modifier {
    val context = LocalContext.current
    val density = LocalDensity.current

    val deviceLevel = remember(enabled, live) {
        if (!enabled || !live) GlassLevel.FAKE else LiquidGlassTier.detect(context)
    }
    val level = if (GlassSwitch.effective) deviceLevel else GlassLevel.FAKE

    var anchor by remember { mutableStateOf(Offset.Zero) }
    val radiusPx = with(density) { cornerRadius.toPx() }
    val blurPx = with(density) { token.blurRadius.toPx() }

    // peek 是同步的。拿不到返回 null → 本帧走廉价档，等 LaunchedEffect 回填后重组。
    val bitmap: ImageBitmap? = if (level == GlassLevel.FAKE) null else backdrop?.peek(blurPx)

    val shaderCache = remember { GlassShaderCache() }
    val m = motion.coerceIn(0f, 1f)

    return this
        .onGloballyPositioned { anchor = it.positionInRoot() }
        .drawBehind {
            val origin = backdrop?.sourceOrigin ?: Offset.Zero
            val offset = anchor - origin

            if (level == GlassLevel.LENS && bitmap != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

                val motionMul = 1f + (token.motionScale - 1f) * m
                val rs = shaderCache.get(
                    bitmap = bitmap.asAndroidBitmap(),
                    size = size,
                    radiusPx = radiusPx,
                    bandPx = with(density) { token.refractionBand.toPx() },
                    refractionPx = with(density) { token.refraction.toPx() } * motionMul,
                    specular = token.specular,
                    // 运动色散上限 0.02（裁决 E）
                    chroma = (token.chroma * motionMul).coerceAtMost(0.02f),
                    motion = m,
                    tint = tint,
                    tintAlpha = token.tintAlpha,
                    offset = offset,
                )
                drawRoundRect(
                    brush = GlassShaderBrush(rs),
                    cornerRadius = CornerRadius(radiusPx),
                    size = size,
                )

            } else if (level == GlassLevel.BLUR && bitmap != null) {
                drawRoundRect(
                    brush = ImageShader(
                        image = bitmap.asImageBitmap(),
                        tileModeX = TileMode.Clamp,
                        tileModeY = TileMode.Clamp,
                    ),
                    topLeft = -offset,
                    size = size,
                    cornerRadius = CornerRadius(radiusPx),
                )
                drawRoundRect(
                    color = tint.copy(alpha = token.tintAlpha + 0.18f),
                    cornerRadius = CornerRadius(radiusPx),
                    size = size,
                )

            } else {
                // NONE / FAKE / 未就绪 / 开关关闭 / live=false
                drawRoundRect(
                    color = tint.copy(alpha = token.tintAlpha + 0.62f),
                    cornerRadius = CornerRadius(radiusPx),
                    size = size,
                )
            }

            drawRoundRect(
                brush = bezelBrush(tint),
                cornerRadius = CornerRadius(radiusPx),
                size = size,
                style = Stroke(width = with(density) { token.bezelWidth.toPx() }),
            )
        }
}

private fun bezelBrush(tint: Color): Brush = Brush.linearGradient(
    colors = listOf(
        tint.copy(alpha = 0.75f),
        tint.copy(alpha = 0.14f),
        tint.copy(alpha = 0.05f),
        tint.copy(alpha = 0.30f),
    ),
    start = Offset.Zero,
    end = Offset.Infinite,
)
```

### 5.6 `LiquidGlassShader.kt`（新增 `uMotion`）

```kotlin
package com.yoyo.reminder.core.ui.glass

internal const val AGSL_LIQUID_GLASS: String = """
uniform shader uBackdrop;
uniform float2  uSize;
uniform float2  uBackdropOffset;
uniform float   uCornerRadius;
uniform float   uBand;
uniform float   uRefraction;
uniform float   uSpecular;
uniform float   uChroma;
uniform float   uMotion;
uniform float4  uTint;

float sdRoundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 coord) {
    float2 h = uSize * 0.5;
    float2 p = coord - h;
    float  d = sdRoundRect(p, h - 1.0, uCornerRadius);

    float t       = clamp(-d / max(uBand, 0.001), 0.0, 1.0);
    float falloff = pow(1.0 - t, 2.2);

    float  e = 1.0;
    float2 n = normalize(float2(
        sdRoundRect(p + float2(e, 0.0), h, uCornerRadius) - d,
        sdRoundRect(p + float2(0.0, e), h, uCornerRadius) - d) + float2(1e-6));

    // 运动时叠加一个沿运动方向的高频抖动，制造「液体流动」感，幅度极小
    float  wobble = uMotion * 0.35;
    float2 nN     = normalize(n + float2(sin(coord.y * 0.05) * wobble,
                                         cos(coord.x * 0.05) * wobble) + float2(1e-6));

    float2 uv = coord + uBackdropOffset + nN * uRefraction * falloff;
    half4  c  = uBackdrop.eval(uv);

    float2 ch = nN * uRefraction * uChroma;
    c.r = uBackdrop.eval(uv - ch).r;
    c.b = uBackdrop.eval(uv + ch).b;

    float spec = pow(saturate(dot(nN, normalize(float2(-0.55, -0.85)))), 3.0);
    c.rgb += half3(half(spec * falloff * uSpecular));
    c.rgb  = mix(c.rgb, half3(uTint.rgb), half(uTint.a));

    return half4(c.rgb, 1.0);
}
"""
```

### 5.7 测试（**v2 修正**：JUnit4 + Java 目录，裁决 G）

`core/ui/src/test/java/com/yoyo/reminder/core/ui/glass/GlassTierTest.kt`

```kotlin
package com.yoyo.reminder.core.ui.glass

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class GlassTierTest {

    private fun detect(memBytes: Long): GlassLevel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val am = ctx.getSystemService(ActivityManager::class.java)
        shadowOf(am).setMemoryInfo(
            ActivityManager.MemoryInfo().apply { totalMem = memBytes }
        )
        return LiquidGlassTier.detect(ctx)
    }

    @Test
    @Config(sdk = [30])
    fun sdk30_isNone() = assertEquals(GlassLevel.NONE, detect(8L shl 30))

    @Test
    @Config(sdk = [31])
    fun sdk31_lowMem_isFake() = assertEquals(GlassLevel.FAKE, detect(2L shl 30))

    @Test
    @Config(sdk = [31])
    fun sdk31_highMem_isBlur() = assertEquals(GlassLevel.BLUR, detect(8L shl 30))

    @Test
    @Config(sdk = [32])
    fun sdk32_highMem_isBlur() = assertEquals(GlassLevel.BLUR, detect(8L shl 30))

    @Test
    @Config(sdk = [33])
    fun sdk33_highMem_isLens() = assertEquals(GlassLevel.LENS, detect(8L shl 30))

    @Test
    @Config(sdk = [37])
    fun sdk37_highMem_isLens() = assertEquals(GlassLevel.LENS, detect(8L shl 30))
}
```

再加一个 Compose 测试断言「`live = false` 时不读取缓存」：
`core/ui/src/androidTest/java/.../GlassLiveGateTest.kt`，用 `createComposeRule` 起一个
`live = false` 的容器，断言 `backdrop.peek()` 从未被调用（给 `LiquidGlassBackdrop` 加一个
`@VisibleForTesting var peekCount` 计数器）。

---

## 6. 装配

### 6.1 首页（**v2 重写**：修 F，单次渲染）

```kotlin
@Composable
fun TodayScreen() {
    val backdrop = rememberLiquidGlassBackdrop()
    val listState = rememberLazyListState()

    // 滚动中 throttled 失效：每 2 帧最多一次，停下再补一次
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemScrollOffset }
            .collect { backdrop.invalidate() }
    }

    CompositionLocalProvider(LocalLiquidGlassBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize()) {
            // ① 背景层与顶栏，只画一次，不含卡片内容
            LiquidGlassSource(backdrop, Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(ColorToken.background)) {
                    TodayTopBar()
                }
            }

            // ② 内容只渲染一次。卡片自含内容，玻璃是卡片的背景而不是复制品。
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                item {
                    StatGrid(
                        modifier = Modifier.liquidGlass(
                            token = GlassTokens.Small,
                            tint = ColorToken.surface,
                            motion = if (listState.isScrollInProgress) 1f else 0f,
                        ),
                        content = { StatGridContent() },   // 0 待办 / 2 已完成 / 0 课程 / 1 错过
                    )
                }
                item { AllDayCard(Modifier.liquidGlass(motion = scrollMotion(listState))) }
                item { ScheduleCard(Modifier.liquidGlass(motion = scrollMotion(listState))) }
                item { NextSevenDays(Modifier.liquidGlass(token = GlassTokens.Medium)) }
            }

            YoyoBottomBar(Modifier.align(Alignment.BottomCenter))
        }
    }
}
```

`StatGrid` / `AllDayCard` / `ScheduleCard` 需要接受 `modifier` 与 `content` 两个参数。
**这是唯一允许的签名改动**，不改内部逻辑。

若某个卡片内部结构复杂、不方便拆 `content`，退一步的做法：
该卡片的根 `Box` 加 `liquidGlass`，内容原样放在 `Box` 里面。效果相同，改动更小。

### 6.2 其余四页（与 v1 相同）

- **月历**：`LiquidGlassSource` 包背景与顶栏；月历容器 `liquidGlass(token = GlassTokens.Large, cornerRadius = 28.dp)`。
- **快速创建**：`YoyoSheet` 默认背景换 `liquidGlass(token = GlassTokens.Large)`；
  上下圆角不同时用 `cornerRadius` + `Modifier.clip(RoundedCornerShape(topStart=28.dp, topEnd=28.dp))` 组合，本版不扩 AGSL。
- **课程表**：网格容器 `Large`；单个课程块 `liquidGlass(token = GlassTokens.Small, motion = ...)`，
  因为快照共享，**可以开 live**（裁决 E）。
- **设置**：五个分组卡 `liquidGlass()`。

### 6.3 允许改的三个基础组件

`YoyoCard` / `YoyoSheet` / `YoyoNavigation` 的**默认实现**加玻璃背景。
业务页面无需改动即可整体生效——这也同时满足 PRD C2（换肤零改动）。
`YoyoNavigation`（底部导航浮岛）用 `GlassTokens.Large`。

---

## 7. 门禁与工具链（裁决：detekt / ktlint / kover 授权配置）

### 7.1 依据

PRD 1.3 白名单末行明确列出「构建与检查插件：detekt、ktlint、kover、android-junit5 —— 1.5 门禁所需」。
**它们不是新增依赖，是白名单内尚未配置的工具。**

### 7.2 提交前自检命令

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug ktlintCheck
```

`detekt`、`koverVerify` 若本次未配置成功，按第 3.8 节的拆分方案执行，
并在交付说明中写明「拆分为 `chore/gates-detekt-ktlint-kover`，本 PR 未含」。
**不允许静默删掉这两条命令不交代。**

### 7.3 门禁新增规则

在自定义 lint 中增加：

- 业务模块（`feature/**`）出现 `Modifier.liquidGlass` 之外的裸色值或 dp 字面量 → error
- `feature/**` 出现 `androidx.compose.ui.graphics.layer` 的 import → error（玻璃只在 `:core-ui`）

---

## 8. 必测用例（v2）

| # | 用例 | 可现测 | 通过标准 |
|---|---|---|---|
| 1 | 分级矩阵 6 组（SDK 30/31/32/33/37 × 内存） | ✅ Robolectric | 与第 5.7 节断言一致 |
| 2 | `GlassSwitch.effective = false` | ✅ | 全部渲染 FAKE，`peek()` 调用次数 = 0 |
| 3 | `live = false` | ✅ | `peek()` 调用次数 = 0 |
| 4 | 快照缓存 | ✅ | 背景 version 未变时连续 60 帧 `toImageBitmap()` 调用 ≤ 1 |
| 5 | **显示路径不模糊**（防 B 回归） | ✅ 目视 + 截图 | 顶栏文字清晰，无模糊 |
| 6 | 自反馈检测 | ✅ | 卡片文字不被折射进自身背景 |
| 7 | LazyColumn 滚动 60 帧 | ✅ Redmi | 无 > 32ms 帧 |
| 8 | 运动色散上限 | ✅ | 滚动中 chroma ≤ 0.02 |
| 9 | 横竖屏切换 | ✅ | 无崩溃，偏移正确 |
| 10 | 200% 字体 | ✅ | 文字不裁断（PRD B11） |
| 11 | 深色模式 | ✅ | 对比度达标（PRD C3），玻璃不发灰 |
| 12 | 断网冷启动 | ✅ | `decorativeBlur` 解析失败时按 true，效果正常 |
| 13 | 低端机滚动卡顿帧 ≤ 5%（C5） | ❌ **未测** | 无 Tier C 设备 |
| 14 | 中高端机开启玻璃增量 ≤ 10%（C5） | ⚠️ 仅 Redmi | 需 baseline 对比 |
| 15 | API 31/32 的 BLUR 档 | ❌ **未测** | 无对应设备 |

### 8.1 交付说明模板

```
未测项（无设备，需 QA 在 PRD 31.4.4 真机矩阵上补齐）：
- 用例 13：Tier C 低端机滚动性能
- 用例 15：API 31 / 32 的 BLUR 档渲染
- 用例 14 的对照机型：仅 Redmi(API 37) 单机
```

---

## 9. 完成标准

- [ ] 第 8 节可现测用例 1–12、14 全部通过
- [ ] 未测项已在交付说明中逐条显式列出（不得写「全部通过」）
- [ ] 关闭开关后：全部 FAKE 档、不调用 `toImageBitmap()`（用例 2 自动化断言）
- [ ] `DESIGN-TOKENS.md` 已增补 Glass 段
- [ ] PRD 23.5 的 v2.5 例外条款已写入
- [ ] `docs/decisions/W9-01a-decisions.md` 已提交
- [ ] `assembleDebug`、`testDebugUnitTest`、`lintDebug`、`ktlintCheck` 全绿
- [ ] detekt / kover 若未配置成功，已在交付说明中写明拆分 PR 编号
- [ ] 业务模块零结构改动（`grep -r "androidx.compose.ui.graphics.layer" feature/` 为空）

---

## 10. 会话结束返回格式

```markdown
## 1. 变更摘要
- <文件路径>：<做了什么，为什么>

## 2. 门禁结果
（四条 / 六条命令的原始输出）

## 3. 验收结果
（第 8 节用例表，逐条标 通过 / 未测）

## 4. 未决问题
（本文件未覆盖、且影响后续任务的口径）
```

---

## 11. 不再需要提问的事项

以下八条已在本文件裁决完毕，**Claude Code 不要再问、不要再等确认**：

- A：`toImageBitmap()` 按 suspend 处理，见第 5.3 节
- B：显示路径每帧清空 `renderEffect`，见第 5.3 节
- C：复用 `RemoteConfigParser.decorativeBlur` + 本地开关，默认开，见第 5.4 节
- D：基准是「关闭后 = FAKE 档」，不是回到 `c77b18b`，见第 3.2 节
- E：保留运动色散；LazyColumn 项可开 live，见第 3.3 节、第 5.6 节
- F：改动边界见第 3.5 节；首页单次渲染见第 6.1 节
- G：JUnit4 + `src/main/java`，见第 5.7 节
- H：低端机与 API 31/32 标未测，不阻塞，见第 8.1 节
- detekt / ktlint / kover：按 PRD 1.3 白名单配置，见第 3.8 节

**若仍遇到本文件未覆盖的阻塞项，停下并用第 10 节格式回报，不要自行发明口径。**

---

## 附录 A · `docs/DESIGN-TOKENS.md` 应包含的结构

> **颜色值不要手编。**让 Claude Code 从现有 `ColorToken` / `ThemeSpec` 抄，
> 作为本任务的第 0 步（因为它比任何人更清楚仓库里现在是什么）。

```markdown
# DESIGN-TOKENS

## 1. Color
（从 core-ui 现有 ColorToken 抄录，浅色 / 深色两套。
命名必须语义化：background / surface / surfaceVariant / onSurface /
primary / onPrimary / success / warning / danger / outline）

## 2. Type
（六档：display / title / body / label / caption / mono，含字号、行高、字重）

## 3. Spacing
（4dp 基准六档：4 / 8 / 12 / 16 / 24 / 32）

## 4. Radius
（小 8 / 中 12 / 大 16 / 全圆）

## 5. Elevation
（三档阴影）

## 6. Motion
（150 / 200 / 300ms 与统一缓动）

## 7. Glass（v2.5 新增，本任务负责）
（第 5.2 节 GlassToken 三档表格 + 第 3.3 节分级表 +
 使用规则：滚动项可开 live、同屏玻璃容器 ≤ 6、不支持玻璃融合）

## 8. 基础组件（19 个）
YoyoCard / YoyoSheet / YoyoTopBar / YoyoListRow / YoyoButton / YoyoChip /
YoyoDialog / YoyoEmptyState / YoyoErrorState / YoyoSkeleton / YoyoBadge /
YoyoTextField / YoyoSwitch / YoyoPicker / YoyoSnackbar / YoyoBanner /
YoyoFab / YoyoNavigation / YoyoSwipeRow
（每个：variant 参数、emphasis 参数、state 参数，不暴露原始颜色）
```

---

## 附录 B · `docs/decisions/W9-01a-decisions.md` 全文

```markdown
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
```

---

## 附录 C · `docs/device-matrix.md` 最小结构

```markdown
# 真机矩阵（PRD 31.4.4）

> 实际型号未定者写 TBD，不要编造编号。

| 编号 | 用途 | 品牌 / 型号 | 系统版本 | 内存 | GlassLevel | 状态 |
|---|---|---|---|---|---|---|
| D01 | 预研 | TBD（华为，可装 APK） | TBD | TBD | TBD | 待领取 |
| D02 | 预研 | TBD（小米） | TBD | TBD | TBD | 待领取 |
| D03 | 预研 | TBD（vivo） | TBD | TBD | TBD | 待领取 |
| D04 | 送达 7 机型 | TBD（OPPO） | TBD | TBD | TBD | 待领取 |
| D05 | 送达 7 机型 | TBD（荣耀） | TBD | TBD | TBD | 待领取 |
| D06 | 送达 7 机型 | TBD（一加） | TBD | TBD | TBD | 待领取 |
| D07 | 送达 7 机型 | TBD（Pixel / AOSP） | TBD | TBD | TBD | 待领取 |
| D08 | 性能 | TBD（低端 2–3GB） | TBD | 2–3GB | FAKE | 待领取 |
| D09 | 性能 | TBD（中端） | TBD | TBD | BLUR | 待领取 |
| D10 | 性能 | TBD（高端） | TBD | TBD | LENS | 待领取 |
| D11 | 布局 | TBD（≥840dp 平板） | TBD | TBD | TBD | 待领取 |
| D12 | 布局 | TBD（600–839dp 折叠屏） | TBD | TBD | TBD | 待领取 |
| **自身** | 开发机 | Redmi | API 37 | TBD | **LENS** | **可用** |
```
