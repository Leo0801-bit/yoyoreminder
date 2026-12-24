#!/usr/bin/env bash
# 备案下发后，把 PocketBase 从「本机 8090（仅 SSH 隧道可达）」切到「api.yoyoreminder.cn 的 443（自动 HTTPS）」。
# 用法：在服务器上执行 bash switch-to-production.sh <服务器公网IP>
# 可回滚：脚本会把旧 unit 备份成 pocketbase.service.bak-<时间戳>
set -euo pipefail

DOMAIN="api.yoyoreminder.cn"
EXPECTED_IP="${1:?用法：bash switch-to-production.sh <服务器公网IP>}"
UNIT="/etc/systemd/system/pocketbase.service"
PROD="$(dirname "$0")/pocketbase.service.production"

echo "== 1/5 预检 =="
resolved="$(getent hosts "$DOMAIN" | awk '{print $1}' | head -n1 || true)"
if [ "$resolved" != "$EXPECTED_IP" ]; then
  echo "!! $DOMAIN 解析到 '${resolved:-空}'，应为 ${EXPECTED_IP}。先去云解析加 A 记录，等生效再跑。"
  exit 1
fi
echo "   DNS ok: $DOMAIN -> $resolved"

if ! ss -lntp 2>/dev/null | grep -qE ':(80|443)\b'; then
  echo "   80/443 当前没有监听（正常，这一步之后才会有）"
fi
if [ ! -f "$PROD" ]; then
  echo "!! 找不到 $PROD"
  exit 1
fi

echo "== 2/5 备份并安装生产 unit =="
cp "$UNIT" "$UNIT.bak-$(date +%Y%m%d%H%M%S)"
cp "$PROD" "$UNIT"
systemctl daemon-reload

echo "== 3/5 重启 =="
systemctl restart pocketbase
sleep 6

echo "== 4/5 状态 =="
systemctl is-active pocketbase
journalctl -u pocketbase -n 25 --no-pager | tail -25

echo "== 5/5 自检 =="
curl -s -o /dev/null -w "https://%{url_effective} -> %{http_code}\n" "https://$DOMAIN/api/health" || true
curl -s -o /dev/null -w "privacy.html -> %{http_code}\n" "https://$DOMAIN/privacy.html" || true

echo
echo "全部正常后："
echo "  1. 安全组只留 22/80/443（22 建议收窄到自己的 IP）"
echo "  2. 客户端 core/data/build.gradle.kts 里 release 的 BASE_URL 改成 https://$DOMAIN/"
echo "  3. 重新打 release 包"
