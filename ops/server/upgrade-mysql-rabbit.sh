#!/usr/bin/env bash
# 지원이 끝난 MySQL 8.0, RabbitMQ 3.13 을 올린다. Server ops 의 upgrade-rabbitmq / upgrade-mysql 작업이 부른다.
#   rabbitmq : 3.13 -> 4.2 -> 4.4 (3.13 에서 4.3 이상으로 바로 못 간다). 단계마다 안정 기능 플래그를 모두 켠다.
#              올리기 전 데이터 폴더를 backups/rabbitmq-<시각>.tgz 로 남긴다.
#   mysql    : 8.0 -> 8.4 LTS. 올리기 전 ops/backup-mysql.sh(S3 업로드 확인)를 먼저 돌리고, 실패하면 멈춘다.
#              8.4 는 mysql_native_password 가 기본 꺼짐이라 그 방식 계정이 있으면 멈춘다.
# 올리는 동안 그 서비스가 1~3분 끊긴다(Spring·Socket 은 다시 붙는다). 사용자가 적은 시간에 돌린다.
# 되돌리기: README 대신 이 파일 끝 주석을 본다.
set -euo pipefail
cd "${ROOT:-/opt/babmuckdang}"
PART=${1:?rabbitmq 또는 mysql}
TS=$(date -u +%Y%m%dT%H%M%SZ)
RABBIT_STEPS="rabbitmq:4.2.9-alpine rabbitmq:4.4-alpine"
MYSQL_IMAGE="mysql:8.4"

wait_healthy() { # 서비스 이름, 최대 초
  local svc=$1 max=${2:-300} st=""
  for _ in $(seq 1 $((max / 5))); do
    st=$(docker inspect -f '{{.State.Health.Status}}' "$(docker compose ps -q "$svc")" 2>/dev/null || echo none)
    [ "$st" = healthy ] && { echo "$svc: healthy"; return 0; }
    sleep 5
  done
  echo "$svc: $st (기다리다 멈춤)"; docker compose logs --tail 40 "$svc"; return 1
}

set_image() { # 서비스 이름, 새 이미지. compose 파일의 그 서비스 image 줄만 바꾼다
  # 처음 바꾸기 전 것만 남긴다(rabbitmq 는 두 번 부르므로 덮어쓰면 3.x 원본이 사라진다)
  [ -e "docker-compose.yml.bak-$TS-$1" ] || cp -p docker-compose.yml "docker-compose.yml.bak-$TS-$1"
  python3 - "$1" "$2" <<'PY'
import re, sys
svc, img = sys.argv[1], sys.argv[2]
lines, sec, n = open("docker-compose.yml").read().split("\n"), None, 0
for i, l in enumerate(lines):
    m = re.match(r"^  ([A-Za-z0-9_-]+):\s*$", l)
    if m: sec = m.group(1)
    elif re.match(r"^\S", l): sec = None
    if sec == svc and re.match(r"^    image:\s*\S+", l):
        lines[i] = re.sub(r"(image:\s*)\S+", r"\g<1>" + img, l); n += 1
if n != 1: raise SystemExit("%s image 줄을 못 찾음" % svc)
open("docker-compose.yml", "w").write("\n".join(lines))
PY
  docker compose config -q
  echo "$1 image -> $2"
}

stop_clean() { # 서비스 이름, 기다릴 초. 정상 종료(코드 0)가 아니면 옛 이미지로 다시 켜고 멈춘다
  docker compose stop -t "$2" "$1"
  local ec; ec=$(docker inspect -f '{{.State.ExitCode}}' "$(docker compose ps -aq "$1")")
  [ "$ec" = 0 ] || { echo "$1 정상 종료 아님(exit $ec), 옛 이미지로 다시 켜고 멈춤"; docker compose start "$1"; exit 1; }
}

rq() { docker compose exec -T rabbitmq "$@" </dev/null; }
my() { docker compose exec -T mysql sh -c "MYSQL_PWD=\"\$MYSQL_ROOT_PASSWORD\" mysql -uroot -N -e \"$1\"" </dev/null; }

case "$PART" in
rabbitmq)
  v=$(rq rabbitmqctl -q version | tr -d '\r')
  echo "rabbitmq 지금: $v"
  case "$v" in 4.4.*) echo "이미 4.4"; exit 0;; esac
  rq rabbitmq-diagnostics -q check_local_alarms
  echo "큐(이름 메시지수):"; rq rabbitmqctl -q list_queues name messages | sed 's/^/  /'
  rq rabbitmqctl -q enable_feature_flag all
  vol=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/var/lib/rabbitmq"}}{{.Name}}{{end}}{{end}}' "$(docker compose ps -q rabbitmq)")
  [ -n "$vol" ] || { echo "rabbitmq 데이터 볼륨을 못 찾음"; exit 1; }
  img=$(docker inspect -f '{{.Config.Image}}' "$(docker compose ps -q rabbitmq)")
  # 새 이미지를 먼저 받는다. 끈 뒤에 받기가 실패하면 서비스가 꺼진 채로 남는다
  for t in $RABBIT_STEPS; do docker pull -q "$t"; done
  stop_clean rabbitmq 60
  mkdir -p backups
  docker run --rm -v "$vol":/v:ro -v "$PWD/backups":/b --entrypoint tar "$img" czf "/b/rabbitmq-$TS.tgz" -C /v . \
    || { echo "백업 실패, 옛 이미지로 다시 켜고 멈춤"; docker compose start rabbitmq; exit 1; }
  echo "데이터 백업: backups/rabbitmq-$TS.tgz ($(du -h "backups/rabbitmq-$TS.tgz" | cut -f1)), 볼륨 $vol, 옛 이미지 $img"
  for target in $RABBIT_STEPS; do
    cur=$(docker inspect -f '{{.Config.Image}}' "$(docker compose ps -aq rabbitmq)")
    case "$cur:$target" in *4.4*:rabbitmq:4.2*) continue;; esac
    set_image rabbitmq "$target"
    docker compose up -d --no-deps rabbitmq
    wait_healthy rabbitmq 400
    rq rabbitmqctl -q enable_feature_flag all
    echo "rabbitmq: $(rq rabbitmqctl -q version | tr -d '\r')"
  done
  echo "큐(이름 메시지수):"; rq rabbitmqctl -q list_queues name messages | sed 's/^/  /'
  rq rabbitmq-diagnostics -q check_local_alarms
  ;;
mysql)
  v=$(my "select version()" | tr -d '\r')
  echo "mysql 지금: $v"
  case "$v" in 8.4.*) echo "이미 8.4"; exit 0;; 8.0.*) ;; *) echo "8.0 이 아니라 멈춤"; exit 1;; esac
  if grep -nE "default[-_]authentication[-_]plugin|expire[-_]logs[-_]days|mysql[-_]native[-_]password" docker-compose.yml; then
    echo "8.4 에서 없어진 설정이 compose 에 있어 멈춤"; exit 1; fi
  native=$(my "select concat(user,'@',host) from mysql.user where plugin='mysql_native_password'")
  if [ -n "$native" ]; then echo "mysql_native_password 계정이 있어 멈춤(먼저 caching_sha2_password 로 바꿔야 함):"; echo "$native"; exit 1; fi
  docker pull -q "$MYSQL_IMAGE"   # 끈 뒤에 받기가 실패하면 DB 가 꺼진 채로 남는다
  bash ops/backup-mysql.sh | tee "/tmp/upgrade-mysql-$TS.log"
  grep -q "^uploaded s3://" "/tmp/upgrade-mysql-$TS.log" || { echo "S3 백업 확인 안 됨, 멈춤"; exit 1; }
  my "SET GLOBAL innodb_fast_shutdown=0"   # 큰 버전 올리기 전 권장: 깨끗하게 내린다
  stop_clean mysql 120   # 느린 종료가 시간 안에 안 끝나 강제로 꺼졌으면 8.4 로 올리지 않는다
  set_image mysql "$MYSQL_IMAGE"
  docker compose up -d --no-deps mysql
  wait_healthy mysql 900
  echo "mysql: $(my "select version()" | tr -d '\r')"
  echo "binlog: $(my "select @@log_bin, @@binlog_expire_logs_seconds" | tr '\t' ' ')"
  echo "표 개수: $(docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "select count(*) from information_schema.tables where table_schema=\"$MYSQL_DATABASE\""' </dev/null)"
  ;;
*) echo "rabbitmq 또는 mysql"; exit 1;;
esac

[ "${SKIP_API:-0}" = 1 ] && { echo "SKIP_API: 로컬 시험"; exit 0; }
API_HOST=$(grep -E '^API_HOST=' .env | head -n1 | cut -d= -f2- | tr -d '"')
for _ in $(seq 1 30); do
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "https://$API_HOST/api/v1/members/me/profile" || true)
  [ "$code" = 401 ] && break; sleep 5
done
echo "api 확인 $code (401 이면 정상)"
docker compose ps --format '{{.Service}} {{.Status}}'
echo "backup suffix: $TS"
[ "$code" = 401 ]

# 되돌리기
# - rabbitmq: compose image 를 rabbitmq:3-alpine 으로 돌리고(docker-compose.yml.bak-<시각>-rabbitmq), docker compose stop rabbitmq,
#   볼륨을 비운 뒤 backups/rabbitmq-<시각>.tgz 를 풀고 docker compose up -d rabbitmq. 4.x 에서 켠 기능 플래그는 3.13 이 못 읽으므로 꼭 백업으로 되돌린다.
# - mysql: 8.4 데이터는 8.0 으로 그 자리에서 못 내린다. image 를 mysql:8.0 으로 돌리고 새 볼륨에 S3 백업(이 작업이 올린 것)을
#   RUNBOOK 8절 복구 절차대로 넣는다. binlog 로 그 뒤 변경도 채운다.
