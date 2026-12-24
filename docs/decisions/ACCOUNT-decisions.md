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
- 注册与登录方式见 A-008（邮箱 + 密码，验证码用于注册、备用登录和重设密码）。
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

## A-006 邮箱验证码登录（注册与登录合一）

> 2026-12-24：注册与登录已分开，见 A-008。验证码的发送、有效期、邮箱规范化等规则仍然有效。

- 登录页：输入邮箱 → 「发送验证码」（成功后 60 秒倒计时，期间不能再发）→ 输入邮件里的 8 位数字验证码 → 「登录」（输满 8 位自动提交）。没有单独的注册页和密码。
- 接口：`POST /api/collections/users/request-otp {"email"}` 返回 `otpId`；`POST /api/collections/users/auth-with-otp {"otpId", "password": 验证码}` 返回 token 与用户，之后与原来一样保存凭证、启动时 `auth-refresh`、退出、注销。
- 新邮箱：PocketBase 原生 request-otp 只给已存在的用户发码（不存在时返回假的 otpId，防止枚举邮箱）。服务器钩子 `pb_hooks/otp_register.pb.js`（仓库副本在 `server/pocketbase/pb_hooks/`，部署时复制到 PocketBase 可执行文件旁的 `pb_hooks/`，改动后需重启 PocketBase）（`onRecordRequestOTPRequest`）在邮箱不存在时先用随机强密码静默创建用户（昵称取邮箱 @ 前部分），再交回原生流程生成验证码、发邮件并返回真实 otpId。用户第一次验证码登录成功后邮箱标记为已验证。
- 客户端把邮箱去首尾空格并转小写后发送，同一地址始终对应同一账号。换了邮箱需要重新获取验证码。
- 错误提示：验证码错误、过期或已用过 →「验证码错误或已过期，请重新获取」；邮箱被服务器拒绝、429 频繁请求、断网等各有中文提示。
- 服务器要求：users 集合开启 OTP（默认 8 位、有效期 180 秒）；SMTP 可用（发件地址须是 SMTP 登录的那个邮箱，465 端口开 TLS）；开启接口限流。
- 开发辅助：`pb_hooks/otp_dev_log.pb.js` 在环境变量 `PB_DEV_LOG_OTP=1` 时把验证码打印到 PocketBase 控制台，便于邮件没配好时测试。生产环境不要设这个变量，部署前删除该文件。

## A-007 验证码接口限流

- 任何人都可以为任意邮箱请求验证码并因此创建账号，所以服务器按 IP 限流（迁移 `pb_migrations/1796372247_otp_rate_limits.js`，同时打开 PocketBase 的限流开关，保留默认规则）：
  - `users:requestOTP`：每个 IP 每 60 秒最多 5 次（学校、移动网络多人共用一个 IP 时也够用）；
  - `users:authWithOTP`：每个 IP 每 60 秒最多 10 次（8 位验证码 180 秒内有效，猜不中）。
- 超出返回 429，App 提示「操作太频繁，请稍后再试」。App 端另有 60 秒重发倒计时。
- 要调整数值：在 PocketBase 后台 Settings → Rate limiting 修改，或改迁移后在新环境部署。

## A-008 登录与注册分开，注册时设置密码（2026-12-24，修改 A-006）

- 登录页分「登录」「注册」两个选项，默认「登录」。
  - 注册：邮箱 → 发送验证码 → 8 位验证码 → 密码、再次输入密码 → 「注册并登录」。
  - 登录：邮箱 + 密码。下方可切换「用验证码登录」，或点「忘记密码？」用验证码重设密码。以前只用验证码、没设过密码的账号也用「忘记密码？」设置。
- 密码：至少 8 个字符，UTF-8 不超过 71 字节（bcrypt 上限）；App 与钩子各检查一次。App 不保存密码，本机只存加密后的 token。
- 请求验证码时带 `purpose`：`register` 才会为新邮箱创建账号；`login`（验证码登录、重设密码）不创建，未注册的邮箱收不到邮件，接口仍返回假的 otpId（防枚举），所以 App 只提示「如果已注册，验证码会发到这个邮箱」。不带 `purpose` 的旧版 App 按 `register` 处理。
- 设置密码不另开接口：`auth-with-otp` 多带一个 `newPassword`，由 `otp_register.pb.js` 在验证码通过后保存。密码不合要求返回 400（`data.newPassword`），验证码不作废。
- 用已注册的邮箱再次注册，等同于重设密码：能收到验证码就证明是邮箱主人。
- 修改密码会使其他设备上的登录失效（PocketBase 的行为）。

## A-009 密码登录限流

- `users:authWithPassword`：每个 IP 每 60 秒最多 10 次（迁移 `pb_migrations/1798078403_password_rate_limit.js`），防止猜密码。超出返回 429，App 提示同 A-007。
