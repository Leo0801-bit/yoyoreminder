# PocketBase 服务器文件

账号后端（PocketBase 0.43）的钩子和迁移，说明见 `docs/decisions/ACCOUNT-decisions.md`。

部署：把 `pb_hooks/`、`pb_migrations/` 里的文件复制到 `pocketbase.exe` 旁的同名文件夹，然后重启 PocketBase（`pocketbase serve`）。迁移在启动时自动执行。

| 文件 | 作用 |
| --- | --- |
| `pb_hooks/otp_register.pb.js` | 新邮箱请求注册验证码时先自动创建用户（A-006）；验证码通过时一并设置密码（A-008） |
| `pb_hooks/otp_dev_log.pb.js` | 仅开发用：环境变量 `PB_DEV_LOG_OTP=1` 时把验证码打印到控制台。正式环境不要部署 |
| `pb_migrations/1796359018_updated_users.js` | users 集合开启 OTP |
| `pb_migrations/1796372247_otp_rate_limits.js` | 打开限流，验证码接口按 IP 限次（A-007） |
| `pb_migrations/1798078403_password_rate_limit.js` | 密码登录按 IP 限次（A-009） |
