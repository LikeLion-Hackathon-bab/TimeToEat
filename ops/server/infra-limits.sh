#!/usr/bin/env bash
# 운영 서버(/opt/babmuckdang)의 한도·차단 설정을 맞춘다. Server ops 의 infra-limits 작업이 부른다.
# 여러 번 돌려도 같은 결과가 나온다. 파일은 바꾸기 전에 .bak-<시각> 을 남기고, 검사에 실패하면 되돌린다.
#  1. Caddy: 바깥에서 결과 저장 경로를 막는 정규식에 그룹 초대(invitation-groups)를 더하고 reload
#  2. Redis: maxmemory 128mb, noeviction (방 상태 저장소라 지우면 안 됨, 차면 쓰기 오류로 드러남)
#  3. RabbitMQ: 메모리 경고선 384MiB, 디스크 하한 1GB (conf.d 파일 + 지금 실행 중인 값)
#  4. 컨테이너 메모리 한도: application 1100m, socket 512m, food-ai 1g (없을 때만)
#  5. MySQL 느린 쿼리 기록 0.5초, 50MB 넘으면 log-retention 이 비움
# 컨테이너는 다시 만들지 않는다. 지금 실행 중인 것은 명령으로 바로 바꾸고, compose 파일은 다음에 다시 만들 때 쓰인다.
set -euo pipefail
cd "${ROOT:-/opt/babmuckdang}"
TS=$(date -u +%Y%m%dT%H%M%SZ)
DRY=${DRY:-0}   # DRY=1 이면 파일만 고치고 검사한다(컨테이너 명령 없음). 로컬 시험용

cp -p docker-compose.yml "docker-compose.yml.bak-$TS"
cp -p Caddyfile "Caddyfile.bak-$TS"
mkdir -p rabbitmq
restore() { echo "실패, 파일 되돌림"; cp -p "docker-compose.yml.bak-$TS" docker-compose.yml; cp -p "Caddyfile.bak-$TS" Caddyfile; }
trap restore ERR

# --- 파일 고치기 ---
cat > rabbitmq/20-limits.conf <<'EOF'
# server-ops infra-limits. 측정 최대 약 178MiB
vm_memory_high_watermark.absolute = 384MiB
disk_free_limit.absolute = 1GB
EOF
chmod 0644 rabbitmq/20-limits.conf

python3 - <<'PY'
import re
# Caddyfile: 파일을 그 자리에서 다시 쓴다(bind mount 가 같은 inode 를 보게)
old = "^/api/v1/meetings/(invitations/)?[^/]+/result/?$"
new = "^/api/v1/meetings/((invitations|invitation-groups)/)?[^/]+/result/?$"
c = open("Caddyfile").read()
if new in c:
    print("Caddyfile: 이미 그룹 초대 포함")
elif old in c:
    open("Caddyfile", "w").write(c.replace(old, new)); print("Caddyfile: 그룹 초대 경로 더함")
else:
    raise SystemExit("Caddyfile 에서 결과 저장 정규식을 못 찾음")

lines = open("docker-compose.yml").read().split("\n")
out, sec, done = [], None, set()
limits = {"application": "1100m", "socket": "512m", "food-ai": "1g"}
has_limit = set()
cur = None
for l in lines:
    m = re.match(r"^  ([A-Za-z0-9_-]+):\s*$", l)
    if m: cur = m.group(1)
    elif re.match(r"^\S", l): cur = None
    if cur and l.strip().startswith("mem_limit:"): has_limit.add(cur)

def flags(line, add):
    # command: ["a", "b"] 한 줄 목록에 없는 항목만 더한다
    m = re.match(r'^(\s*command:\s*\[)(.*)(\]\s*(#.*)?)$', line)
    if not m: raise SystemExit("command 한 줄 목록 형식이 아님: " + line)
    items = m.group(2)
    extra = [a for a in add if a.split("=")[0] not in items and a not in items]
    if not extra: return line, False
    return m.group(1) + items + "".join(', "%s"' % a for a in extra) + m.group(3), True

for l in lines:
    m = re.match(r"^  ([A-Za-z0-9_-]+):\s*$", l)
    if m: sec = m.group(1)
    elif re.match(r"^\S", l): sec = None
    s = l.strip()
    if sec == "redis" and s.startswith("command:"):
        l, ch = flags(l, ["--maxmemory", "128mb", "--maxmemory-policy", "noeviction"]) if "--maxmemory" not in l else (l, False)
        done.add("redis")
    if sec == "mysql" and s.startswith("command:"):
        l, ch = flags(l, ["--slow-query-log=ON", "--long-query-time=0.5", "--slow-query-log-file=/var/lib/mysql/slow.log"])
        done.add("mysql")
    if sec == "rabbitmq" and s.startswith("volumes:") and "20-limits.conf" not in l:
        m2 = re.match(r"^(\s*volumes:\s*\[)(.*)\]\s*$", l)
        if not m2: raise SystemExit("rabbitmq volumes 한 줄 목록 형식이 아님")
        l = m2.group(1) + m2.group(2) + ", ./rabbitmq/20-limits.conf:/etc/rabbitmq/conf.d/20-limits.conf:ro]"
    if sec == "rabbitmq" and s.startswith("volumes:"): done.add("rabbitmq")
    out.append(l)
    if sec in limits and sec not in has_limit and s.startswith("restart:"):
        out.append("    mem_limit: %s   # server-ops infra-limits" % limits[sec]); done.add("limit-" + sec)
if "redis" not in done:
    raise SystemExit("redis command 줄이 없음")
for k in ("mysql", "rabbitmq"):
    if k not in done: raise SystemExit(k + " 설정 줄을 못 찾음")
open("docker-compose.yml", "w").write("\n".join(out))
PY

docker compose config -q
docker compose config --format json | python3 -c '
import json, sys
s = json.load(sys.stdin)["services"]
print("mem_limit", {k: s[k].get("mem_limit") for k in ("application", "socket", "food-ai") if k in s})
print("redis", " ".join(s["redis"]["command"]))
print("mysql", " ".join(s["mysql"]["command"]))
print("rabbitmq volumes", [v["target"] for v in s["rabbitmq"]["volumes"]])
'

# log-retention 에 느린 쿼리 기록 정리 한 줄
LR=ops/log-retention.sh
if [ -f "$LR" ] && ! grep -q "slow.log" "$LR"; then
  cp -p "$LR" "$LR.bak-$TS"
  cat >> "$LR" <<'EOF'
# mysql 느린 쿼리 기록이 50MB 를 넘으면 비운다(server-ops infra-limits)
( cd /opt/babmuckdang && docker compose exec -T mysql sh -c 'f=/var/lib/mysql/slow.log; [ -f "$f" ] && [ "$(stat -c%s "$f")" -gt 52428800 ] && : > "$f"; true' </dev/null ) || true
EOF
  bash -n "$LR"; echo "log-retention: 느린 쿼리 정리 더함"
elif [ -f "$LR" ]; then echo "log-retention: 이미 있음"; else echo "참고: $LR 없음, 느린 쿼리 정리는 넣지 않음"; fi

if [ "$DRY" = 1 ]; then trap - ERR; echo "DRY: 파일만 고침, backup suffix $TS"; exit 0; fi

# --- 지금 실행 중인 것에 반영 ---
docker compose exec -T caddy caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile >/dev/null
docker compose exec -T caddy caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile
trap - ERR   # 이 뒤 실패는 파일을 되돌리지 않는다(파일은 이미 검사를 통과함)

API_HOST=$(grep -E '^API_HOST=' .env | head -n1 | cut -d= -f2- | tr -d '"')
for p in meetings/1/result meetings/invitations/1/result meetings/invitation-groups/1/result; do
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 -X POST "https://$API_HOST/api/v1/$p" || true)
  echo "바깥 POST /api/v1/$p -> $code (404 이면 정상)"
  [ "$code" = 404 ]
done

r() { docker compose exec -T redis redis-cli "$@" </dev/null; }
used=$(r info memory | tr -d '\r' | awk -F: '/^used_memory:/{print $2}')
if [ "${used:-0}" -lt 67108864 ]; then
  r config set maxmemory 128mb >/dev/null; r config set maxmemory-policy noeviction >/dev/null
  echo "redis: used $((used / 1048576))MiB, $(r config get maxmemory | tail -n1) $(r config get maxmemory-policy | tail -n1)"
else
  echo "redis: 지금 사용량 $((used / 1048576))MiB 가 64MiB 를 넘어 실행 값은 안 바꿈(파일만)"
fi

docker compose exec -T rabbitmq rabbitmqctl -q set_vm_memory_high_watermark absolute 384MiB </dev/null
docker compose exec -T rabbitmq rabbitmqctl -q set_disk_free_limit 1GB </dev/null
echo "rabbitmq: 메모리 경고선 384MiB, 디스크 하한 1GB"

docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "
  SET GLOBAL slow_query_log_file=\"/var/lib/mysql/slow.log\"; SET GLOBAL long_query_time=0.5; SET GLOBAL slow_query_log=ON;
  SELECT @@slow_query_log, @@long_query_time, @@slow_query_log_file"' </dev/null | tr '\t' ' ' | sed 's/^/mysql slow log: /'

# 컨테이너 메모리 한도: 지금 사용량이 한도의 80% 아래일 때만 바로 건다(넘으면 다음 배포·재생성 때)
for svc in application socket food-ai; do
  case $svc in application) lim=1100;; socket) lim=512;; food-ai) lim=1024;; esac
  for id in $(docker compose ps -q "$svc"); do
    cur=$(docker inspect -f '{{.HostConfig.Memory}}' "$id")
    usage=$(docker stats --no-stream --format '{{.MemUsage}}' "$id" | awk '{print $1}')
    mib=$(python3 -c 'import re,sys; v=sys.argv[1]; n=float(re.match(r"[\d.]+",v).group()); u=v[len(re.match(r"[\d.]+",v).group()):]; print(int(n*{"B":1/1048576,"KiB":1/1024,"MiB":1,"GiB":1024}.get(u,1)))' "$usage")
    if [ "$cur" != 0 ]; then echo "$svc $id: 이미 한도 $((cur / 1048576))MiB, 사용 ${mib}MiB"; continue; fi
    if [ "$mib" -lt $((lim * 8 / 10)) ]; then
      docker update --memory "${lim}m" --memory-swap "${lim}m" "$id" >/dev/null; echo "$svc $id: 한도 ${lim}MiB 걸음, 사용 ${mib}MiB"
    else echo "$svc $id: 사용 ${mib}MiB 가 많아 지금은 안 걸음(다음 재생성 때 compose 값)"; fi
  done
done
echo "backup suffix: $TS"
