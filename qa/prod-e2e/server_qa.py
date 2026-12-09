#!/usr/bin/env python3
"""운영 E2E 도우미. 운영 서버 /opt/babmuckdang 에서 root 로 돈다(prod-e2e.yml 이 SSM 으로 보낸다).

  demo-on HOURS : 시연 로그인을 HOURS 시간만 켠다. 새 시연 코드를 만들어 .env 에 넣고 application 을 겹쳐 띄워 바꾼다.
                  마지막 줄에 DEMO_SECRET=... 를 찍는다(워크플로가 받아서 가린다. 로그에 남기지 않는다).
  demo-off      : 시연 로그인을 끄고 시연 코드를 새 값으로 바꾼다. application 을 겹쳐 띄워 바꾼다.
  report        : 읽기만 한다. binlog 상태와 시연 회원(qa_demo1~5)의 알림·약속·친구 수를 찍는다.
  cleanup-dry   : 시연 회원과 그 회원에 딸린 행을 표마다 몇 개 지울지 찍기만 한다.
  cleanup       : 위 행을 한 트랜잭션으로 지운다. 소셜 계정이 붙은 회원이 섞이면 아무것도 안 지운다.

지울 행 찾기: 시연 회원 id 에서 시작해 외래 키를 따라 자식 행을 모은다(자식 쪽으로만 간다. 부모 쪽으로는 안 간다).
외래 키가 없는 회원 열(member_id, author_id, receiver_id 등 이름 규칙)도 시연 회원을 가리키면 모은다.
"""
import datetime
import os
import re
import secrets
import shutil
import subprocess
import sys
import time

ENV = '.env'
MARKER = '.qa-demo-on'
DEMO_EMAIL_RE = r'^qa_demo[1-5]@users\\.noreply\\.babmuckdang$'
# 외래 키 없이 회원 id 를 담는 열 이름(회원 표 자신은 빼고)
MEMBER_COL_RE = re.compile(
    r'^(member|author|receiver|sender|inviter|invitee|requester|addressee|reporter|reported|reported_member|'
    r'blocker|blocked|blocked_member|tagged_member|target_member|writer|owner|host|creator|actor|'
    r'referrer|referee|redeemer|friend|user|participant|recipient|from_member|to_member|member_low|member_high|used_by)_id$')
MAX_ROWS = 20000  # 시연 데이터가 이보다 많으면 잘못 고른 것으로 보고 멈춘다
KST = datetime.timezone(datetime.timedelta(hours=9))


def run(cmd, **kw):
    return subprocess.run(cmd, text=True, capture_output=True, **kw)


def mysql(sql):
    r = run(['docker', 'compose', 'exec', '-T', 'mysql', 'sh', '-c',
             'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql --default-character-set=utf8mb4 -uroot -N -B "$MYSQL_DATABASE"'],
            input=sql)
    if r.returncode:
        if 'ERROR 1242' in r.stderr:
            sys.exit('안전 확인 실패(모은 행이 계속 늘거나, 지운 뒤 끊긴 참조가 생김). 커밋하지 않고 되돌림')
        sys.exit('mysql 오류: ' + r.stderr.strip()[-600:])
    return [line.split('\t') for line in r.stdout.splitlines() if line != '']


def q(name):
    return '`' + name.replace('`', '``') + '`'


# ---------------- .env ----------------
def set_env(values, drop=()):
    st = os.stat(ENV)
    lines = open(ENV, encoding='utf-8').read().split('\n')
    out, seen = [], set()
    for line in lines:
        key = line.split('=', 1)[0].strip() if '=' in line and not line.lstrip().startswith('#') else None
        if key in drop:
            continue
        if key in values:
            out.append(key + '=' + values[key])
            seen.add(key)
            continue
        out.append(line)
    tail = 1 if out and out[-1] == '' else 0
    for key, value in values.items():
        if key not in seen:
            out.insert(len(out) - tail, key + '=' + value)
    tmp = ENV + '.qa-tmp'
    with open(tmp, 'w', encoding='utf-8') as f:
        f.write('\n'.join(out))
    os.chmod(tmp, st.st_mode & 0o7777)
    os.chown(tmp, st.st_uid, st.st_gid)
    os.replace(tmp, ENV)


def container_ip(cid):
    return run(['docker', 'inspect', '-f', '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}', cid]).stdout.strip()


def wait_healthy(cid):
    for _ in range(60):
        ip = container_ip(cid)
        code = run(['curl', '-s', '-o', '/dev/null', '-m', '5', '-w', '%{http_code}', 'http://' + ip + ':8080/v3/api-docs']).stdout.strip()
        if ip and code.isdigit() and 200 <= int(code) < 500:
            return True
        if run(['docker', 'inspect', '-f', '{{.State.Running}}', cid]).stdout.strip() != 'true':
            return False
        time.sleep(5)
    return False


def rollout_application():
    """deploy.sh 와 같은 겹쳐 띄우기: 새 컨테이너(새 .env)를 옆에 띄우고 응답하면 예전 것을 멈춘다. 이미지는 그대로."""
    old = [c for c in run(['docker', 'compose', 'ps', '-q', 'application']).stdout.split() if c]
    r = run(['docker', 'compose', 'up', '-d', '--no-deps', '--no-recreate', '--scale', 'application=%d' % (len(old) + 1), 'application'])
    if r.returncode:
        sys.exit('새 application 을 못 띄움: ' + r.stderr[-400:])
    new = [c for c in run(['docker', 'compose', 'ps', '-q', 'application']).stdout.split() if c and c not in old]
    if len(new) != 1:
        sys.exit('새 컨테이너가 하나가 아님: %s' % new)
    if not wait_healthy(new[0]):
        # 운영 로그는 공개 Actions 로그에 내지 않고 서버에만 남긴다
        with open('/tmp/prod-e2e-rollout-fail.log', 'w') as f:
            f.write(run(['docker', 'logs', '--tail', '200', new[0]]).stderr)
        print('새 application 이 응답하지 않음. 로그는 서버 /tmp/prod-e2e-rollout-fail.log')
        run(['docker', 'stop', '-t', '60', new[0]])
        run(['docker', 'rm', new[0]])
        return False
    time.sleep(3)  # Caddy 가 1초마다 DNS 를 다시 읽는다
    for c in old:
        run(['docker', 'stop', '-t', '60', c])
        run(['docker', 'rm', c])
    run(['docker', 'compose', 'up', '-d', '--no-deps', '--no-recreate', '--scale', 'application=1', 'application'])
    return True


def app_env(key):
    cid = run(['docker', 'compose', 'ps', '-q', 'application']).stdout.split()
    return run(['docker', 'exec', cid[0], 'printenv', key]).stdout.strip() if cid else ''


def env_value(key):
    for line in open(ENV, encoding='utf-8'):
        if line.split('=', 1)[0].strip() == key and '=' in line:
            return line.split('=', 1)[1].strip()
    return ''


def demo_on(hours):
    if not re.fullmatch(r'[1-6]', str(hours)):
        sys.exit('hours 는 1~6')
    hours = int(hours)
    if env_value('DEMO_LOGIN_ENABLED') == 'true':
        sys.exit('시연 로그인이 이미 켜져 있음(다른 시연 중일 수 있음). 건드리지 않음')
    ts = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    backup = ENV + '.bak-qa-' + ts
    shutil.copy2(ENV, backup)
    secret = secrets.token_urlsafe(36)
    until = (datetime.datetime.now(KST) + datetime.timedelta(hours=hours)).strftime('%Y-%m-%dT%H:%M')
    open(MARKER, 'w').write(ts + '\n')  # 이 도구가 켰다는 표시. demo-off 는 이 표시가 있을 때만 끈다
    set_env({'DEMO_LOGIN_ENABLED': 'true', 'DEMO_LOGIN_SECRET': secret, 'DEMO_LOGIN_UNTIL': until})
    if not rollout_application() or app_env('DEMO_LOGIN_ENABLED') != 'true':
        shutil.copy2(backup, ENV)
        rollout_application()
        sys.exit('시연 로그인을 켜지 못해 .env 를 되돌림(백업 ' + backup + ')')
    print('demo login on until %s KST (.env 백업 %s)' % (until, backup))
    print('DEMO_SECRET=' + secret)


def demo_off():
    if not os.path.exists(MARKER):
        print('이 도구가 켠 시연 로그인이 아님(표시 없음). 건드리지 않음')
        return
    set_env({'DEMO_LOGIN_ENABLED': 'false', 'DEMO_LOGIN_SECRET': secrets.token_urlsafe(36)}, drop=('DEMO_LOGIN_UNTIL',))
    ok = rollout_application()
    state = app_env('DEMO_LOGIN_ENABLED')
    print('demo login off: rollout %s, DEMO_LOGIN_ENABLED=%s' % ('ok' if ok else 'FAILED', state))
    if not ok or state != 'false':
        sys.exit(1)
    # demo-on 이 남긴 .env 백업(운영 비밀값이 들어 있음)을 지운다
    for f in os.listdir('.'):
        if f.startswith(ENV + '.bak-qa-'):
            os.remove(f)
    os.remove(MARKER)


# ---------------- 읽기 ----------------
def demo_ids():
    return [r[0] for r in mysql("SELECT id FROM member WHERE email REGEXP '%s' ORDER BY id;" % DEMO_EMAIL_RE)]


def report():
    print('## binlog')
    for r in mysql("SHOW VARIABLES WHERE Variable_name IN ('log_bin','binlog_format','binlog_expire_logs_seconds','sync_binlog','server_id');"):
        print('  ' + ' = '.join(r))
    logs = run(['docker', 'compose', 'exec', '-T', 'mysql', 'sh', '-c',
                'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -B -e "SHOW BINARY LOGS"'])
    rows = [x for x in logs.stdout.splitlines() if x.strip()]
    print('  binary logs: %d개%s' % (len(rows), (', 마지막 ' + rows[-1]) if rows else (' (' + logs.stderr.strip()[-160:] + ')')))
    ids = demo_ids()
    print('## 시연 회원 id: %s' % (','.join(ids) or '없음'))
    if not ids:
        return
    s = ','.join(ids)
    print('## DB 지금 시각: ' + mysql('SELECT NOW();')[0][0])
    print('## 알림(받는 사람, 종류, 만든 시각, 제목)')
    for r in mysql("SELECT receiver_id, type, created_at, title "
                   "FROM notification WHERE receiver_id IN (%s) ORDER BY id;" % s):
        print('  ' + ' | '.join(r))
    print('## 약속 전 알림 행(MEETING_REMINDER*)')
    for r in mysql("SELECT receiver_id, dedup_key FROM notification WHERE receiver_id IN (%s) AND dedup_key LIKE 'MEETING_REMINDER%%' ORDER BY id;" % s):
        print('  ' + ' | '.join(r))
    print('## 표별 시연 회원 행 수')
    for table, col, n in count_member_refs(ids):
        if n:
            print('  %s.%s = %s' % (table, col, n))


def count_member_refs(ids):
    out = []
    for table, col in member_columns():
        n = mysql('SELECT COUNT(*) FROM %s WHERE %s IN (%s);' % (q(table), q(col), ','.join(ids)))[0][0]
        out.append((table, col, int(n)))
    return out


def schema():
    pks = {}
    for t, cols in mysql("SELECT table_name, GROUP_CONCAT(column_name ORDER BY ordinal_position) FROM information_schema.key_column_usage "
                         "WHERE table_schema=DATABASE() AND constraint_name='PRIMARY' GROUP BY table_name;"):
        pks[t] = cols.split(',')
    fks = mysql("SELECT table_name, column_name, referenced_table_name, referenced_column_name FROM information_schema.key_column_usage "
                "WHERE table_schema=DATABASE() AND referenced_table_name IS NOT NULL ORDER BY table_name, constraint_name, ordinal_position;")
    return pks, fks


def member_columns():
    pks, fks = schema()
    fk_cols = {(t, c) for t, c, _, _ in fks}
    cols = []
    for t, c in mysql("SELECT table_name, column_name FROM information_schema.columns WHERE table_schema=DATABASE() "
                      "AND data_type IN ('bigint','int') ORDER BY table_name, ordinal_position;"):
        if t == 'member':
            continue
        if (t, c) in fk_cols:
            if any(ft == t and fc == c and pt == 'member' for ft, fc, pt, _ in fks):
                cols.append((t, c))
        elif MEMBER_COL_RE.match(c):
            cols.append((t, c))
    return cols


# ---------------- 정리 ----------------
# 외래 키 없이 kind 값에 따라 다른 표를 가리키는 열: (표, 열, kind 열, {kind 값: 부모 표})
POLY = [
    ('meeting_place', 'ref_id', 'kind', {'ANNOUNCEMENT': 'post', 'INVITATION': 'invitation', 'INVITATION_GROUP': 'invitation_group'}),
    ('meeting_attendance', 'meeting_id', 'kind', {'ANNOUNCEMENT': 'post', 'INVITATION': 'invitation'}),
]
PASSES = 20


def fail_if(cond_sql):
    """조건이 참이면 오류를 내서 mysql 을 멈춘다(트랜잭션은 커밋되지 않고 세션이 끝나며 되돌려진다)."""
    return 'SELECT IF(%s, (SELECT 1 UNION ALL SELECT 2), 0) INTO @qa_guard;' % cond_sql


def cleanup(apply):
    ids = demo_ids()
    if not ids:
        print('시연 회원 없음. 지울 것 없음')
        return
    idl = ','.join(ids)
    linked = mysql("SELECT COUNT(*) FROM social_account WHERE member_id IN (%s);" % idl)[0][0]
    if linked != '0':
        sys.exit('시연 이메일 회원에 소셜 계정이 붙어 있음(실제 사용자일 수 있음). 멈춤')
    pks, fks = schema()
    mcols = member_columns()
    tables = sorted(t for t in pks if t != 'member')
    no_pk = sorted({t for t, _ in mcols if t not in pks})
    sql = ['DROP TEMPORARY TABLE IF EXISTS `d__member`;',
           'CREATE TEMPORARY TABLE `d__member` (PRIMARY KEY (`id`)) SELECT `id` FROM `member` WHERE `id` IN (%s);' % idl]
    for t in tables:
        cols = ','.join(q(c) for c in pks[t])
        for name in ('d__' + t, 'c__' + t):
            sql.append('DROP TEMPORARY TABLE IF EXISTS %s;' % q(name))
            sql.append('CREATE TEMPORARY TABLE %s (PRIMARY KEY (%s)) SELECT %s FROM %s LIMIT 0;' % (q(name), cols, cols, q(t)))
    rules = []  # (자식 표, 자식 열, 부모 표, 부모 열, 추가 조건)
    for t, c in mcols:
        if t in pks:
            rules.append((t, c, 'member', 'id', ''))
    for t, c, pt, pc in fks:
        if t in pks and pt != 'member' and pt in pks:
            rules.append((t, c, pt, pc, ''))
    cols_of = {}
    for t, c in mysql("SELECT table_name, column_name FROM information_schema.columns WHERE table_schema=DATABASE();"):
        cols_of.setdefault(t, set()).add(c)
    for t, c, kc, kinds in POLY:
        if t in pks and {c, kc} <= cols_of.get(t, set()):
            for kind, pt in kinds.items():
                if pt in pks:
                    rules.append((t, c, pt, pks[pt][0], " AND ch.%s = '%s'" % (q(kc), kind)))

    def one_pass():
        out = []
        for t in tables:  # 자기 자신을 가리키는 규칙용 사본(임시 표는 한 문장에서 두 번 못 연다)
            out.append('DELETE FROM %s; INSERT INTO %s SELECT * FROM %s;' % (q('c__' + t), q('c__' + t), q('d__' + t)))
        for t, c, pt, pc, cond in rules:
            cols = ','.join('ch.' + q(x) for x in pks[t])
            if pt == 'member':
                src = 'JOIN `d__member` d ON d.`id` = ch.%s' % q(c)
            else:
                dt = 'c__' + pt if pt == t else 'd__' + pt
                on = ' AND '.join('d.%s = p.%s' % (q(x), q(x)) for x in pks[pt])
                src = 'JOIN %s p ON p.%s = ch.%s JOIN %s d ON %s' % (q(pt), q(pc), q(c), q(dt), on)
            out.append('INSERT IGNORE INTO %s SELECT %s FROM %s ch %s WHERE 1=1%s;' % (q('d__' + t), cols, q(t), src, cond))
        return out

    total_sql = '(' + '+'.join('(SELECT COUNT(*) FROM %s)' % q('d__' + t) for t in tables) + ')'
    for _ in range(PASSES):
        sql += one_pass()
    sql.append('SET @qa_before = %s;' % total_sql)
    sql += one_pass()
    sql.append(fail_if('@qa_before <> %s' % total_sql))  # 한 번 더 돌려도 늘면 덜 모은 것 → 멈춤
    # 시연 회원이 아닌 회원이 주인인 행(실제 사용자가 시연 글에 단 댓글 등)
    foreign = []
    for t, c in mcols:
        if t in pks:
            using = ','.join(q(x) for x in pks[t])
            foreign.append("SELECT 'FOREIGN', '%s.%s', COUNT(*) FROM %s x JOIN %s d USING (%s) WHERE x.%s IS NOT NULL AND x.%s NOT IN (%s) HAVING COUNT(*) > 0;"
                           % (t, c, q(t), q('d__' + t), using, q(c), q(c), idl))
    report_sql = list(sql)
    report_sql.append("SELECT 'member', COUNT(*) FROM `d__member`;")
    for t in tables:
        report_sql.append("SELECT '%s', COUNT(*) FROM %s;" % (t, q('d__' + t)))
    report_sql += foreign
    rows = mysql('\n'.join(report_sql))
    counts = [r for r in rows if r[0] != 'FOREIGN']
    foreign_rows = [r for r in rows if r[0] == 'FOREIGN']
    total = sum(int(n) for _, n in counts)
    print('지울 행(표, 수):')
    for t, n in counts:
        if n != '0':
            print('  %s %s' % (t, n))
    print('합계 %d행 (규칙 %d개, 회원 열 %d개, %d번 돌려 더 늘지 않음 확인)' % (total, len(rules), len(mcols), PASSES + 1))
    if no_pk:
        print('기본 키가 없어 못 지우는 표: ' + ', '.join(no_pk))
    for r in foreign_rows:
        print('  다른 회원이 주인인 행: %s %s' % (r[1], r[2]))
    if not apply:
        return
    if foreign_rows:
        sys.exit('다른 회원(실제 사용자일 수 있음)이 주인인 행이 섞여 있어 지우지 않음. 위 표를 보고 따로 정리할 것')
    if total > MAX_ROWS:
        sys.exit('지울 행이 %d개를 넘어 멈춤' % MAX_ROWS)
    sql.append('SET FOREIGN_KEY_CHECKS=0; START TRANSACTION;')
    for f in foreign:  # 지우기 직전에 같은 세션에서 다시 확인(그 사이 실제 사용자가 남긴 행)
        sql.append(fail_if('EXISTS (%s)' % f.rstrip(';')))
    for t in tables:
        using = ','.join(q(c) for c in pks[t])
        sql.append('DELETE x FROM %s x JOIN %s d USING (%s);' % (q(t), q('d__' + t), using))
    # 실제 회원이 시연 회원을 가리키는 회원 표 자기 참조(예: 추천인)는 지우지 않고 비운다
    for t, c, pt, pc in fks:
        if t == 'member' and pt == 'member':
            sql.append('UPDATE `member` SET %s = NULL WHERE %s IN (%s);' % (q(c), q(c), idl))
    sql.append('DELETE x FROM `member` x JOIN `d__member` d USING (`id`);')
    # 커밋 전에 끊긴 외래 키가 있는지 본다. 있으면 오류로 멈춰 되돌린다
    orphan = ['(SELECT COUNT(*) FROM %s ch LEFT JOIN %s p ON p.%s = ch.%s WHERE ch.%s IS NOT NULL AND p.%s IS NULL)'
              % (q(t), q(pt), q(pc), q(c), q(c), q(pc)) for t, c, pt, pc in fks]
    if orphan:
        sql.append(fail_if('(%s) > 0' % '+'.join(orphan)))
    sql.append('COMMIT; SET FOREIGN_KEY_CHECKS=1;')
    sql.append("SELECT COUNT(*) FROM member WHERE email REGEXP '%s';" % DEMO_EMAIL_RE)
    left = mysql('\n'.join(sql))[-1][0]
    print('지움(끊긴 참조 0곳 확인 뒤 커밋). 남은 시연 회원 %s명' % left)
    for t in no_pk:
        print('  기본 키 없는 표 %s: 확인 필요' % t)


def main():
    if not os.path.exists(ENV):
        sys.exit('/opt/babmuckdang 에서 돌려야 함')
    mode = sys.argv[1] if len(sys.argv) > 1 else ''
    if mode == 'demo-on':
        demo_on(sys.argv[2] if len(sys.argv) > 2 else 3)
    elif mode == 'demo-off':
        demo_off()
    elif mode == 'report':
        report()
    elif mode in ('cleanup-dry', 'cleanup'):
        cleanup(mode == 'cleanup')
    else:
        sys.exit('mode: demo-on HOURS | demo-off | report | cleanup-dry | cleanup')


if __name__ == '__main__':
    main()
