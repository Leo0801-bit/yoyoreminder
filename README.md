# 悠悠提醒（Yoyo 提醒）

一款 Android 日程提醒 App：日程、课程表、节假日和农历放在一起，到点可靠地提醒你。

使用 Kotlin 与 Jetpack Compose 编写，以 [GPL-3.0](LICENSE) 许可证开源。

## 功能

- **日程与提醒**：重复规则、多档提醒，闹钟 / 响铃 / 静默三种提醒方式，可稍后提醒，错过的提醒会汇总显示
- **课程表**：周课表、拖拽调课、冲突检测；可从文件导入，也可用 AI 识别课表
- **日历**：月历、农历、二十四节气、节日和法定节假日（休 / 班）
- **ICS**：导入、导出和订阅日历
- **桌面小组件**：2×2、4×2、4×4
- **备份与恢复**：备份文件用口令加密
- **多语言**：含简体中文、英语、日语、韩语、德语、西班牙语、法语（部分界面文字暂为英文）

## 下载安装

在 [Releases](https://github.com/Leo0801-bit/yoyoreminder/releases) 页面下载 APK，在手机上打开安装。需要 **Android 8.0 或更高版本**。

首次安装时，系统可能会询问是否允许安装未知来源的应用，按提示允许即可。为保证准时提醒，请按 App 内的引导开启通知、精确闹钟和自启动等权限。

## 账号与隐私

- 可以不注册，使用**本地基础模式**：不联网，日程只保存在手机上。
- 登录账号后可使用 App 自带的 AI 课表识别。官方 APK 连接作者维护的服务器，AI 有每日总额度，用完后当天不可用；也可以在设置里填写自己的 AI 服务。
- 目前没有云同步，换手机请使用备份与恢复。
- 隐私政策见 App 内「关于与隐私」。

## 自己编译

需要 JDK 17 和 Android SDK（platform 35、build-tools 35.0.0）。用 Android Studio 打开项目，或在 `local.properties` 中设置 `sdk.dir` 后运行：

```bash
./gradlew :app:assembleDebug
```

APK 输出到 `app/build/outputs/apk/debug/`。debug 包默认连接本机的 PocketBase（`http://127.0.0.1:8090/`），没有后端时可使用本地基础模式。

编译 release 包并签名：把 `keystore.properties.example` 复制为 `keystore.properties`，填入你自己的签名信息，再运行 `./gradlew :app:assembleRelease`。自己签名的包不能覆盖安装官方 APK，需要先备份数据并卸载。

## 使用自己的服务器

后端是 [PocketBase](https://pocketbase.io/) 0.43，钩子和数据库迁移在 `server/pocketbase/`。

1. 按 [部署文档](docs/deployment.md) 搭建服务，并换成你自己的域名。
2. 把 `core/data/build.gradle.kts` 中 `release` 的 `BASE_URL` 和 `AI_BASE_URL` 改成你的地址。
3. 重新编译。

发布改版时，请使用你自己的服务器、包名和隐私政策，不要连接官方服务器。

## 文档

- [开发文档](docs/development.md)：模块结构、测试、设计决定
- [服务端部署](docs/deployment.md)
- [打包与上架](docs/android-studio-release.md)
- [账号接口](docs/api-contract.yaml)

## 参与

欢迎通过 [Issues](https://github.com/Leo0801-bit/yoyoreminder/issues) 反馈问题，或提交 Pull Request。反馈时请不要贴出密码、验证码或个人日程。

## 许可证

Copyright (C) 2026 Leo0801-bit

本程序是自由软件：你可以按照自由软件基金会发布的 GNU 通用公共许可证第 3 版的条款再发布和修改它。发布修改版时，必须以同样的许可证提供源代码。本程序不提供任何担保。全文见 [LICENSE](LICENSE)。
