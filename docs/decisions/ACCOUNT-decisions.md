# 账号（PocketBase）决策记录

日期：2026-12-04
依据：产品负责人确认。PRD 不在仓库中，以本记录为准；与 PRD v2.3 冲突处以本记录为准。

## A-001 注销账号立即删除（取代 PRD R21 / R29.4 的七天冷静期）

- 设置 → 账号 → 「注销账号」：弹出二次确认框，确认后立即调用 `DELETE /api/collections/users/records/{userId}`，服务器上的账号永久删除，随后清除本机凭证并回到登录页。
- 不再有七天冷静期，也不能撤销。token 过期时先 `auth-refresh` 一次再重试删除（R29.3）；服务器返回 404（账号已不存在）视为删除成功。
- 本机已有的提醒、课表不受影响（见 A-005）。
- `core-domain` 中的 `DeletionRequest`（冷静期模型）保留但不再使用，等确认不需要后删除。

## A-002 账号后端：自建 PocketBase，直接调用 REST 接口

- 服务地址在 `core/data/build.gradle.kts` 的 `BuildConfig.BASE_URL`。Debug 默认 `http://127.0.0.1:8090/`（USB 连接的手机执行 `adb reverse tcp:8090 tcp:8090`），可在 `local.properties` 用 `pocketbase.baseUrl` 覆盖；release 上线前改为正式 https 域名。
- 只用 Retrofit + OkHttp + kotlinx.serialization，不引入第三方 PocketBase SDK。接口见 `docs/api-contract.yaml`。
- token 与当前用户经 Android Keystore 的 AES-GCM 加密后存入 DataStore（`yoyo_auth`），不进备份。

## A-003 启动与断网

- 本机有 token：直接进入首页，后台调用 `auth-refresh` 换新 token。
- 只有服务器明确拒绝（401 / 403 / 404）才清除凭证并回到登录页，并提示「登录已过期」；断网或服务器出错时保持登录，应用照常离线使用。

## A-004 本地基础模式不需要账号

- 隐私页选择「不同意，仅本地查看」进入本地基础模式，不联网、不要求登录（合规要求不得强制注册才能使用基本功能）。
- 同意隐私政策后，没有登录则进入登录页。本地模式下点设置页顶部的提示行即可同意隐私政策并去登录。

## A-005 本地数据暂不按账号隔离

- 目前提醒、课表等数据仍只保存在本机（`guest` 命名空间），与登录哪个账号无关；换账号登录看到的是同一份本地数据。
- 以后做多端云同步时，再按 userId 划分命名空间（PRD 29.5 的账号切换步骤）并接入 PocketBase 同步。
