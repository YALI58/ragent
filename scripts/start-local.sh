#!/bin/bash
# 本机一键启动：带开发环境凭证启动 bootstrap（+ 可选 mcp-server）
# 用法: bash scripts/start-local.sh [boot|both]
# 凭证来源 ~/.github-token 之外的 ~/.local-creds（600，不入库），格式见文内默认值
set -euo pipefail
cd "$(dirname "$0")/.."
MODE="${1:-both}"

# —— 开发凭证：读 ~/.local-creds（KEY=VALUE，600，不入库）；仓库默认值仅是示例 ——
# 本机初始化: printf 'PG_USER=aiuser\nPG_PASSWORD=你的本机密码\n' > ~/.local-creds && chmod 600 ~/.local-creds
CREDS_FILE="$HOME/.local-creds"
[ -f "$CREDS_FILE" ] && set -a && . "$CREDS_FILE" && set +a

export PG_USER="${PG_USER:-postgres}"
export PG_PASSWORD="${PG_PASSWORD:-postgres}"
export PG_URL="${PG_URL:-jdbc:postgresql://127.0.0.1:5432/ragent?client_encoding=UTF8}"

# ai-redis 的 requirepass 是运行时 config set 的，容器重启即丢——启动前补齐（见 docs/ops-notes.md #4）
REDIS_PASSWORD="${REDIS_PASSWORD:-123456}"
docker exec ai-redis redis-cli config set requirepass "$REDIS_PASSWORD" > /dev/null 2>&1 \
  || echo "提示: ai-redis 容器不可达，Redis 相关功能将不可用"
: "${NVIDIA_API_KEY:=$(grep -oP 'NVIDIA_API_KEY=\K\S+' ~/.bashrc 2>/dev/null | head -1 | tr -d '"')}"
export NVIDIA_API_KEY="${NVIDIA_API_KEY:-}"

mkdir -p logs
JAR=bootstrap/target/bootstrap-0.0.1-SNAPSHOT.jar
[ -f "$JAR" ] || { echo "先 mvn -DskipTests package"; exit 1; }

NVIDIA_API_KEY="$NVIDIA_API_KEY" setsid nohup java -Xmx2g -jar "$JAR" > logs/bootstrap.log 2>&1 < /dev/null &
disown
echo "bootstrap 启动中 → logs/bootstrap.log（约 30s）"

if [ "$MODE" = "both" ]; then
  MJar=mcp-server/target/mcp-server-0.0.1-SNAPSHOT.jar
  [ -f "$MJar" ] && setsid nohup java -Xmx1g -jar "$MJar" > logs/mcp.log 2>&1 < /dev/null & disown
  echo "mcp-server 启动中 → logs/mcp.log"
fi

sleep 3
echo "就绪检查: curl -s http://127.0.0.1:9090/api/ragent/rag/lab/console -o /dev/null -w '%{http_code}'"
