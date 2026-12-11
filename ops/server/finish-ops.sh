#!/usr/bin/env bash
# 운영 서버의 남은 설정 세 가지를 맞춘다. Server ops 의 jvm-oom / split-keys / restore-image 작업이 부른다.
# 여러 번 돌려도 같은 결과가 나온다. 이미 맞으면 아무것도 다시 띄우지 않는다.
#   jvm-oom       : application 의 JAVA_TOOL_OPTIONS 에 -XX:+ExitOnOutOfMemoryError 를 더한다.
#                   메모리가 모자라 반쯤 죽은 채로 남지 않고 끝나서 restart: unless-stopped 로 다시 뜬다.
#                   compose 파일을 고친 뒤 application 을 deploy.sh 처럼 겹쳐 띄워 바꾼다(끊김 없음).
#   split-keys    : 서버 간 키를 방향별로 나눈다(2026-12-11 운영 반영 끝, 새 서버는 처음부터 두 키를 넣는다). 새 키는 서버에서 만들고 출력하지 않는다.
#                   받는 쪽을 먼저 다시 띄운다. SPRING_TO_SOCKET_KEY -> socket, application 순서
#                   SOCKET_TO_SPRING_KEY -> application, socket 순서, 마지막에 ROOM_RESULT_KEY 를 지운다.
#                   socket 은 그 자리에서 다시 만든다(몇 초 끊기고 브라우저가 다시 붙는다).
#   restore-image : ops/restore-mysql.sh 의 mysqlbinlog 이미지를 8.4 로 바꾼다(공식 mysql:8.4 이미지에는 mysqlbinlog 가 없다).
# 배포 잠금은 Server ops 가 이미 잡고 부른다. 여기서는 다시 잡지 않는다.
set -euo pipefail
cd "${ROOT:-/opt/babmuckdang}"
PART=${1:?jvm-oom, split-keys, restore-image 중 하나}
TS=$(date -u +%Y%m%dT%H%M%SZ)
DRY=${DRY:-0}   # DRY=1 이면 파일만 고치고 컨테이너는 건드리지 않는다. 로컬 시험용

ip_of() { docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$1" 2>/dev/null || true; }
answers() { # 컨테이너, 포트, 경로. 5초마다 최대 5분
  local i ip code
  for i in $(seq 1 60); do
    ip=$(ip_of "$1")
    code=$(curl -s -o /dev/null -m 5 -w '%{http_code}' "http://$ip:$2$3" || true)
    if [ -n "$ip" ] && [ "$code" -ge 200 ] 2>/dev/null && [ "$code" -lt 500 ]; then echo "  응답 $code, $((i * 5))초"; return 0; fi
    [ "$(docker inspect -f '{{.State.Running}}' "$1" 2>/dev/null)" = true ] || { echo "  컨테이너가 멈춤"; return 1; }
    sleep 5
  done
  return 1
}

# application 을 새 설정으로 겹쳐 띄운다. 새 것이 응답하지 않으면 새 것만 지우고 옛 것을 그대로 둔다
roll_app() {
  [ "$DRY" = 1 ] && { echo "DRY: application 다시 띄우기 건너뜀"; return 0; }
  local old new n
  old=$(docker compose ps -q application)
  n=$(printf '%s\n' "$old" | grep -c . || true)
  docker compose up -d --no-deps --no-recreate --scale "application=$((n + 1))" application
  new=$(docker compose ps -q application | grep -vxF -f <(printf '%s\n' "$old" | grep .) || true)
  [ "$(printf '%s\n' "$new" | grep -c .)" = 1 ] || { echo "새 application 컨테이너가 하나가 아님: $new"; return 1; }
  echo "application 새 컨테이너 $(docker inspect -f '{{.Name}}' "$new")"
  if ! answers "$new" 8080 /v3/api-docs; then
    echo "새 application 이 응답 안 함, 새 것만 지움"; docker logs --tail 60 "$new" 2>&1 || true
    docker stop -t 60 "$new" >/dev/null; docker rm "$new" >/dev/null; return 1
  fi
  sleep 3
  for o in $old; do docker stop -t 60 "$o" >/dev/null; docker rm "$o" >/dev/null; done
  docker compose up -d --no-deps --no-recreate --scale application=1 application >/dev/null 2>&1 || true
  echo "application 바꿈"
}

# socket 은 두 개를 같이 띄우면 polling 이 깨져서 그 자리에서 다시 만든다
roll_socket() {
  [ "$DRY" = 1 ] && { echo "DRY: socket 다시 띄우기 건너뜀"; return 0; }
  docker compose up -d --no-deps --force-recreate socket
  answers "$(docker compose ps -q socket)" 3000 '/socket.io/?EIO=4&transport=polling' || { echo "socket 이 응답 안 함"; docker compose logs --tail 60 socket; return 1; }
  echo "socket 바꿈"
}

env_has() { grep -qE "^$1=.+" .env; }
# 실행 중인 그 서비스 컨테이너가 모두 .env 와 같은 값의 키를 가졌는지(값은 해시로만 견주고 출력하지 않는다)
running_has() {
  local id any=0 want
  want=$(sed -n "s/^$2=//p" .env | tail -n1 | sha256sum)
  for id in $(docker compose ps -q "$1"); do
    any=1
    [ "$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$id" | sed -n "s/^$2=//p" | tail -n1 | sha256sum)" = "$want" ] || return 1
  done
  [ "$any" = 1 ] && grep -qE "^$2=.+" .env
}
running_lacks() { # 서비스, 키. 컨테이너에 키가 아직 남아 있는지
  local id
  for id in $(docker compose ps -q "$1"); do
    docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$id" | grep -qE "^$2=" && return 1
  done
  return 0
}
env_set_new() { # 키 이름. 값은 화면에 내지 않는다
  local v
  v=$(python3 -c 'import secrets; print(secrets.token_hex(32))')
  [ -z "$(tail -c1 .env)" ] || echo >> .env   # 마지막 줄에 줄바꿈이 없으면 붙어 버린다
  printf '%s=%s\n' "$1" "$v" >> .env
  unset v
  echo ".env: $1 넣음(값은 출력 안 함)"
}

case "$PART" in
  jvm-oom)
    cp -p docker-compose.yml "docker-compose.yml.bak-$TS"
    r=$(python3 - <<'PY'
import re
p = "docker-compose.yml"
lines = open(p).read().split("\n")
sec, hit, changed = None, False, False
flag = "-XX:+ExitOnOutOfMemoryError"
for i, l in enumerate(lines):
    m = re.match(r"^  ([A-Za-z0-9_-]+):\s*$", l)
    if m: sec = m.group(1)
    elif re.match(r"^\S", l): sec = None
    if sec != "application" or "JAVA_TOOL_OPTIONS" not in l:
        continue
    hit = True
    if flag in l:
        continue
    m2 = re.match(r'^(.*JAVA_TOOL_OPTIONS:\s*")([^"]*)(".*)$', l) or re.match(r"^(.*JAVA_TOOL_OPTIONS=)([^\"',}\]]*)(.*)$", l)
    if not m2:
        raise SystemExit("JAVA_TOOL_OPTIONS 줄 형식을 모름: " + l.strip())
    lines[i] = m2.group(1) + m2.group(2).rstrip() + " " + flag + m2.group(3)
    changed = True
if not hit:
    raise SystemExit("application 에 JAVA_TOOL_OPTIONS 가 없음")
if changed:
    open(p, "w").write("\n".join(lines))
print("changed" if changed else "same")
PY
)
    docker compose config -q || { cp -p "docker-compose.yml.bak-$TS" docker-compose.yml; echo "compose 검사 실패, 되돌림"; exit 1; }
    echo "JAVA_TOOL_OPTIONS: $(docker compose config --format json | python3 -c 'import json,sys; print(json.load(sys.stdin)["services"]["application"]["environment"]["JAVA_TOOL_OPTIONS"])')"
    if [ "$r" = same ]; then
      echo "compose 는 이미 맞음"
      [ "$DRY" = 1 ] && exit 0
      for id in $(docker compose ps -q application); do
        if docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$id" | grep -q '^JAVA_TOOL_OPTIONS=.*ExitOnOutOfMemoryError'; then
          echo "실행 중인 application 도 이미 맞음"; exit 0; fi
      done
    fi
    roll_app || { cp -p "docker-compose.yml.bak-$TS" docker-compose.yml; echo "옛 compose 로 되돌림"; exit 1; }
    [ "$DRY" = 1 ] || docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$(docker compose ps -q application)" | grep '^JAVA_TOOL_OPTIONS=' ;;

  split-keys)
    env_has ROOM_RESULT_KEY || env_has SPRING_TO_SOCKET_KEY || { echo ".env 에 서버 간 키가 하나도 없음, 멈춤"; exit 1; }
    if ! env_has SPRING_TO_SOCKET_KEY || ! env_has SOCKET_TO_SPRING_KEY || grep -q '^ROOM_RESULT_KEY=' .env; then
      cp -p .env ".env.bak-keys-$TS"; chmod 600 ".env.bak-keys-$TS"; echo "백업 .env.bak-keys-$TS (예전 키가 들어 있어 확인 뒤 지운다)"
    fi
    # 중간에 멈췄다 다시 돌려도 순서가 지켜지게, .env 에 있어도 실행 중인 컨테이너가 모르면 다시 띄운다
    sk() { [ "$DRY" = 1 ] || running_has "$1" "$2"; }
    need() { sk "$1" "$2" || { echo "$1 이 $2 를 아직 모름, 멈춤"; return 1; }; }
    # 실패하면 받는 쪽이 아직 모르는 새 키를 .env 에서 뺀다. 그래야 나중 배포로 보내는 쪽만 새 키를 쓰는 일이 없다
    undo() {
      [ "$DRY" = 1 ] && return 0
      grep -q '^ROOM_RESULT_KEY=' .env || { echo "실패: ROOM_RESULT_KEY 가 이미 없어 새 키는 그대로 둠(.env.bak-keys-$TS 참고)"; return 0; }
      running_has socket SPRING_TO_SOCKET_KEY || { sed -i '/^SPRING_TO_SOCKET_KEY=/d' .env; echo "실패: SPRING_TO_SOCKET_KEY 를 .env 에서 뺌"; }
      running_has application SOCKET_TO_SPRING_KEY || { sed -i '/^SOCKET_TO_SPRING_KEY=/d' .env; echo "실패: SOCKET_TO_SPRING_KEY 를 .env 에서 뺌"; }
      [ -n "$(docker compose ps -q socket)" ] || { echo "socket 이 없어 다시 올림"; docker compose up -d --no-deps socket || true; }
    }
    trap 'rc=$?; [ "$rc" = 0 ] || undo' EXIT
    trap 'exit 143' TERM INT
    echo "1) Spring -> Socket 키: 받는 socket 먼저"
    env_has SPRING_TO_SOCKET_KEY || env_set_new SPRING_TO_SOCKET_KEY
    env_has SPRING_TO_SOCKET_KEY || { echo ".env 에 SPRING_TO_SOCKET_KEY 가 안 보임"; false; }
    sk socket SPRING_TO_SOCKET_KEY || roll_socket
    need socket SPRING_TO_SOCKET_KEY
    sk application SPRING_TO_SOCKET_KEY || roll_app
    need application SPRING_TO_SOCKET_KEY
    echo "2) Socket -> Spring 키: 받는 application 먼저"
    env_has SOCKET_TO_SPRING_KEY || env_set_new SOCKET_TO_SPRING_KEY
    env_has SOCKET_TO_SPRING_KEY || { echo ".env 에 SOCKET_TO_SPRING_KEY 가 안 보임"; false; }
    sk application SOCKET_TO_SPRING_KEY || roll_app
    need application SOCKET_TO_SPRING_KEY
    sk socket SOCKET_TO_SPRING_KEY || roll_socket
    need socket SOCKET_TO_SPRING_KEY
    echo "3) 예전 ROOM_RESULT_KEY 지우기(두 서버가 두 키를 다 가진 것을 확인한 뒤)"
    for svc in socket application; do for k in SPRING_TO_SOCKET_KEY SOCKET_TO_SPRING_KEY; do need "$svc" "$k"; done; done
    env_has SPRING_TO_SOCKET_KEY || exit 1
    env_has SOCKET_TO_SPRING_KEY || exit 1
    sed -i '/^ROOM_RESULT_KEY=/d' .env
    if [ "$DRY" != 1 ]; then
      running_lacks socket ROOM_RESULT_KEY || roll_socket
      running_lacks application ROOM_RESULT_KEY || roll_app
    fi
    trap - EXIT
    echo ".env 키 이름: $(grep -oE '^(SPRING_TO_SOCKET_KEY|SOCKET_TO_SPRING_KEY|ROOM_RESULT_KEY)=' .env | tr -d = | tr '\n' ' ')" ;;

  restore-image)
    f=ops/restore-mysql.sh
    [ -f "$f" ] || { echo "$f 없음"; exit 1; }
    if grep -q 'mysql:8.0-debian' "$f"; then
      docker run --rm --entrypoint mysqlbinlog percona/percona-server:8.4 --version || { echo "percona 8.4 에서 mysqlbinlog 가 안 돌아 그대로 둠"; exit 1; }
      cp -p "$f" "$f.bak-$TS"
      sed -i 's#mysql:8\.0-debian#percona/percona-server:8.4#g' "$f"
      sed -i 's#--rm --volumes-from#--rm --user root --volumes-from#g' "$f"
      bash -n "$f"; echo "$f: mysqlbinlog 이미지 percona/percona-server:8.4 로 바꿈"
    else echo "$f: 8.0-debian 없음, 그대로"; fi
    grep -n 'BINLOG_IMAGE=' "$f" || true ;;

  *) echo "모르는 PART: $PART"; exit 2 ;;
esac
