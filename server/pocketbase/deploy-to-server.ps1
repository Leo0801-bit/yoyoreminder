# 把 pb_hooks / pb_migrations 推送到阿里云 ECS 并重启 PocketBase
# 用法（在本文件所在目录）：
#   powershell -ExecutionPolicy Bypass -File .\deploy-to-server.ps1
#   powershell -ExecutionPolicy Bypass -File .\deploy-to-server.ps1 -Server root@1.2.3.4
# 会提示输入两次 root 密码（scp 一次、ssh 一次）。

param(
    [string]$Server = 'root@203.0.113.10',
    [string]$RemoteDir = '/opt/pocketbase'
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Push-Location $here

Write-Host "[1/4] 确认本地文件" -ForegroundColor Cyan
foreach ($p in 'pb_hooks\otp_register.pb.js', 'pb_migrations\1796359018_updated_users.js', 'pb_migrations\1796372247_otp_rate_limits.js', 'pb_migrations\1798078403_password_rate_limit.js', 'pb_migrations\1798086000_enable_password_auth.js') {
    if (-not (Test-Path $p)) { throw "缺少文件：$p" }
    Write-Host "  OK $p"
}

Write-Host "[2/4] 上传到 ${Server}:$RemoteDir" -ForegroundColor Cyan
scp -r pb_hooks pb_migrations "${Server}:$RemoteDir/"
if ($LASTEXITCODE -ne 0) { throw 'scp 失败，检查网络/密码/路径' }

Write-Host "[3/4] 清理开发钩子 + 重启服务" -ForegroundColor Cyan
$remote = "rm -f $RemoteDir/pb_hooks/otp_dev_log.pb.js" +
          " && systemctl restart pocketbase" +
          " && sleep 3" +
          " && echo '--- service ---' && systemctl is-active pocketbase" +
          " && echo '--- health ---' && curl -s http://127.0.0.1:8090/api/health && echo" +
          " && echo '--- files ---' && ls -l $RemoteDir/pb_hooks $RemoteDir/pb_migrations" +
          " && echo '--- log ---' && journalctl -u pocketbase -n 30 --no-pager"
ssh $Server $remote
if ($LASTEXITCODE -ne 0) { throw 'ssh 执行失败' }

Write-Host "[4/4] 端到端探测：请求一个验证码" -ForegroundColor Cyan
$probe = "curl -s -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:8090/api/collections/users/request-otp -H 'Content-Type: application/json' -d '{\`"email\`":\`"probe@yoyoreminder.cn\`"}'"
ssh $Server $probe
Write-Host ""
Write-Host "200 = 钩子与 OTP 都已生效（会真的发一封邮件）；400 = OTP 没开或钩子没生效。" -ForegroundColor Yellow

Pop-Location
