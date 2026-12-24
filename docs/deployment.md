# 悠悠提醒（Yoyo Reminder）部署流程

本文按视频《一个视频学会，一行代码不写，用 AI 实现，从前端网站到后台服务器全流程开发部署》和《宝塔面板部署动态网站流程.md》的通用顺序（服务器/宝塔 → 域名 → 数据库/后端 → 进程 → Nginx → HTTPS）改写，适配本仓库的实际情况。

## 先分清：这个项目部署的是什么

悠悠提醒是 **Android 客户端 + PocketBase 服务端**，不是“前端网站 + Node 服务 + MySQL”。

- **Android App 不上服务器**。用 Gradle 打包成 APK/AAB，再发布到应用商店或直接安装。
- **服务端用 PocketBase 0.43**。它只有一个可执行文件，数据库是 `pb_data/` 中的 SQLite，不需要安装 MySQL、MongoDB、Node.js 或 PHP。
- **宝塔只负责 Web 层**：文件上传、Nginx、SSL、防火墙。不要在宝塔里添加 Node 项目，也不要安装 phpMyAdmin。
- **后端只监听 `127.0.0.1:8090`**；公网只开 80/443，由 Nginx 终止 HTTPS 后转发 `/api`。
- App 的 release 包已经写死服务地址：
  - `https://api.yoyoreminder.cn/`（账号）
  - `https://api.yoyoreminder.cn/api/yoyo/ai`（内置 AI 代理）

视频步骤和本项目操作对应如下：

| 视频/宝塔流程 | 本项目对应做法 |
|---|---|
| 购买 ECS，安装宝塔，放行端口 | 相同；服务器上还需要的就是宝塔/Nginx 和运行 PocketBase 的环境 |
| 上传前端 HTML 到站点目录 | 不需要前端站点；只需要把 `privacy.html`、`terms.html` 放到站点根目录（或由 PocketBase 提供），并上传服务端文件 |
| 在宝塔创建 MySQL/MongoDB | **跳过**。PocketBase 使用内置 SQLite（`/opt/pocketbase/pb_data`） |
| 安装 Node 版本、添加 Node 项目 | **跳过**。用 systemd 运行 PocketBase，不要同时再用 PM2/宝塔 Node 项目启动它 |
| 上传后端代码并配置 `.env` | 上传 `pb_hooks/`、`pb_migrations/`、`pb_public/` 和 PocketBase 可执行文件，配置 `/opt/pocketbase/pocketbase.env` |
| 宝塔反向代理 `/api` 到 3000 | 反代 `/api` 到 `127.0.0.1:8090` |
| 域名 A 记录 + 宝塔域名管理 + SSL | 相同；注意域名是 `api.yoyoreminder.cn`，不是根域名 |
| 浏览器访问网站验收 | 改成下面第 6 节的接口/页面/验证码验收，再打 release 包上架 |

服务端有两种上线方式，**二选一，不要同时用**：

1. **宝塔 + Nginx 版（推荐，本文以此为主）**：Nginx 占用 80/443；PocketBase 只监听 `127.0.0.1:8090`。
2. **PocketBase 自己申请 HTTPS 版**：使用 `server/pocketbase/pocketbase.service.production` 和 `switch-to-production.sh`，PocketBase 直接占用 80/443。只有在服务器上没有 Nginx、且 80/443 空闲时才选这个。

## 0. 上线前准备

先在本地或云控制台确认：

- [ ] ECS 正在运行，记下公网 IP（部署脚本用 `-Server` 参数指定，以云控制台为准）。
- [ ] 域名 `yoyoreminder.cn` 已完成 ICP 备案；`api.yoyoreminder.cn` 的 A 记录指向 ECS 公网 IP（阿里云云解析 DNS → 添加记录 → 主机记录 `api`，类型 A，值填公网 IP）。
- [ ] App 备案、软件著作权、各应用商店开发者账号已准备好。
- [ ] 一个可用的发送邮箱和 SMTP 授权码。当前隐私政策写的是网易 163 邮箱，对应 `smtp.163.com`、465、TLS；如果换服务商，要同步修改隐私政策。
- [ ] DeepSeek API Key 只准备放在服务器上。
- [ ] 本地有 JDK 17、Android SDK（platform 35、build-tools 35.0.0），以及已有的 `keystore.properties` 和签名 `.jks` 文件；签名文件和密码要离线备份。

> **国内服务器注意**：域名没有 ICP 备案时，80/443 访问可能被云厂商拦截（常见页面就是 `Non-compliance ICP Filing`），Let's Encrypt 也可能签不下来。备案下发前只能做内部验证或使用开发包；release 包要等 HTTPS 生效后再发。

## 1. 安装宝塔、准备 Nginx

如果服务器还没有宝塔，按视频里的方式：阿里云控制台 → ECS → 实例 → 定时与自动化任务 → 安装/卸载扩展程序 → 宝塔面板一键安装，执行结果里获取完整的 `publicUrl`、用户名和密码。不要手猜 `IP:8888`，也不要去掉安全入口。

选择方案 A（宝塔 + Nginx）时，宝塔里只安装：

- Nginx
- 可选：宝塔的“文件”“终端”“SSL”“系统防火墙”功能

选择方案 B（PocketBase 自己申请 HTTPS）时，不安装 Nginx，让 PocketBase 直接监听 80/443；其余（域名、防火墙、备份）相同。

**不要**为了这个项目安装：

- Node.js 版本管理器（本项目没有 Node 服务）
- MySQL / MongoDB（PocketBase 用 SQLite）
- PHP / phpMyAdmin（不需要）

阿里云安全组和宝塔“安全 → 系统防火墙”都要放行：

| 端口 | 用途 |
|---|---|
| 80 | HTTP，以及申请/续期 HTTPS 证书 |
| 443 | HTTPS |
| 22 | SSH（建议只允许自己的 IP 来源） |
| 宝塔面板端口 | 以实际安装结果为准，建议设置安全入口并限制来源 IP |

不要放行 8090；不要选择“全部端口/1-65535”。

## 2. 服务器目录

登录服务器（`root@...`），准备目录：

```bash
mkdir -p /opt/pocketbase/{pb_data,pb_hooks,pb_migrations,pb_public}
```

最终目录结构：

```text
/opt/pocketbase/
├── pocketbase                 # 可执行文件，Linux 架构与 ECS 一致
├── pocketbase.env             # 密钥文件，chmod 600
├── pb_data/                   # SQLite 数据库、设置、备份，必须保留和备份
├── pb_hooks/
│   ├── otp_register.pb.js
│   └── ai_proxy.pb.js
├── pb_migrations/
│   ├── 1796359018_updated_users.js
│   └── 1796372247_otp_rate_limits.js
└── pb_public/
    ├── privacy.html
    └── terms.html
```

从 PocketBase 官方 Releases 下载与本项目一致的 **0.43.x** Linux 版本（先执行 `uname -m` 确认架构，x86_64 对应 amd64，aarch64 对应 arm64），上传为 `/opt/pocketbase/pocketbase` 并：

```bash
chmod +x /opt/pocketbase/pocketbase
```

把仓库 `server/pocketbase/pb_hooks/`、`pb_migrations/`、`pb_public/` 中的文件上传到服务器同名目录。首次部署可以：

- 用宝塔“文件”上传（注意保持文件夹层次，不要多套一层目录），或
- 手动用 `scp` 上传。

等第 3 节的 systemd 服务已经启动后，以后更新 hooks/migrations 可以直接在本地执行：

```powershell
cd server\pocketbase
powershell -ExecutionPolicy Bypass -File .\deploy-to-server.ps1 -Server root@你的服务器IP
```

脚本会：上传 hooks/migrations → 删除服务器上的开发钩子 `otp_dev_log.pb.js` → 重启服务 → 检查健康接口，并对 `probe@yoyoreminder.cn` 发一次真实验证码。脚本**不负责**上传 PocketBase 可执行文件、`pb_public`、环境变量文件和 systemd unit，这些要在本文对应步骤中完成；服务还没建好时运行它会因重启失败。服务器地址必须用 `-Server` 传入；远程目录默认是 `/opt/pocketbase`，可用 `-RemoteDir` 修改。

> 生产环境不要部署 `pb_hooks/otp_dev_log.pb.js`，也不要设置 `PB_DEV_LOG_OTP=1`；否则验证码会打印到服务日志。

## 3. 环境变量与 systemd

### 3.0 先确认服务器现状

如果之前已经手动启动或部署过 PocketBase，先不要重复启动，先检查：

```bash
systemctl status pocketbase --no-pager || true
systemctl cat pocketbase 2>/dev/null || true
ss -lntp | grep ':8090' || true
ps -ef | grep '[p]ocketbase' || true
test -f /opt/pocketbase/pocketbase.env && echo 'env存在' || echo 'env缺失'
```

- unit 已经存在：先备份 `/etc/systemd/system/pocketbase.service`，再决定是改还是覆盖。
- 8090 已有进程：先看命令行参数，确认是不是同一个 `/opt/pocketbase` 实例；不要同时跑两个 PocketBase。
- `pocketbase.env` 已存在：保留真实值，只补缺失项，不要用示例文件覆盖。
- 不要 `cat` / 截图环境变量文件的内容或管理后台密码。

### 3.1 环境变量

创建 `/opt/pocketbase/pocketbase.env`，只放服务器端需要的密钥：

```bash
DEEPSEEK_API_KEY=sk-xxxxxxxx
AI_DAILY_TOKEN_BUDGET=500000
```

权限：

```bash
chmod 600 /opt/pocketbase/pocketbase.env
```

`DEEPSEEK_API_KEY` 用于内置 AI 识别代理（`pb_hooks/ai_proxy.pb.js`），不会编进 APK。`AI_DAILY_TOKEN_BUDGET` 是全站每日 token 预算，按实际额度调整。SMTP 的账号、授权码和发件地址不写在这个文件里，而是在 PocketBase 管理后台的 Mail settings 中配置。

### 3.2 systemd unit（宝塔 + Nginx 方案）

仓库里已有一份可直接用的文件：`server/pocketbase/pocketbase.service.behind-nginx`。把它复制为 `/etc/systemd/system/pocketbase.service`，内容如下：

```ini
[Unit]
Description=YoYoReminder PocketBase Service
After=network.target

[Service]
Type=simple
User=root
Group=root
WorkingDirectory=/opt/pocketbase
EnvironmentFile=-/opt/pocketbase/pocketbase.env
ExecStart=/opt/pocketbase/pocketbase serve --http=127.0.0.1:8090 --dir=/opt/pocketbase/pb_data --migrationsDir=/opt/pocketbase/pb_migrations --hooksDir=/opt/pocketbase/pb_hooks --publicDir=/opt/pocketbase/pb_public
Restart=always
RestartSec=5
LimitNOFILE=65536

[Install]
WantedBy=multi-user.target
```

启动并设为开机自启：

```bash
systemctl daemon-reload
systemctl enable --now pocketbase
systemctl status pocketbase --no-pager
journalctl -u pocketbase -n 50 --no-pager
```

`pocketbase` 启动时会自动执行 `pb_migrations/` 中的迁移，不需要另跑数据库迁移命令。

**如果你选的是方案 B（PocketBase 自己申请 HTTPS）**：改用 `server/pocketbase/pocketbase.service.production`，由它监听域名并占用 80/443；此时不要安装/启用会占用 80/443 的 Nginx。方案 A 和方案 B 不要同时运行。

### 3.3 首次管理员账号

首次部署时，用 SSH 隧道访问管理后台（8090 不对公网开放；本机 8090 被开发环境占用时，映射到 18090 即可）：

```bash
ssh -L 18090:127.0.0.1:8090 root@你的服务器IP
```

然后在本机浏览器打开 `http://127.0.0.1:18090/_/`，按页面提示创建第一个管理员。

也可以在服务器上停止服务后使用命令行创建：

```bash
systemctl stop pocketbase
cd /opt/pocketbase
./pocketbase superuser upsert admin@example.com '一个强密码'
systemctl start pocketbase
```

管理后台账号的密码要单独保存；不要把后台公开到公网。

### 3.4 后台配置

在管理后台完成：

1. **Settings → Mail settings**：启用 SMTP，填写 `smtp.163.com`、465、TLS、邮箱账号、SMTP 授权码和发件地址；发件地址必须与 SMTP 登录账号一致。先发送测试邮件。
2. 确认 `users` 集合已开启 OTP（由迁移 `1796359018_updated_users.js` 开启），验证码长度为 8 位；并已开启 Password 登录、Identity 为 `email`（由迁移 `1798086000_enable_password_auth.js` 开启，没开时密码登录返回 403）。
3. 确认 Rate limiting 已开启，并且有 `users:requestOTP` / `users:authWithOTP`（由迁移 `1796372247_otp_rate_limits.js` 创建）和 `users:authWithPassword`（由迁移 `1798078403_password_rate_limit.js` 创建）三条规则。
4. 检查日志：迁移失败、hooks 语法错误、SMTP 连接失败都会在 `journalctl -u pocketbase` 里看到。

这样 App 的“注册（邮箱 → 验证码 → 设置密码）”和“登录（密码或验证码）”就由 PocketBase + hooks 完成；新邮箱请求注册验证码时会自动创建账号，验证码通过后设置密码、邮箱变为已验证。

> **升级顺序：先部署服务端，再发布新版 App。** 旧的 `otp_register.pb.js` 不认识 `newPassword`，会忽略密码并照常登录，用户以为设好了密码，下次却登录不了。旧版 App 可以继续使用新的服务端。

## 4. 宝塔站点与 Nginx 反向代理

宝塔 → 网站 → 添加站点：

- 域名：`api.yoyoreminder.cn`
- 根目录：例如 `/www/wwwroot/api.yoyoreminder.cn`
- PHP 版本：**纯静态**
- 不要在这里创建数据库

把 `privacy.html` 和 `terms.html` 上传到站点根目录。它们对外地址应为：

```text
https://api.yoyoreminder.cn/privacy.html
https://api.yoyoreminder.cn/terms.html
```

宝塔 + Nginx 方案下，公网访问的是**站点根目录**里的这两个文件；`/opt/pocketbase/pb_public/` 是传给 PocketBase `--publicDir` 的目录，当前方案只反代 `/api`，它不会被公网直接访问。更新隐私文本时两处要同步。仓库里的源文件是 `server/pocketbase/pb_public/privacy.html` 和 `terms.html`。

在站点设置 → 反向代理 → 添加反向代理：

- 名称：`api`
- 代理目录：`/api`
- 目标 URL：`http://127.0.0.1:8090`
- 缓存：关闭

目标 URL **不要加结尾斜杠**。检查生成的配置：

```nginx
location ^~ /api/ {
    proxy_pass http://127.0.0.1:8090;
    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_cache off;
}
```

如果出现了 `proxy_pass http://127.0.0.1:8090/;`（末尾有 `/`），`/api/health` 会被改写成 `/health`，PocketBase 会返回 JSON 格式的 404（`File not found`），要删掉末尾的 `/`。**注意：宝塔界面里的“目标 URL”可能显示为不带斜杠，但生成的反向代理配置文件仍可能自动带上 `/`；以生成文件为准。** 以后每次在界面里编辑并保存反向代理后，都要重新检查该文件。

宝塔的反向代理模板还常把 `proxy_set_header Host 127.0.0.1;` 固定下来，并把其他头放在 location 里。生产环境应改成 `proxy_set_header Host $host;`，补 `proxy_set_header X-Forwarded-Proto $scheme;`，并在 `/api` 的 location 内加上 `client_max_body_size 10m;`、`proxy_read_timeout 200s;`、`proxy_send_timeout 200s;`。AI 识别的大请求和 180 秒级的等待都依赖这些配置。

还需要在站点的 `server { ... }` 内（不要嵌套进其他 `location`）加上：

```nginx
client_max_body_size 10m;
proxy_read_timeout 200s;
proxy_send_timeout 200s;
```

原因：

- AI 请求体上限是 8 MiB，Nginx 默认的 1m 会返回 413。
- AI 代理向 DeepSeek 的超时是 180 秒，Nginx 默认的 60 秒会提前掐断。
- `X-Real-IP` / `X-Forwarded-For` 让 PocketBase 的按 IP 限流和 AI 按 IP 限次拿到真实客户端 IP；漏掉时所有用户可能被当成同一个 IP。

保存前先在宝塔里备份/查看“历史文件”。Nginx 报 `location directive is not allowed here` 多半是把 `location` 写到了另一个 `location` 里或 `server` 外，改坏时用历史文件恢复。

然后：

1. 在宝塔站点设置 → SSL → Let's Encrypt 申请并部署 `api.yoyoreminder.cn` 的证书（需 80 可访问、域名已备案并解析到本机）。
2. 开启 HTTPS，确认 `https://api.yoyoreminder.cn` 正常后再开启“强制 HTTPS”。
3. 如果管理后台需要通过公网访问，只能用 SSH 隧道，不要把 `/_/` 暴露出去。检查 `https://api.yoyoreminder.cn/_/` 应返回 404。

站点根目录只有隐私/条款两个静态页面，不要放 `server.js`、`.env`、`pb_data`、`pocketbase.env` 或任何源码；`/opt/pocketbase` 也不在 Nginx 的站点根目录下。

## 5. 上线验收

### 5.1 内部检查（服务器上）

```bash
pwd
ss -lntp | grep ':8090'
curl -i http://127.0.0.1:8090/api/health
```

应只看到 `127.0.0.1:8090` 在监听，接口返回 200 JSON。

### 5.2 公网检查

```bash
curl -i https://api.yoyoreminder.cn/api/health
curl -s -o /dev/null -w '%{http_code}\n' https://api.yoyoreminder.cn/privacy.html
curl -s -o /dev/null -w '%{http_code}\n' https://api.yoyoreminder.cn/terms.html
curl -s -o /dev/null -w '%{http_code}\n' https://api.yoyoreminder.cn/_/
```

期望：health 200；隐私政策/条款 200；管理后台路径 404。

外部再确认 8090 不能直连（应该超时/连接失败）：

```bash
curl -m 5 http://你的服务器公网IP:8090/api/health
```

如果这一步能返回 JSON，说明安全组或防火墙开放错了，需要关闭 8090。

### 5.3 业务验证

1. 用 App 新用户流程，在「注册」里向自己的邮箱请求验证码，确认邮件到达；设置密码完成注册，退出后分别用密码、验证码登录，再用「忘记密码？」改一次密码。
2. 连续请求验证码，确认 App 的 60 秒倒计时和服务器 429 都生效（不要用别人的邮箱测试）。
3. 登录后调用一次 AI 识别。未登录调用 `/api/yoyo/ai/chat/completions` 应返回 401；缺少 `DEEPSEEK_API_KEY` 时登录后调用应返回 503。
4. 查看 `journalctl -u pocketbase -n 100 --no-pager`，确认没有迁移/邮件/AI 错误。

## 6. 打 Android 发布包并上架

### 6.1 打包

`app/build.gradle.kts` 里当前版本是 `versionCode = 2`、`versionName = "0.2.0"`。每次发版先在 `app/build.gradle.kts` 中把 `versionCode` 加 1，并更新 `versionName`。

确认域名没有变化，或已经同步修改了 `core/data/build.gradle.kts` 的 release `BASE_URL` / `AI_BASE_URL`，然后：

```powershell
cd D:\yoyo-reminder-core\yoyo-reminder
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:bundleRelease
```

输出：

- 国内商店用 APK：`app/build/outputs/apk/release/app-release.apk`
- Google Play 用 AAB：`app/build/outputs/bundle/release/app-release.aab`
- 混淆还原文件：`app/build/outputs/mapping/release/mapping.txt`（按版本存档，线上崩溃栈要靠它）

签名配置来自仓库根目录的 `keystore.properties`，`.jks` 在项目外（当前为 `D:\yoyo-reminder-core\yoyo-release.jks`）。**不要把 keystore、密码或 `keystore.properties` 上传到服务器或提交进 Git。**

### 6.2 发布前在真机验证

1. 最好在另一台手机、另一套网络里安装 release 包测试（不要只测 `adb reverse` 的 debug 包）。
2. 如果手机上装过 debug 或 profile 包，release 包因签名不同不能直接覆盖，先卸载或换测试机。
3. 验证：首次隐私页 → 本地模式可用 → 登录 → 验证码 → 重启后仍登录 → 注销账号 → AI 导入一次。
4. 隐私政策页 `https://api.yoyoreminder.cn/privacy.html` 必须能公开访问，且与应用内展示内容一致。

更完整的本地打包、Baseline Profile、签名和崩溃还原说明见 [android-studio-release.md](android-studio-release.md)。

### 6.3 上架材料

- 应用备案（国内分发必须，通常通过云服务商/接入商办理）
- 软件著作权（部分商店类目要求）
- 各商店开发者账号
- 隐私政策网址：`https://api.yoyoreminder.cn/privacy.html`
- 应用图标、截图、简介
- 本版 `mapping.txt`

内置 AI 现在由服务端代理，DeepSeek Key 只在服务器的 `pocketbase.env` 中，不在 APK 里；打包前仍要确认没有把任何 Key 写进 `local.properties`、源码或资源文件。

## 7. 备份、更新与回滚

### 备份

- `pb_data/` 是账号数据库和 PocketBase 设置（包含 SMTP 等敏感配置），必须定期备份，并保存到服务器之外。
- 推荐在 PocketBase 管理后台的 Backups 中设置定时备份，或至少在上线后立即做一次备份并下载。
- 同时备份：`pocketbase.env`、systemd unit、Nginx 站点配置、SSL 证书/续期方式、签名 `.jks`、每版的 `mapping.txt`。
- `pb_data` 包含用户账号和密钥，不要放进 Web 根目录或公开仓库。

### 更新服务端

1. 先备份 `pb_data`。
2. 更新 `pb_hooks/` / `pb_migrations/` 文件；如果改了隐私政策或条款，同时更新 `/opt/pocketbase/pb_public/` 和宝塔站点根目录里的页面；确认没有把 `otp_dev_log.pb.js` 带上去。
3. 重启 PocketBase：`systemctl restart pocketbase`。
4. 检查 `systemctl status pocketbase`、`journalctl -u pocketbase -n 100 --no-pager`、`/api/health`。
5. 回归验证码登录和 AI 代理。

### 更新 App

每次发版都必须增加 `versionCode`；服务端域名不变时，服务端更新不需要重新发 App。服务端先兼容线上旧版本 App，再发新包。

### 回滚

- Nginx 配置改坏：用宝塔“历史文件”恢复，再重载/重启 Nginx。
- 服务端出新问题：换回上一版 hooks/migrations，必要时恢复 `pb_data` 备份，再重启服务。
- App 出问题：应用商店上传新版本修复，不要指望用户手动降级。

## 8. 安全红线

- 公网只开放 22/80/443 和面板端口；**8090 只监听 127.0.0.1**。
- 不要把 MySQL/Node 这套视频步骤机械照搬过来；本项目没有这些组件。
- 不要把 `.env` / `pocketbase.env` / keystore / SMTP 授权码 / DeepSeek Key 发到群、截图或代码库。
- 不要同时使用宝塔 Node 项目管理器和 systemd 启动 PocketBase；也不要同时让 Nginx 和 PocketBase 监听 80/443。
- 生产环境不要部署 `otp_dev_log.pb.js`。
- 管理后台不要公开到公网；通过 SSH 隧道访问。
- 阿里云安全组和宝塔防火墙两层都要设置，不要“全部端口放行”。
- 密码/授权码/API Key 一旦在聊天、截图或日志里暴露，立即轮换。

## 9. 一页验收清单

- [ ] 域名 A 记录指向 ECS，ICP 备案已通过
- [ ] 宝塔/系统防火墙和阿里云安全组均放行 80/443（以及面板/SSH），未开放 8090
- [ ] PocketBase 0.43.x 位于 `/opt/pocketbase`，`pb_hooks` / `pb_migrations` / `pb_public` 齐备
- [ ] `pb_hooks/otp_dev_log.pb.js` 不在生产目录
- [ ] `pocketbase.env` 权限 600，包含 `DEEPSEEK_API_KEY` 和预算
- [ ] systemd 服务运行中，只监听 `127.0.0.1:8090`
- [ ] 迁移已执行，管理后台已建管理员，SMTP 配置完成并通过测试
- [ ] Nginx `/api` 反代到 `http://127.0.0.1:8090`（无结尾斜杠），body/timeout/真实 IP 头已配置
- [ ] 隐私政策、条款页可通过 HTTPS 公开访问
- [ ] 公网 `/api/health` 200 JSON，`/_/` 不公开
- [ ] 自行测试邮箱验证码可收到、能登录、能注销，AI 识别可用
- [ ] release APK/AAB 已签名，release 包在非开发网络验证通过
- [ ] 版本号已递增，`mapping.txt` 已按版本归档
- [ ] `privacy.html` 与 App 内隐私说明一致
- [ ] `pb_data`、`pocketbase.env`、keystore 已做异地备份
- [ ] 安全组未开放 8090，未使用“全部端口”
- [ ] App 备案/软著/开发者账号已就绪（上架前）
