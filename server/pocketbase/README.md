# PocketBase 服务器文件

账号后端（PocketBase 0.43）的钩子和迁移，说明见 `docs/decisions/ACCOUNT-decisions.md`。

完整部署流程（ECS/宝塔/Nginx、域名与 HTTPS、Android 发版上架）见 [`docs/deployment.md`](../../docs/deployment.md)。

部署：把 `pb_hooks/`、`pb_migrations/` 里的文件复制到 `pocketbase.exe` 旁的同名文件夹，然后重启 PocketBase（`pocketbase serve`）。迁移在启动时自动执行。

| 文件 | 作用 |
| --- | --- |
| `pb_hooks/otp_register.pb.js` | 新邮箱请求注册验证码时先自动创建用户（A-006）；验证码通过时一并设置密码（A-008） |
| `pb_hooks/ai_proxy.pb.js` | AI 代理：App 调 `/api/yoyo/ai/chat/completions`，服务器代它调 DeepSeek，Key 不出服务器。**要求已登录**（users 有效 token），并按 IP 限 40 次/小时、全站限每日 `AI_DAILY_TOKEN_BUDGET`（默认 50 万 token） |
| `pb_hooks/otp_dev_log.pb.js` | 仅开发用：环境变量 `PB_DEV_LOG_OTP=1` 时把验证码打印到控制台。正式环境不要部署 |
| `pb_migrations/1796359018_updated_users.js` | users 集合开启 OTP |
| `pb_migrations/1796372247_otp_rate_limits.js` | 打开限流，验证码接口按 IP 限次（A-007） |
| `pb_migrations/1798078403_password_rate_limit.js` | 密码登录按 IP 限次（A-009） |
| `pb_migrations/1798086000_enable_password_auth.js` | users 集合开启邮箱密码登录（A-008），没开时接口返回 403 |

## AI 代理需要的环境变量

`ai_proxy.pb.js` 从环境变量 `DEEPSEEK_API_KEY` 读取 Key。服务器上用一个只有 root 可读的文件保存：

```bash
# /opt/pocketbase/pocketbase.env   （chmod 600）
DEEPSEEK_API_KEY=sk-xxxxxxxx
```

systemd unit 里加一行 `EnvironmentFile=-/opt/pocketbase/pocketbase.env`。

**不要**再把 Key 写进 `local.properties` 或任何会打进 APK 的地方：客户端没有 Key 也能用内置 AI，这正是代理的目的。

## 上线切换

备案下发、80/443 放行后，用 `switch-to-production.sh` 把服务切到 `serve api.yoyoreminder.cn`（自动申请 HTTPS 证书）。见 `pocketbase.service.production`。
