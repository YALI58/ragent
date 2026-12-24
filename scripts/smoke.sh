#!/bin/bash
# ragent 一键冒烟：登录 → 魔改B评测回归 → 魔改C三场景对比 → 双框架生成链冒烟
# 用法: bash scripts/smoke.sh [BASE_URL]
# 退出码 0 = 全部通过；非 0 = 任一环节失败（CI 可直接用）
set -u
BASE="${1:-http://127.0.0.1:9090/api/ragent}"
GOLDEN="$(cd "$(dirname "$0")/.." && pwd)/data/eval/golden-demo.jsonl"
PASS=0; FAIL=0

ok()   { echo "  [PASS] $1"; PASS=$((PASS+1)); }
bad()  { echo "  [FAIL] $1"; FAIL=$((FAIL+1)); }
check(){ if [ "$1" = "0" ]; then ok "$2"; else bad "$2"; fi; }

echo "== 1. 登录 =="
TOKEN=$(curl -s --max-time 10 -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' \
  | python3 -c "import sys,json;print(json.load(sys.stdin)['data']['token'])" 2>/dev/null)
check "$([ -n "$TOKEN" ] && echo 0 || echo 1)" "登录"

AUTH="Authorization: $TOKEN"

echo "== 2. 魔改B评测回归（/rag/eval/batch）=="
curl -s --max-time 300 -X POST "$BASE/rag/eval/batch" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"goldenSetPath\":\"$GOLDEN\",\"topK\":5}" > /tmp/smoke-eval.json
python3 - "$?" <<'EOF'
import json, sys
ok = False
try:
    d = json.load(open('/tmp/smoke-eval.json'))
    ok = bool(d.get('success')) and len(d['data']['scenarios']) == 2
except Exception:
    pass
sys.exit(0 if ok else 1)
EOF
check "$?" "评测双场景（vector_only / hybrid）"

echo "== 3. 魔改C三场景对比（/rag/lab/run）=="
curl -s --max-time 300 -X POST "$BASE/rag/lab/run" -H "$AUTH" -H 'Content-Type: application/json' \
  -d "{\"goldenSetPath\":\"$GOLDEN\",\"topK\":5,\"scenarios\":[\"native\",\"spring_ai\",\"langchain4j\"]}" > /tmp/smoke-lab.json
python3 - "$?" <<'EOF'
import json, sys
ok, names = False, []
try:
    d = json.load(open('/tmp/smoke-lab.json'))
    names = [s['scenario'] for s in d['data']['scenarios']]
    ok = bool(d.get('success')) and set(names) >= {'native', 'spring_ai', 'langchain4j'}
except Exception:
    pass
sys.exit(0 if ok else 1)
EOF
check "$?" "实验室三场景（native / spring_ai / langchain4j）"

echo "== 4. 双框架生成链冒烟（/rag/lab/smoke）=="
for SC in spring_ai langchain4j; do
  curl -s --max-time 120 -X POST "$BASE/rag/lab/smoke" -H "$AUTH" -H 'Content-Type: application/json' \
    -d "{\"scenario\":\"$SC\",\"question\":\"HashMap 什么时候会树化？\"}" > /tmp/smoke-$SC.json
  python3 - "$?" <<EOF
import json, sys
ok = False
try:
    d = json.load(open('/tmp/smoke-$SC.json'))
    ok = bool(d.get('success')) and len(d['data'] or '') > 10
except Exception:
    pass
sys.exit(0 if ok else 1)
EOF
  check "$?" "生成链冒烟（$SC）"
done

echo
echo "===== 冒烟汇总: $PASS passed, $FAIL failed ====="
exit $([ "$FAIL" = "0" ] && echo 0 || echo 1)
