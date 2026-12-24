# 在 Android Studio 里测试、打包、上架

适用于 Android Studio Ladybug（2024.2）及以后版本，AGP 8.7.3、Gradle 8.14.3。

## 1. 打开工程

1. **File > Open**，选仓库根目录 `yoyo-reminder`（有 `settings.gradle.kts` 的那一层）。
2. **Settings > Build, Execution, Deployment > Build Tools > Gradle > Gradle JDK** 选 **17**（Android Studio 自带的 jbr-17 或 `D:\Android\jdk-17…` 都行）。
3. 等 Gradle Sync 完成。`local.properties` 里要有 `sdk.dir`；用真机调试时可以在里面用 `pocketbase.baseUrl` 覆盖默认的账号服务地址。内置 AI 现在走服务端代理，DeepSeek Key 不再放进 `local.properties` 或 APK（见第 6 节）。

工程默认开了 Gradle 构建缓存、并行构建和配置缓存（`gradle.properties`），第二次起的构建会快很多。

## 2. 构建变体（Build Variants 面板）

| 变体 | 用途 | 应用 ID |
| --- | --- | --- |
| `debug` | 日常开发、调试 | `com.yoyo.reminder` |
| `profile` | 测流畅度（关闭调试，接近正式版性能） | `com.yoyo.reminder` |
| `e2e` | 跑端到端测试，数据和其他变体完全隔离 | `com.yoyo.reminder.e2e` |
| `release` | 上架包：R8 压缩混淆 + 资源裁剪 | `com.yoyo.reminder` |
| `nonMinifiedRelease` / `benchmarkRelease` | 生成 Baseline Profile、测启动速度（由插件自动创建） | `com.yoyo.reminder.bench` |

## 3. 在模拟器或真机上运行

**模拟器**：**Device Manager > Create Virtual Device**，选 Pixel 8 这类机型，系统镜像选 **API 35（Google APIs，x86_64）**。要生成 Baseline Profile 的话，用 Google APIs 镜像，不要用 Google Play 镜像（后者没有 root，生成会失败）。

**真机**：打开开发者选项和 USB 调试。魅族、小米、OPPO、vivo 这类国产系统还要额外打开 **"USB 安装"**（有的叫"通过 USB 安装应用"），否则安装会报 `INSTALL_FAILED_USER_RESTRICTED`。

**小米 / 红米（HyperOS）额外注意**（在红米 K80、Android 17 上实测）：
- 每次通过 USB 安装都会在手机上弹确认框，**几秒内不点就会被当成取消**。Android Studio 跑测试时会依次装好几个 APK，要盯着手机逐个点"继续安装"。
- 打开 **"USB 调试（安全设置）"**，否则测试程序没法从后台打开界面，测试会一直卡住（logcat 里能看到 `Abort background activity starts`）。如果开了之后还卡，在 **设置 > 应用管理** 里给 `com.yoyo.reminder.e2e` 和 `com.yoyo.reminder.core.ui.test` 打开 **其他权限 > 后台弹出界面**。
- 模拟器没有这些限制，日常跑测试用模拟器最省事。

选好变体后点 **Run ▶**。

## 4. 测试

| 测试 | 位置 | 怎么跑 |
| --- | --- | --- |
| 单元测试（JVM，不用设备） | 各模块 `src/test` | `./gradlew :core-model:test :core-domain:test testDebugUnitTest`，或在 `src/test` 上右键 **Run Tests** |
| 端到端测试（首次同意隐私 → 首页、四个标签页都能打开、快速新增一条提醒） | `app/src/androidTest` | 先把 Build Variants 切到 **e2e**，再在 `app/src/androidTest` 上右键 **Run 'Tests in …'**；命令行：`./gradlew :app:connectedE2eAndroidTest` |
| 基础组件 Compose UI 测试 | `core/ui/src/androidTest` | 右键 **Run**；命令行：`./gradlew :core-ui:connectedDebugAndroidTest` |
| 代码检查 | — | `./gradlew ktlintCheck detekt :app:lintRelease` |

端到端测试用 Test Orchestrator，每个用例前会清空 **e2e 应用自己的**数据，所以每个用例都是从全新安装的状态开始跑。手机上装着的 debug 版或正式版不受影响。

## 5. Baseline Profile（冷启动加速）

Baseline Profile 会把启动和常用页面要用的代码在安装时提前编译好，冷启动更快，切换页面也更顺。

**现状**：配置文件已经在红米 K80（Android 17）上生成好，放在 `app/src/release/generated/baselineProfiles/`（约 2.2 万条规则）。实测 R8 正式包的冷启动中位数从 **400.8 ms 降到 357.3 ms（-11%）**。K80 是旗舰机，中低端机型通常提升更明显。改动了启动流程或主要页面之后，按下面的步骤重新生成一次。

1. 准备一台 **Android 13 及以上的真机**，或者一个 **Google APIs 镜像的模拟器**（API 28 及以上）。
2. 在 Android Studio 的运行配置下拉框里选 **Generate Baseline Profile for app**（插件会自动创建这个配置），或者运行 `./gradlew :app:generateReleaseBaselineProfile`。
3. 生成结果在 `app/src/release/generated/baselineProfiles/baseline-prof.txt` 和 `startup-prof.txt`。**把这两个文件提交进 git**，之后打的每一个 release 包都会带上。
4. 想看效果：`./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest`，结果里对比 `startupWithoutProfile` 和 `startupWithProfile` 两项的 `timeToInitialDisplayMs`。

App 内依赖了 `profileinstaller`，所以从国内应用商店或者直接装 APK 时，配置也同样会生效。

## 6. 打包上架

### 6.1 签名密钥（只做一次，务必备份）

1. **Build > Generate Signed App Bundle or APK > Android App Bundle > Create new…**，把密钥库建在仓库**外面**，比如 `D:\yoyo-reminder-core\yoyo-release.jks`。
2. 复制 `keystore.properties.example` 为 `keystore.properties`（放在仓库根目录，已在 `.gitignore` 里），填上路径和密码。之后命令行的 `./gradlew :app:bundleRelease` 也会自动签名。
3. **把 .jks 文件和密码备份到至少两个地方。** 密钥一旦丢失，这个应用就再也无法发布更新。

### 6.2 每次发版

1. 在 `app/build.gradle.kts` 里把 `versionCode` 加 1，并更新 `versionName`。
2. 先在 `release` 变体上实际跑一遍主要流程，确认 R8 混淆没有误删代码。
3. 打包：**Build > Generate Signed App Bundle or APK**，或者 `./gradlew :app:bundleRelease`（输出 AAB）和 `./gradlew :app:assembleRelease`（输出 APK）。
   - Google Play 收 **AAB**：`app/build/outputs/bundle/release/app-release.aab`
   - 国内商店（华为、小米、OPPO、vivo、应用宝等）多数收 **APK**：`app/build/outputs/apk/release/app-release.apk`
4. **保存这次的 `app/build/outputs/mapping/release/mapping.txt`**，和版本号一起存档。线上报错的堆栈是混淆过的，要靠它还原。Play Console 可以把它作为"反混淆文件"上传；本地可以用 Android Studio 的 **Code > Analyze Stack Trace** 或 SDK 自带的 `retrace` 还原。

### 6.3 上架前要准备的材料（工程里做不了，需要你自己办）

- **App 备案**（在中国大陆分发必须做）：通过云服务商或接入商办理，拿到备案号后才能在国内商店上架。
- **软件著作权**：华为、小米等商店的部分类目会要求。
- **开发者账号**：各商店分别注册；Google Play 需要一次性付费的开发者账号。
- **隐私政策网址**、应用图标、截图、应用简介。
- **隐私政策要和功能保持一致**：`server/pocketbase/pb_public/privacy.html` 已写明邮箱验证码与密码、AI 导入会把内容发给 DeepSeek；以后如果接入云同步、统计等功能，要同步更新该页面和应用内隐私说明。
- **内置 AI 已改为服务端代理**：App 通过自己的 PocketBase `pb_hooks/ai_proxy.pb.js` 调 DeepSeek，Key 只放在服务器的 `pocketbase.env` 中。打包前确认 `local.properties` 和代码里没有残留 DeepSeek Key；完整流程见 [deployment.md](deployment.md)。

## 7. 崩溃与 ANR 记录

App 没有接入任何第三方统计 SDK（隐私政策里这么承诺过），所以崩溃和 ANR 都只记在本机：

- 未捕获异常：进程退出前把异常链和前 12 层调用栈写进设备保护存储里的 `diag/crashes.log`。
- Android 11 及以上：下次启动时读取系统记录的上一次退出原因，包括 ANR、原生崩溃、因内存不足被杀等。
- 用户在 **设置 > 反馈与诊断** 生成诊断包时，这些记录会和最近 7 天的日志合在一起，同样经过脱敏，用户确认后手动分享给你。
- 正式包里的类名和方法名是混淆过的，拿到堆栈后用对应版本的 `mapping.txt` 还原即可。
