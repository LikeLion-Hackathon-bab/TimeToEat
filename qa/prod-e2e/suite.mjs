// 운영 화면 E2E: 시연 회원 3명(qa_demo1~3)이 브라우저 3개로 여러 명 흐름을 진행한다.
// 규칙: 기능 단계는 화면으로만 한다(API 직접 호출·force 클릭 없음). 로그인만 시연 로그인 API 를 쓴다(카카오 대신).
// 결과: out/results.json, out/RESULTS.md, out/screens/*.png
// 환경값: BASE_URL(운영 주소), DEMO_SECRET(워크플로가 서버에서 받아 가린 값. 로그에 찍지 않는다)
import { chromium } from 'playwright';
import fs from 'node:fs';
import zlib from 'node:zlib';

const BASE = (process.env.BASE_URL || 'https://babmuckdang.vercel.app').replace(/\/$/, '');
const SECRET = process.env.DEMO_SECRET || '';
const OUT = 'out';
const TAG = '[테스트]';
fs.mkdirSync(OUT + '/screens', { recursive: true });
const sleep = ms => new Promise(r => setTimeout(r, ms));
const results = [];
let shotSeq = 0;
const STAGE_BTN = /^(선택을 완료할게요|채팅방 입장하기|준비 완료|날짜 선택 완료|시간 선택 완료|장소 추가 완료|장소 선택 완료|선택 완료|다음으로|빼지 않고 넘어가기|뺄 메뉴 선택 완료|메뉴 선택 완료|식당 선택 완료)$/;
const ACCOUNTS = [{ n: 1, name: 'QA민준' }, { n: 2, name: 'QA서연' }, { n: 3, name: 'QA지윤' }];

// ---------- 기록 ----------
class Fail extends Error {}
class Skip extends Error {}
const expect = (ok, what, got) => { if (!ok) throw new Fail('기대: ' + what + ' / 실제: ' + (typeof got === 'string' ? got : JSON.stringify(got))); };
const skip = why => { throw new Skip(why); };
function save() {
  fs.writeFileSync(OUT + '/results.json', JSON.stringify(results, null, 1));
  const n = s => results.filter(r => r.status === s).length;
  const md = ['# 운영 화면 E2E 결과', '', `주소 ${BASE}, ${new Date().toISOString()}`, '', `통과 ${n('PASS')} · 실패 ${n('FAIL')} · 미확인 ${n('SKIP')}`, '',
    '| ID | 결과 | 내용 | 메모 |', '|---|---|---|---|',
    ...results.map(r => `| ${r.id} | ${r.status} | ${r.title} | ${(r.reason ? r.reason + ' ' : '') + (r.notes || []).join(' · ')} |`.replace(/\n/g, ' '))];
  fs.writeFileSync(OUT + '/RESULTS.md', md.join('\n') + '\n');
}
async function shot(p, name) {
  const f = 'screens/' + String(++shotSeq).padStart(3, '0') + '-' + name.replace(/[^\w.-]+/g, '_') + '.png';
  try { await p.screenshot({ path: OUT + '/' + f, timeout: 10000 }); return f; } catch { return null; }
}
async function bodyText(p) { try { return (await p.locator('body').innerText({ timeout: 3000 })).replace(/\s+/g, ' ').slice(0, 500); } catch { return '(본문 읽기 실패)'; } }
// 실패한 화면이 어디였는지: 제목, 알림·토스트 문구, 막힌 다음 버튼 여부
async function screenHint(p) {
  try {
    return await p.evaluate(() => {
      const t = el => (el.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 80);
      const h = [...document.querySelectorAll('h1,h2')].map(t).filter(Boolean).slice(0, 2);
      const live = [...document.querySelectorAll('[role=alert],[role=status],[aria-live]')].map(t).filter(Boolean).slice(0, 3);
      const next = [...document.querySelectorAll('button')].filter(b => t(b) === '다음').map(b => (b.getAttribute('aria-disabled') === 'true' || b.disabled ? '다음(막힘)' : '다음'));
      return [h.join(' · '), live.length ? '안내: ' + live.join(' · ') : '', next.join(',')].filter(Boolean).join(' | ');
    });
  } catch { return '(화면 읽기 실패)'; }
}
async function T(id, title, pages, fn) {
  const ev = { notes: [], shots: [], note(...a) { this.notes.push(a.join(' ')); }, async shot(p, n) { const s = await shot(p, id + '-' + n); if (s) this.shots.push(s); } };
  const t0 = Date.now();
  try {
    await fn(ev);
    results.push({ id, title, status: 'PASS', notes: ev.notes, shots: ev.shots, ms: Date.now() - t0 });
    console.log('PASS', id, title);
    save(); return true;
  } catch (e) {
    const status = e instanceof Skip ? 'SKIP' : 'FAIL';
    const evidence = [];
    if (status === 'FAIL') for (const p of pages.filter(Boolean)) {
      const s = await shot(p, id + '-fail-' + p.label); if (s) ev.shots.push(s);
      const ex = { who: p.label, url: safePath(p), body: await bodyText(p), screen: await screenHint(p) };
      evidence.push(ex);
      // 결과 파일은 이 환경에서 못 받을 수 있어 실행 기록에도 남긴다. 남의 글·이름이 섞이지 않게 주소·제목·안내 문구만.
      console.log('  at', ex.who, ex.url, '|', ex.screen);
    }
    results.push({ id, title, status, reason: String(e && e.message || e).split('\n')[0].slice(0, 400), notes: ev.notes, shots: ev.shots, evidence, ms: Date.now() - t0 });
    console.log(status, id, title, '-', String(e && e.message || e).split('\n').filter(l => l.trim() && !/^=+/.test(l.trim())).slice(0, 3).join(' / ').slice(0, 400));
    save(); return false;
  }
}
const safePath = p => { try { const u = new URL(p.url()); return u.pathname + u.search; } catch { return ''; } };
const appears = (loc, ms = 4000) => loc.first().waitFor({ timeout: ms }).then(() => true, () => false);

// ---------- 시험 사진(직접 만든 그림, 저작권 없음) ----------
function makePng(w, h, seed) {
  const crc = buf => { let c, crc = 0xffffffff; for (const b of buf) { c = (crc ^ b) & 0xff; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; crc = (crc >>> 8) ^ c; } return (crc ^ 0xffffffff) >>> 0; };
  const chunk = (type, data) => { const len = Buffer.alloc(4); len.writeUInt32BE(data.length); const td = Buffer.concat([Buffer.from(type), data]); const c = Buffer.alloc(4); c.writeUInt32BE(crc(td)); return Buffer.concat([len, td, c]); };
  const raw = Buffer.alloc((w * 3 + 1) * h);
  for (let y = 0; y < h; y++) { raw[y * (w * 3 + 1)] = 0; for (let x = 0; x < w; x++) { const i = y * (w * 3 + 1) + 1 + x * 3; const d = Math.hypot(x - w / 2, y - h / 2) / (w / 2);
    const plate = d < 0.9, food = d < 0.55 + 0.05 * Math.sin((x + seed) / 7);
    raw[i] = food ? 200 + (x * seed) % 55 : plate ? 245 : 90; raw[i + 1] = food ? 90 + (y % 40) : plate ? 245 : 60; raw[i + 2] = food ? 40 : plate ? 240 : 40; } }
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 2;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}
const PNG = makePng(480, 480, 3);

// ---------- 브라우저 ----------
let browser;
async function newPage(label) {
  const ctx = await browser.newContext({ viewport: { width: 393, height: 852 }, locale: 'ko-KR', timezoneId: 'Asia/Seoul',
    geolocation: { latitude: 37.4979, longitude: 127.0276 }, permissions: ['geolocation'] });
  const p = await ctx.newPage(); p.label = label;
  p.on('dialog', d => { console.log('DIALOG', label, d.message()); d.accept().catch(() => {}); });
  p.on('pageerror', e => console.log('PAGE ERROR', label, String(e).slice(0, 240)));
  p.on('response', res => { let u; try { u = new URL(res.url()); } catch { return; }
    if (!u.pathname.startsWith('/api/') || u.pathname.endsWith('/auth/demo-login')) return;
    if (res.request().method() !== 'GET' || res.status() >= 400) console.log('HTTP', label, res.request().method(), u.pathname, res.status()); });
  // 앱 주소 밖 요청(사진 presign·S3 올리기 등)도 남긴다. 서명이 든 주소가 있어 경로·쿼리는 api·ws 서버만, 나머지는 종류만.
  const kind = u => u.origin === new URL(BASE).origin ? null : /amazonaws\.com$/.test(u.hostname) ? 's3' : /cloudfront\.net$/.test(u.hostname) ? 'cdn' : /sslip\.io$/.test(u.hostname) ? u.hostname.split('.')[0] : 'other:' + u.hostname;
  const where = u => { const k = kind(u); return k === 'api' || k === 'ws' ? k + u.pathname : k; };
  p.on('response', res => { let u; try { u = new URL(res.url()); } catch { return; } if (!kind(u) || kind(u).startsWith('other') || kind(u) === 'cdn') return;
    const m = res.request().method(); if (m === 'GET' && res.status() < 400) return;
    console.log('NET', label, m, where(u), res.status()); });
  p.on('request', rq => { if (rq.method() === 'GET') return; let u; try { u = new URL(rq.url()); } catch { return; }
    if (u.pathname.endsWith('/auth/demo-login')) return; console.log('REQ', label, rq.method(), kind(u) ? where(u) : u.pathname); });
  // 카카오 지도 SDK·타일 응답(주소에 앱 키가 있어 호스트·경로만)
  p.on('response', res => { let u; try { u = new URL(res.url()); } catch { return; } if (!/kakao\.com$|daumcdn\.net$/.test(u.hostname)) return;
    if (/\/sdk\.js$|\/libs\//.test(u.pathname) || res.status() >= 400) console.log('KAKAO', label, res.status(), u.hostname + u.pathname); });
  p.on('requestfailed', rq => { let u; try { u = new URL(rq.url()); } catch { return; }
    console.log('NET FAIL', label, rq.method(), kind(u) ? where(u) : u.pathname, (rq.failure() || {}).errorText || ''); });
  p.on('console', m => { if (m.type() === 'error') console.log('CONSOLE', label, m.text().replace(/[?#][^\s'"]*/g, '?…').slice(0, 200)); });
  p.on('framenavigated', fr => { if (fr === p.mainFrame()) { try { console.log('NAV', label, new URL(fr.url()).pathname); } catch {} } });
  p.on('websocket', ws => ws.on('framereceived', ev => { const raw = String(ev.payload); if (raw.startsWith('44')) console.log('WS refused', label, raw.slice(0, 160)); }));
  p.setDefaultTimeout(20000);
  const goto0 = p.goto.bind(p);
  p.goto = async (url, o) => { for (let i = 0; ; i++) { try { return await goto0(url, o); } catch (e) { if (i >= 2 || !/ERR_ABORTED|interrupted by another navigation/i.test(String(e))) throw e; await sleep(700); } } };
  return p;
}

// 로그인만 시연 로그인 API(카카오 대신). 화면의 시연 시트(DemoLoginSheet)와 같은 저장 방식으로 토큰을 넣고 이동한다
async function demoLogin(p, account) {
  await p.goto(BASE + '/login', { waitUntil: 'domcontentloaded' });
  const r = await p.evaluate(async ({ secret, account }) => {
    const res = await fetch('/api/v1/auth/demo-login', { method: 'POST', credentials: 'include', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ secret, account }) });
    if (!res.ok) return { status: res.status };
    const j = await res.json();
    localStorage.setItem('auth-storage', JSON.stringify({ state: { accessToken: j.data.accessToken, username: null, userId: null, profile: { profileImageUrl: null, userName: null, bio: null, meetingCount: null } }, version: 1 }));
    return { status: res.status, signupRequired: !!j.data.signupRequired };
  }, { secret: SECRET, account });
  if (r.status !== 200) throw new Error('시연 로그인 응답 ' + r.status);
  await p.goto(BASE + (r.signupRequired ? '/onboarding' : '/'), { waitUntil: 'domcontentloaded' });
  return r;
}

const nextBtn = p => p.getByRole('button', { name: /^다음(\s|$)/ });
// 경로가 바뀌어도 다음 화면 조각을 받는 동안 앞 화면이 그대로 보인다(지연 로딩).
// 그때 "다음"을 누르면 앞 화면 버튼이 눌린다. 화면 제목이 바뀐 걸 보고 누른다.
const onScreen = (p, title) => p.getByRole('heading', { name: title }).first().waitFor({ timeout: 30000 });
async function onboard(p, name) {
  const step = (...a) => console.log('  가입', p.label, ...a);
  await p.waitForLoadState('networkidle', { timeout: 10000 }).catch(() => {});
  await p.waitForURL(u => /\/terms$/.test(new URL(u).pathname), { timeout: 5000 }).catch(() => {});
  if (/\/terms$/.test(new URL(p.url()).pathname)) {
    await p.getByText('모두 동의해요').click();
    await p.getByRole('button', { name: '동의하고 시작하기' }).click();
    await p.waitForURL(u => new URL(u).pathname === '/onboarding');
  }
  await onScreen(p, /프로필을 만들어/);
  step('프로필', safePath(p));
  await p.getByPlaceholder(/^이름을 입력해 ?주세요\.$/).fill(name);
  const chooser = p.waitForEvent('filechooser');
  await p.getByRole('button', { name: '앨범에서 사진 선택' }).click();
  await (await chooser).setFiles({ name: 'me.png', mimeType: 'image/png', buffer: makePng(240, 240, name.length) });
  await nextBtn(p).click(); await p.waitForURL(BASE + '/prefer-menu');
  await onScreen(p, /좋아하는 메뉴/);
  step('좋아하는 음식');
  await p.getByText('한식', { exact: true }).first().click();
  await nextBtn(p).click(); await p.waitForURL(BASE + '/allergic-menu');
  await onScreen(p, /알레르기나 못 먹는/);
  step('알레르기');
  await nextBtn(p).click();
  // 눌린 뒤 5초 동안 뜨는 안내 문구를 모은다(토스트는 3초 뒤 사라진다)
  const seen = new Set();
  for (let i = 0; i < 10 && new URL(p.url()).pathname === '/allergic-menu'; i++) {
    const live = await p.locator('[role=alert],[role=status],[aria-live]').evaluateAll(els => els.map(e => (e.innerText || '').replace(/\s+/g, ' ').trim()).filter(Boolean)).catch(() => []);
    live.forEach(t => seen.add(t.slice(0, 80))); await sleep(500);
  }
  if (seen.size) step('누른 뒤 안내', [...seen].join(' · '));
  await p.waitForURL(BASE + '/finish-register');
  step('가입 완료');
  await shot(p, 'onboard-finish-' + p.label);
  await p.getByText(/^(먼저 둘러볼게요|친구 추가하러 가기)$/).first().click();
  await p.waitForURL(u => new URL(u).pathname !== '/finish-register');
}

async function notiLabels(p) {
  await p.goto(BASE + '/noti'); await sleep(2500);
  return p.getByRole('button', { name: /,/ }).evaluateAll(bs => bs.map(b => b.getAttribute('aria-label') || '').filter(Boolean));
}
async function waitNoti(p, re, ms = 60000) {
  const end = Date.now() + ms; let labels = [];
  while (Date.now() < end) { labels = await notiLabels(p); if (labels.some(l => re.test(l))) return labels; await sleep(5000); }
  return null;
}
// 카카오 지도 SDK 를 다 받기 전에 검색하면 "지도를 불러오는 중이에요" 안내만 뜬다. 사람처럼 잠시 뒤 다시 검색한다.
async function searchPlace(p, q, ms = 30000) {
  const s = p.getByPlaceholder('장소 검색하기'); const list = p.getByRole('list', { name: '장소 검색 결과' });
  await s.fill(q);
  const end = Date.now() + ms;
  for (let i = 0; ; i++) {
    await s.press('Enter');
    if (await list.waitFor({ timeout: 4000 }).then(() => true, () => false)) { if (i) console.log('  장소 검색', p.label, q, (i + 1) + '번째에 결과'); return list; }
    if (Date.now() > end) {
      const k = await p.evaluate(() => ({ kakao: typeof window.kakao, maps: !!(window.kakao && window.kakao.maps), services: !!(window.kakao && window.kakao.maps && window.kakao.maps.services), sdk: [...document.scripts].filter(x => /dapi\.kakao\.com/.test(x.src)).length })).catch(() => null);
      throw new Error('장소 검색 결과 없음(' + q + ', ' + (i + 1) + '번 검색, 지도 SDK ' + JSON.stringify(k) + ')');
    }
    await s.fill(q);
  }
}
const stageBtn = p => p.getByRole('button', { name: STAGE_BTN });
async function ready(room, next) {
  for (const p of room) await stageBtn(p).click();
  for (const p of room) await p.waitForURL(new RegExp('/' + next + '/'), { timeout: 90000 });
}

// ---------- 시나리오 ----------
async function run() {
  if (!SECRET) throw new Error('DEMO_SECRET 없음');
  browser = await chromium.launch();
  console.log('BASE', BASE, 'chromium', browser.version());
  const [A, B, C] = await Promise.all(ACCOUNTS.map(a => newPage(a.name)));
  const all = [A, B, C];
  const nameOf = p => ACCOUNTS[all.indexOf(p)].name;

  // 1. 로그인·가입
  const signedUp = await T('P01', '시연 회원 3명 로그인 → 처음이면 약관·이름·사진·취향·알레르기 가입 화면', all, async ev => {
    for (const [i, p] of all.entries()) {
      const r = await demoLogin(p, ACCOUNTS[i].n);
      ev.note(p.label, r.signupRequired ? '새 가입' : '기존 회원');
      if (r.signupRequired) await onboard(p, ACCOUNTS[i].name);
      await p.goto(BASE + '/'); await p.getByRole('button', { name: '음식 사진 올리기' }).waitFor({ timeout: 20000 });
    }
    await ev.shot(A, 'home');
  });
  if (!signedUp) return;

  // 2. 친구 요청·수락(회원 검색 → 요청 → 받은 요청함에서 수락)
  const friended = await T('P02', '친구 찾기 → 친구 요청 → 받은 사람이 수락 → 양쪽 친구', [A, B, C], async ev => {
    // 시연 회원끼리는 서버가 처음부터 친구로 본다(FriendDirectory.exactFriendIds 의 시연 회원 규칙).
    // 그래서 요청·수락은 시연 회원끼리 시험할 수 없다. 둘 다 이미 친구면 친구 목록만 확인한다.
    let already = 0;
    for (const [to, page] of [[B, A], [C, A]]) {
      const who = nameOf(to);
      await page.goto(BASE + '/members/search');
      await page.getByPlaceholder(/^(닉네임|이름) 2자 이상$/).fill(who);
      const send = page.getByRole('button', { name: who + '님에게 친구 요청', exact: true });
      const friend = page.getByRole('listitem').filter({ hasText: who }).getByText('친구', { exact: true });
      // 요청 버튼이 있으면 보낸다. "친구" 글자는 같은 줄의 다른 칸에도 있을 수 있어 버튼이 끝내 없을 때만 이미 친구로 본다
      const canSend = await send.first().waitFor({ timeout: 15000 }).then(() => true, () => false);
      if (!canSend) {
        if (!(await friend.count())) throw new Error(who + ' 검색 결과에 친구 요청 버튼도 친구 표시도 없음'); ev.note(who, '이미 친구(앞 실행 데이터)'); console.log('  친구', page.label, '→', to.label, '요청 버튼 없음, 이미 친구로 봄'); already++; continue;
      }
      await send.first().click();
      await page.getByText('친구 요청을 보냈어요.').first().waitFor({ timeout: 10000 });
      await ev.shot(page, 'sent-' + to.label);
      // 받은 사람: 알림에 친구 요청 카드 → 받은 요청함에서 수락
      const labels = await waitNoti(to, /친구 요청이 왔어요/, 30000);
      ev.note(to.label, '친구 요청 알림', labels ? '있음' : '없음');
      await to.goto(BASE + '/friends/requests');
      await to.getByRole('button', { name: nameOf(page) + '님의 친구 요청 수락' }).first().click();
      await to.getByText(/친구가 됐어요|친구 요청을 수락했어요|친구예요/).first().waitFor({ timeout: 10000 }).catch(() => {});
      await ev.shot(to, 'accepted-' + to.label);
      expect(labels, to.label + ' 알림에 "친구 요청이 왔어요"', '없음');
    }
    if (already < 2) {
      const acc = await waitNoti(A, /친구가 됐어요/, 30000);
      ev.note('보낸 사람 알림 "친구가 됐어요"', acc ? '있음' : '없음'); await ev.shot(A, 'noti-friend');
      expect(acc, '보낸 사람 알림에 "친구가 됐어요"', '없음');
    } else { ev.note('시연 회원은 처음부터 서로 친구(설계). 요청·수락 흐름은 이 계정들로 시험 못 함'); console.log('  친구 요청·수락은 시연 회원끼리 시험 불가(처음부터 친구)'); }
    // 초대장 탭 친구 목록에 두 사람
    await A.goto(BASE + '/matching'); await A.getByText('초대장', { exact: true }).first().click();
    for (const to of [B, C]) await A.getByText(nameOf(to), { exact: true }).first().waitFor({ timeout: 10000 });
    await ev.shot(A, 'friend-list');
  });

  // 3. 사진 올리기 + 친구 태그 → 태그된 사람 수락, 좋아요·댓글 → 올린 사람 알림
  let postUrl = null;
  await T('P03', '식사 인증 올리기(사진·끼니·식당 검색·친구 태그)', [B], async ev => {
    if (!friended) skip('P02 친구 맺기 실패');
    await B.goto(BASE + '/');
    const chooser = B.waitForEvent('filechooser');
    await B.getByRole('button', { name: '음식 사진 올리기' }).click();
    { const mi = B.getByRole('menuitem', { name: '사진 보관함' }); if (await appears(mi, 2500)) await mi.click(); }
    await (await chooser).setFiles({ name: 'meal.png', mimeType: 'image/png', buffer: PNG });
    await B.waitForURL(BASE + '/upload');
    await B.getByRole('button', { name: '친구 태그하기' }).or(B.getByText('태그+', { exact: true })).first().click();
    await B.getByRole('list', { name: '태그할 친구' }).getByRole('button', { name: nameOf(A) }).click();
    await ev.shot(B, 'upload');
    await B.getByText('다음 단계로 넘어가기').click();
    const search = B.getByPlaceholder('음식점 이름을 검색해 주세요.'); await search.fill('강남역 김밥'); await search.press('Enter');
    const card = B.locator('button[aria-pressed].line-clamp-2');
    if (await appears(card, 15000)) { ev.note('식당 검색 결과', await card.count() + '개, 첫째', (await card.first().innerText()).trim()); await card.first().click();
      const label = B.locator('#article-restaurant-label'); if (await appears(label, 3000)) await label.fill(TAG + ' 김밥집'); }
    else { ev.note('식당 검색 결과 없음 → 식당 없이 올리기', await bodyText(B)); await B.getByText('식당 없이 올리기').click(); }
    await ev.shot(B, 'restaurant');
    await B.getByRole('button', { name: /^게시물 업로드 ?하기$/ }).click();
    await B.waitForURL(BASE + '/', { waitUntil: 'commit', timeout: 30000 });
    await sleep(2500); await ev.shot(B, 'feed');
  });
  await T('P04', '태그된 친구: 알림 "식사 인증에 태그됐어요" → 게시물에서 수락', [A], async ev => {
    const labels = await waitNoti(A, /식사 인증에 태그됐어요/, 45000);
    expect(labels, 'A 알림에 태그 카드', '없음');
    await A.getByRole('button', { name: /식사 인증에 태그됐어요/ }).first().click();
    await A.waitForURL(/\/post\/\d+/, { timeout: 15000 }); postUrl = A.url();
    const panel = A.getByRole('region', { name: '태그 요청' }).or(A.locator('section[aria-label="태그 요청"]'));
    await panel.first().waitFor({ timeout: 10000 }); await ev.shot(A, 'tag-request');
    await panel.first().getByRole('button', { name: '수락' }).click();
    await A.waitForFunction(() => !document.querySelector('section[aria-label="태그 요청"]'), null, { timeout: 10000 });
    await A.reload(); await sleep(2000);
    const still = await A.locator('section[aria-label="태그 요청"]').count();
    ev.note('수락 뒤 새로고침 태그 요청 카드', still); await ev.shot(A, 'tag-accepted');
    expect(still === 0, '수락 뒤 요청 카드 없음', still);
  });
  await T('P05', '좋아요·댓글 → 올린 사람 알림(좋아요를 받았어요, 새 댓글이 달렸어요)', [A, B], async ev => {
    if (!postUrl) skip('P04 게시물 주소 없음');
    await A.goto(postUrl);
    const like = A.getByRole('button', { name: /^좋아요 \d+개$/ }).first();
    await like.waitFor(); const before = await like.getAttribute('aria-label'); await like.click(); await sleep(1500);
    const after = await A.getByRole('button', { name: /^좋아요 \d+개$/ }).first().getAttribute('aria-label');
    ev.note('좋아요', before, '→', after);
    const input = A.getByRole('textbox', { name: /^(댓글|답글) 입력$/ });
    await input.fill(TAG + ' 맛있어 보여요'); await input.press('Enter');
    await A.getByText(TAG + ' 맛있어 보여요', { exact: true }).waitFor();
    await ev.shot(A, 'like-comment');
    const labels = await waitNoti(B, /새 댓글이 달렸어요/, 45000) || await notiLabels(B);
    ev.note('B 알림', JSON.stringify(labels.slice(0, 8))); await ev.shot(B, 'noti');
    expect(labels.some(l => /좋아요를 받았어요/.test(l)), 'B 알림에 좋아요', labels.slice(0, 6));
    expect(labels.some(l => /새 댓글이 달렸어요/.test(l)), 'B 알림에 댓글', labels.slice(0, 6));
  });

  // 4. 공개 밥약: A 공고 → B·C 참여 → 매칭 완료 알림 → 같은 대기실 → 조율 단계 → 확정 → 내 밥약
  const MSG = TAG + ' 운영 점검용 공고예요. 참여하지 말아 주세요';
  let posted = false, meetAt = '';
  await T('P06', '공고 올리기(메시지·가장 이른 시각·장소·인원 2)', [A], async ev => {
    await A.goto(BASE + '/matching'); await A.getByRole('button', { name: '공고 패널 열기' }).click();
    await A.getByPlaceholder(/친구들에게 전할 메시지/).fill(MSG);
    const g = A.getByRole('group', { name: '시간', exact: true });
    for (const n of ['오전 오후', '시', '분']) { const s = g.getByLabel(n, { exact: true }); const v = await s.evaluate(e => { const o = [...e.options].find(o => !o.disabled); return o ? o.value : null; }); if (v == null) skip('오늘 고를 수 있는 시각 없음'); await s.selectOption(v); }
    const vals = []; for (const n of ['오전 오후', '시', '분']) vals.push(await g.getByLabel(n, { exact: true }).inputValue());
    meetAt = vals.join(' '); ev.note('고른 시각', meetAt);
    await A.getByLabel('만날 장소').fill('강남역');
    await ev.shot(A, 'form');
    await A.getByRole('button', { name: /^(공고 등록하기|공고 업로드하기)$/ }).click();
    await A.getByText('나의 공고', { exact: true }).waitFor(); posted = true; await ev.shot(A, 'my-post');
  });
  const join = async (p, ev) => {
    await p.goto(BASE + '/matching');
    const card = p.locator('article, li, div').filter({ hasText: MSG }).filter({ has: p.getByRole('button', { name: '참여하기' }) }).last();
    if (!(await appears(card, 8000))) { await p.getByText(MSG).first().click(); await sleep(800); }
    await card.getByRole('button', { name: '참여하기' }).click();
    await p.getByText(/참여했어요[.!]|참여하기가 완료되었습니다/).first().waitFor({ timeout: 15000 });
    await ev.shot(p, 'joined-' + p.label);
  };
  let roomUrl = null;
  await T('P07', '다른 두 사람 참여 → 인원이 차면 세 사람 알림에서 같은 대기실', all, async ev => {
    if (!posted) skip('P06 실패');
    await join(B, ev);
    const j = await waitNoti(A, /내 공고에 새 참여자가 있어요/, 30000); ev.note('작성자 새 참여자 알림', j ? '있음' : '없음');
    await join(C, ev);
    let id = null;
    for (const p of all) {
      const labels = await waitNoti(p, /밥약 매칭이 완료됐어요|공고 대기실 입장/, 45000);
      expect(labels, p.label + ' 매칭 완료 알림', '없음');
      await p.getByRole('button', { name: /밥약 매칭이 완료됐어요|공고 대기실 입장/ }).first().click();
      await p.waitForURL(/announcement\/waiting\/\d+$/); const r = new URL(p.url()).pathname.split('/').pop();
      expect(!id || id === r, '같은 방', r + ' vs ' + id); id = r;
    }
    roomUrl = id; ev.note('방', id);
    await A.getByText('모집 완료', { exact: false }).first().waitFor(); await ev.shot(A, 'waiting');
    expect(j, '작성자 알림에 새 참여자', '없음');
  });
  let stage = roomUrl ? 'waiting' : null;
  await T('P08', '대기실 채팅: 세 화면이 서로의 메시지를 1번씩 받음', all, async ev => {
    if (!stage) skip('대기실 없음');
    for (const p of all) { await stageBtn(p).waitFor(); await p.getByRole('button', { name: '채팅 열기' }).click(); await p.getByPlaceholder('메시지를 입력해 주세요.').waitFor(); }
    const texts = all.map(p => TAG + ' ' + p.label + ' 안녕하세요');
    for (const [i, p] of all.entries()) { const inp = p.getByPlaceholder('메시지를 입력해 주세요.'); await inp.fill(texts[i]); await inp.press('Enter'); }
    await sleep(3000);
    const bad = []; for (const p of all) for (const t of texts) { const n = await p.getByText(t, { exact: true }).count(); if (n !== 1) bad.push(p.label + ':' + t + '=' + n); }
    for (const p of all) await ev.shot(p, 'chat-' + p.label);
    for (const p of all) await p.getByRole('button', { name: '채팅창 닫기' }).click().catch(() => {});
    expect(!bad.length, '각 화면에 3개 메시지 1번씩', bad);
  });
  await T('P09', '준비 완료 → 장소 단계, 장소 검색으로 후보 추가(카카오 실제 검색)', all, async ev => {
    if (!stage) skip('대기실 없음');
    await ready(all, 'location'); stage = 'location';
    for (const [p, q] of [[A, '강남역'], [B, '역삼역']]) {
      const list = await searchPlace(p, q);
      ev.note(p.label, q, '검색 결과', await list.getByRole('button').count() + '개');
      // 가까운 순이라 첫 결과가 검색어와 다른 곳일 수 있다. 검색어가 그대로 든 결과를 고른다
      // (앞 두 글자만 보면 강남역의 지번 주소 '역삼동'이 '역삼'에 걸려 강남역을 또 누른다)
      const hit = list.getByRole('button').filter({ hasText: q });
      if (!(await hit.count())) {
        const top = (await list.getByRole('button').allInnerTexts()).slice(0, 5).map(t => t.split('\n')[0].trim());
        throw new Error(q + ' 이(가) 든 검색 결과 없음(앞 5개: ' + top.join(', ') + ')');
      }
      await hit.first().click(); await sleep(1500);
    }
    await sleep(1500); await ev.shot(C, 'candidates');
    const t = await bodyText(C); ev.note('C 화면', t.slice(0, 160));
    // '역삼'만 보면 강남역 지번 주소(역삼동)에도 걸린다. 역 이름 그대로 본다
    expect(/강남역/.test(t) && /역삼역/.test(t), 'C 화면에 두 후보(강남역·역삼역)', t.slice(0, 160));
  });
  await T('P10', '장소 투표 → 메뉴 빼기 → 메뉴 투표 → 식당 투표 → 확정(세 화면 같은 결과)', all, async ev => {
    if (stage !== 'location') skip('장소 단계 실패');
    await ready(all, 'location-vote');
    for (const p of all) await p.locator('div.cursor-pointer').filter({ hasText: /강남/ }).first().click();
    await sleep(1000); await ev.shot(A, 'location-vote');
    await ready(all, 'exclude-menu'); await ev.shot(A, 'exclude');
    await ready(all, 'menu'); await sleep(1500);
    const menu = A.getByText('초밥', { exact: true });
    const pick = (await menu.count()) ? '초밥' : null; ev.note('메뉴', pick || '첫 후보');
    for (const p of all) { if (pick) await p.getByText(pick, { exact: true }).first().click(); else await p.locator('[aria-pressed]').first().click(); }
    await sleep(800); await ev.shot(A, 'menu');
    await ready(all, 'restaurant');
    const card = A.locator('button[aria-pressed].line-clamp-2');
    const have = await appears(card, 30000);
    ev.note('식당 후보', have ? await card.count() + '개' : '없음: ' + (await bodyText(A)).slice(0, 120)); await ev.shot(A, 'restaurant');
    expect(have, '만남 장소 2km 안 식당 목록(카카오 실제 검색)', '없음');
    const first = (await card.first().innerText()).trim(); ev.note('고른 식당', first);
    for (const p of all) await p.locator('button[aria-pressed].line-clamp-2').filter({ hasText: first }).first().click();
    await ready(all, 'finish');
    for (const p of all) await p.getByText(/약속이 확정되었어요|밥약이 확정됐어요/).first().waitFor({ timeout: 20000 });
    await ev.shot(A, 'finish'); stage = 'finish';
  });
  await T('P11', '완료 → 내 밥약에서 확인하기 → 세 사람 내 밥약에 같은 약속', all, async ev => {
    if (stage !== 'finish') skip('확정 실패');
    for (const p of all) { await p.getByText('내 밥약에서 확인하기').click(); await p.waitForURL(BASE + '/meeting'); await sleep(2000); await ev.shot(p, 'meeting-' + p.label); }
    const texts = []; for (const p of all) texts.push(await bodyText(p));
    ev.note('A 내 밥약', texts[0].slice(0, 160));
    expect(texts.every(t => /강남/.test(t)), '세 사람 내 밥약에 강남 약속', texts.map(t => t.slice(0, 60)));
    const conf = await waitNoti(B, /(식사 약속|밥약)이 확정됐어요/, 30000); ev.note('B 확정 알림', conf ? '있음' : '없음');
    expect(conf, '참여자 알림에 "밥약이 확정됐어요"', '없음');
  });
  await T('P12', '약속 전 알림: 1시간 안 약속 → "곧 밥약이 있어요"(1분 주기 스케줄러)', all, async ev => {
    if (stage !== 'finish') skip('확정 실패');
    ev.note('공고 시각', meetAt);
    const got = [];
    for (const p of all) { const l = await waitNoti(p, /곧 (식사 약속|밥약)이 있어요/, p === A ? 180000 : 30000); got.push(!!l); if (l) await ev.shot(p, 'reminder-' + p.label); }
    ev.note('받은 사람', JSON.stringify(got));
    expect(got.every(Boolean), '세 사람 모두 "곧 밥약이 있어요"', got);
  });

  // 5. 초대: A → B 초대장, B 수락 → 두 사람 초대 대기실 → 날짜·시간·장소·메뉴·식당 → 확정
  let invRoom = false, invId = null, invDone = false;
  await T('P13', '초대장 보내기 → 받은 사람 알림·읽기 → 수락 → 두 사람 같은 초대 대기실', [A, B], async ev => {
    if (!friended) skip('P02 친구 맺기 실패');
    await A.goto(BASE + '/matching'); await A.getByText('초대장', { exact: true }).first().click();
    const s = A.getByPlaceholder('친구 검색하기'); await s.fill(nameOf(B)); await s.press('Enter');
    // 초대장 링크는 아이콘만 있고 이름은 aria-label("QA서연에게 초대장 보내기")에 있다
    await A.getByRole('link', { name: new RegExp(nameOf(B) + '.*초대장 보내기') }).first().click();
    await A.waitForURL(/send-invitation/);
    { const d = A.getByRole('button', { name: /^초대장 디자인 \d+(로 바꾸기)?$/ }); if (await appears(d, 5000)) await d.first().click(); }
    await A.getByText('메시지 문구 수정하기').click(); const inp = A.locator('input[type=text]').last(); await inp.fill(TAG + ' 밥 먹을래요?'); await inp.press('Enter');
    await ev.shot(A, 'invite-card');
    await A.getByRole('button', { name: '초대장 보내기' }).click(); await A.getByText(/초대장을 보냈어요/).waitFor();
    const arrived = await waitNoti(B, /식사 초대가 도착했어요|초대(장)?가? 도착/, 45000);
    expect(arrived, 'B 알림에 초대 도착', '없음');
    await B.goto(BASE + '/matching'); await B.getByText('초대장', { exact: true }).first().click();
    await B.locator('a[href^="/read-invitation/"]').first().click(); await B.waitForURL(/read-invitation/);
    await B.getByText(TAG + ' 밥 먹을래요?').waitFor({ timeout: 10000 }); await ev.shot(B, 'read-invitation');
    await B.getByRole('button', { name: '수락하기' }).click();
    await B.waitForURL(u => !/read-invitation/.test(String(u)), { timeout: 15000 });
    let id = null;
    for (const p of [A, B]) {
      const l = await waitNoti(p, /초대 대기실 입장|초대를 수락했어요|초대 대기실에 들어왔어요|약속 조율이 시작됐어요/, 45000);
      expect(l, p.label + ' 초대 대기실 알림', '없음');
      await p.getByRole('button', { name: /초대 대기실 입장|초대를 수락했어요.*대기실|초대 대기실에 들어왔어요/ }).first().click();
      await p.waitForURL(/invitation\/waiting\/\d+$/); const r = new URL(p.url()).pathname.split('/').pop();
      expect(!id || r === id, '같은 방', r); id = r;
    }
    invRoom = true; invId = id; await ev.shot(A, 'invite-waiting');
  });
  await T('P14', '초대방: 날짜(공통 1일) → 시간 드래그 → 장소 검색 → 투표 → 메뉴 → 식당 → 확정', [A, B], async ev => {
    if (!invRoom) skip('초대 대기실 실패');
    const pair = [A, B];
    await ready(pair, 'date');
    for (const p of pair) { await p.locator('button[data-day]:not([disabled])').first().waitFor({ timeout: 10000 }); if (await p.locator('button[data-day]:not([disabled])').count() < 3) await p.getByRole('button', { name: /Next Month|다음 달/ }).click(); }
    const en = A.locator('button[data-day]:not([disabled])'); const d1 = (await en.nth((await en.count()) - 1).innerText()).trim();
    for (const p of pair) await p.locator('button[data-day]:not([disabled])').filter({ hasText: new RegExp('^' + d1 + '$') }).last().click();
    ev.note('고른 날', d1);
    await ready(pair, 'time');
    for (const p of pair) {
      const slots = p.locator('div.grid:not([aria-hidden="true"]) > div.h-24'); const s0 = slots.nth(8), s1 = slots.nth(11);
      await s0.scrollIntoViewIfNeeded(); const a = await s0.boundingBox(), b = await s1.boundingBox();
      await p.mouse.move(a.x + a.width / 2, a.y + a.height / 2); await p.mouse.down(); await p.mouse.move(b.x + b.width / 2, b.y + b.height / 2, { steps: 12 }); await p.mouse.up();
    }
    await sleep(800); await ev.shot(A, 'time');
    await ready(pair, 'location');
    await (await searchPlace(A, '강남역')).getByRole('button').first().click(); await sleep(1500);
    await ready(pair, 'location-vote');
    for (const p of pair) await p.locator('div.cursor-pointer').filter({ hasText: /강남/ }).first().click();
    await ready(pair, 'exclude-menu'); await ready(pair, 'menu'); await sleep(1500);
    const pick = (await A.getByText('초밥', { exact: true }).count()) ? '초밥' : null;
    for (const p of pair) { if (pick) await p.getByText(pick, { exact: true }).first().click(); else await p.locator('[aria-pressed]').first().click(); }
    await ready(pair, 'restaurant');
    const card = A.locator('button[aria-pressed].line-clamp-2'); await card.first().waitFor({ timeout: 30000 });
    const first = (await card.first().innerText()).trim(); ev.note('식당', first);
    for (const p of pair) await p.locator('button[aria-pressed].line-clamp-2').filter({ hasText: first }).first().click();
    await ready(pair, 'finish');
    for (const p of pair) await p.getByText(/약속이 확정되었어요|밥약이 확정됐어요/).first().waitFor({ timeout: 20000 });
    await ev.shot(A, 'invite-finish');
    for (const p of pair) { await p.goto(BASE + '/meeting'); await sleep(2000); }
    const t = await bodyText(B); ev.note('B 내 밥약', t.slice(0, 160)); await ev.shot(B, 'invite-meeting');
    invDone = true;
  });

  // 6. 더 넓은 기능: AI 인식·추천, 글 고치기·신고·차단·삭제, 알림 설정, 공고 참여 취소·공고 취소, 밥약 빠지기·취소
  const dlg = p => p.getByRole('dialog').last();
  const morePost = (p, mine) => p.getByRole('button', { name: mine ? '내 밥 인증 더보기' : nameOf(B) + '님 밥 인증 더보기' }).first();
  const toast = (p, re, ms = 10000) => appears(p.getByText(re), ms);
  async function unblockAll(p, who) {
    await p.goto(BASE + '/settings/blocks');
    const b = p.getByRole('button', { name: who + '님 차단 해제' });
    if (!(await appears(b, 10000))) { console.log('  차단 정리:', who, '해제 버튼 없음(이미 풀렸거나 차단 안 됨)'); return; }
    await b.first().click(); await dlg(p).getByRole('button', { name: '차단 해제', exact: true }).click();
    await b.first().waitFor({ state: 'detached', timeout: 15000 });
  }

  await T('P16', 'AI 음식 인식: 올린 사람 글 상세에 사진으로 찾은 메뉴 카드 → 후보 고르기', [B], async ev => {
    if (!postUrl) skip('P04 게시물 주소 없음');
    await B.goto(postUrl);
    const card = B.locator('section[aria-labelledby]').filter({ has: B.getByRole('heading', { name: /메뉴|사진을 확인/ }) }).first();
    await card.waitFor({ timeout: 20000 });
    const h = card.getByRole('heading').first();
    let title = '';
    for (let i = 0; i < 30; i++) { title = (await h.innerText()).trim(); if (!/찾고 있어요/.test(title)) break; await sleep(3000); }
    // 후보 버튼은 3열 칸 안에만 있다('다 아니에요'·'기록하지 않을게요'도 aria-pressed 라 따로 센다)
    const cands = card.locator('div.grid button[aria-pressed]');
    const n = await cands.count();
    ev.note('카드 제목', title, '후보', n + '개'); await ev.shot(B, 'meal-suggestion');
    expect(!/찾고 있어요|오래 걸려요|사진을 확인하지 못했어요|아직 기록하지 않았어요/.test(title), '인식이 끝남(후보 또는 직접 고르기)', title);
    if (!n) {
      // 시험 사진은 직접 만든 그림이라 후보가 없을 수 있다. 그때는 사람처럼 메뉴 이름으로 찾아 고른다
      // 후보가 없으면 찾기 칸이 처음부터 열려 있다. 닫혀 있을 때만 연다
      const search = card.getByPlaceholder('예: 된장찌개, ㄷㅈㅉㄱ');
      if (!(await appears(search, 3000))) await card.getByRole('button', { name: /^(찾는 메뉴가 없어요|직접 고르기)$/ }).click();
      await card.getByPlaceholder('예: 된장찌개, ㄷㅈㅉㄱ').fill('김밥');
      await card.getByRole('list', { name: '찾은 메뉴' }).getByRole('button').first().click();
      await B.getByRole('heading', { name: /기록했어요|기록한 메뉴/ }).first().waitFor({ timeout: 15000 });
      ev.note('직접 고른 뒤', (await B.getByRole('heading', { name: /기록했어요|기록한 메뉴/ }).first().innerText()).trim());
    } else {
      await cands.first().click();
      await B.getByRole('heading', { name: /기록했어요|기록한 메뉴/ }).first().waitFor({ timeout: 15000 });
      ev.note('고른 뒤', (await B.getByRole('heading', { name: /기록했어요|기록한 메뉴/ }).first().innerText()).trim());
    }
  });

  await T('P17', 'AI 메뉴 추천: 추천 목록 → 다시 추천 → 고르기 → 이 메뉴 파는 주변 식당', [A], async ev => {
    await A.goto(BASE + '/recommend'); // /recommend/menus 는 '메뉴 직접 고르기'
    const pickBtns = A.getByRole('button', { name: / 이걸로 할래요$/ });
    await pickBtns.first().waitFor({ timeout: 45000 });
    const names = async () => (await pickBtns.evaluateAll(bs => bs.map(b => b.getAttribute('aria-label') || ''))).map(s => s.replace(/ 이걸로 할래요$/, ''));
    const first = await names(); ev.note('첫 추천', first.join(', '));
    const again = A.getByRole('button', { name: '다시 추천받기' });
    if (await appears(again, 3000)) { await again.click(); await sleep(4000); const second = await names(); ev.note('다시 추천', second.join(', ')); }
    else ev.note('다시 추천 버튼 없음');
    await ev.shot(A, 'reco');
    const label = (await names())[0];
    await pickBtns.first().click();
    await A.getByText(/\(으\)로 골랐어요\./).first().waitFor({ timeout: 15000 });
    await A.getByRole('link', { name: '이 메뉴 파는 주변 식당 찾기' }).click();
    await A.waitForURL(/\/recommend\/places/, { timeout: 15000 });
    const list = A.getByRole('list', { name: new RegExp("'.+' 파는 식당") }).or(A.getByRole('region', { name: new RegExp("'.+' 파는 식당") }));
    const ok = await appears(list, 30000);
    const t = await bodyText(A); ev.note('고른 메뉴', label, '| 주변 식당 화면', t.slice(0, 140)); await ev.shot(A, 'nearby');
    expect(ok || /카카오맵에서/.test(t), '주변 식당 목록 또는 카카오맵 더 찾기', t.slice(0, 140));
  });

  await T('P18', '내 글 고치기: ⋯ → 수정하기 → 식당 이름 바꿔 저장 → 상세에 반영', [B], async ev => {
    if (!postUrl) skip('P04 게시물 주소 없음');
    await B.goto(postUrl);
    await morePost(B, true).click(); await B.getByRole('menuitem', { name: '수정하기' }).click();
    await B.waitForURL(/\/post\/\d+\/edit/); await onScreen(B, /끼니/);
    const label = B.locator('#edit-restaurant-label');
    const meal = B.getByRole('button', { name: /^식사 시간 .+, 눌러서 바꾸기$/ });
    let changed = '';
    if (await appears(label, 5000)) { changed = TAG + ' 김밥집 고침'; await label.fill(changed); }
    else if (await meal.isEnabled()) { await meal.click(); changed = (await meal.getAttribute('aria-label')).replace(/^식사 시간 (.+), 눌러서 바꾸기$/, '$1'); }
    else skip('식당이 없고 끼니도 바꿀 수 없는 글');
    ev.note('바꾼 값', changed); await ev.shot(B, 'edit');
    await B.getByRole('button', { name: '고친 내용 저장' }).click();
    await B.waitForURL(u => /\/post\/\d+$/.test(new URL(u).pathname), { timeout: 20000 });
    await B.reload(); await sleep(2500);
    const t = await bodyText(B); await ev.shot(B, 'edited');
    expect(t.includes(changed), '상세에 바꾼 값(' + changed + ')', t.slice(0, 160));
  });

  await T('P19', '남의 글 신고: ⋯ → 신고하기 → 사유 고르고 보내기 → 내 신고 내역', [C], async ev => {
    if (!postUrl) skip('P04 게시물 주소 없음');
    await C.goto(postUrl);
    const more = morePost(C, false); await more.waitFor({ timeout: 15000 }); await more.click();
    const items = await C.getByRole('menuitem').allInnerTexts(); ev.note('메뉴', items.join(' / '));
    expect(!items.some(s => /수정하기|삭제하기/.test(s)), '남의 글 메뉴에 수정·삭제 없음', items);
    await C.getByRole('menuitem', { name: '신고하기' }).click();
    const d = dlg(C); await d.waitFor();
    // 기타는 글 칸이 필수라 [테스트] 표시가 늘 붙는다. 스팸 등 실제 사유로 쌓이지 않게 한다
    await d.getByText('기타(직접 입력)', { exact: true }).click();
    await d.getByPlaceholder('어떤 점이 문제인지 알려 주세요.').fill(TAG + ' 운영 점검용 신고예요. 처리하지 말아 주세요');
    await ev.shot(C, 'report');
    await d.getByRole('button', { name: '신고하기', exact: true }).click();
    await d.waitFor({ state: 'hidden', timeout: 15000 });
    await C.goto(BASE + '/settings/reports');
    const list = C.getByRole('list', { name: '내 신고 내역' });
    const ok = await appears(list.getByRole('listitem'), 15000);
    const t = await bodyText(C); ev.note('내 신고 내역', t.slice(0, 140)); await ev.shot(C, 'my-reports');
    expect(ok, '내 신고 내역에 1건 이상', t.slice(0, 140));
  });

  await T('P20', '차단·해제: 남의 글 ⋯ → 차단하기 → 차단한 회원 목록 → 해제', [C], async ev => {
    if (!postUrl) skip('P04 게시물 주소 없음');
    const who = nameOf(B); let blocked = false;
    try {
    await C.goto(postUrl);
    await morePost(C, false).click(); await C.getByRole('menuitem', { name: who + '님 차단하기' }).click();
    blocked = true;
    await dlg(C).getByRole('button', { name: '차단하기', exact: true }).click();
    const done = await toast(C, who + '님을 차단했어요.'); ev.note('차단 안내', done ? '있음' : '없음');
    await C.goto(BASE + '/settings/blocks');
    const unblock = C.getByRole('button', { name: who + '님 차단 해제' });
    await unblock.waitFor({ timeout: 15000 }); await ev.shot(C, 'blocked');
    await unblock.click(); await dlg(C).getByRole('button', { name: '차단 해제', exact: true }).click();
    await unblock.waitFor({ state: 'detached', timeout: 15000 });
    await C.reload(); await sleep(2000);
    const left = await C.getByRole('button', { name: who + '님 차단 해제' }).count();
    await ev.shot(C, 'unblocked'); if (left === 0) blocked = false;
    expect(left === 0, '해제 뒤 목록에서 빠짐', left);
    } finally {
      // 중간에 실패해도 차단을 남기지 않는다
      if (blocked) await unblockAll(C, who).catch(e => console.log('  차단 정리 실패', String(e).slice(0, 120)));
    }
  });

  await T('P21', '알림 설정: 묶음 스위치 바꾸기 → 새로고침해도 유지 → 되돌리기', [C], async ev => {
    await C.goto(BASE + '/settings/notifications');
    const sw = C.getByRole('switch', { name: '동네 소식' });
    await sw.waitFor({ timeout: 20000 });
    if (await sw.isDisabled()) skip('푸시 알림이 꺼져 있어 묶음 스위치가 막힘');
    const before = await sw.getAttribute('aria-checked');
    const saved = C.waitForResponse(r => /\/notifications\/settings$/.test(new URL(r.url()).pathname) && r.request().method() === 'PATCH', { timeout: 15000 });
    saved.catch(() => {}); // 클릭이 실패해도 처리 안 된 거절로 실행이 죽지 않게
    let res, after;
    try {
      await sw.click(); res = await saved; ev.note('저장 응답', res.status());
      await C.reload(); await sw.waitFor({ timeout: 20000 });
      after = await sw.getAttribute('aria-checked'); ev.note('동네 소식', before, '→', after); await ev.shot(C, 'noti-settings');
    } finally {
      // 처음 값으로 되돌린다(실패해도)
      await C.goto(BASE + '/settings/notifications').catch(() => {});
      const now = await sw.getAttribute('aria-checked', { timeout: 20000 }).catch(() => null);
      if (now && now !== before) { const back = C.waitForResponse(r => /\/notifications\/settings$/.test(new URL(r.url()).pathname) && r.request().method() === 'PATCH', { timeout: 15000 }); back.catch(() => {}); await sw.click().catch(() => {}); await back.catch(() => {}); }
    }
    expect(res.ok() && after !== before, '새로고침 뒤에도 바뀐 값', after);
  });

  await T('P22', '공고 참여 취소·공고 취소: C 공고 → A 참여 후 참여 취소 → B 참여 → C 공고 취소 → B 알림', [A, B, C], async ev => {
    const msg = TAG + ' 취소 점검용 공고예요(' + (process.env.GITHUB_RUN_ID || 'local') + '-' + (process.env.GITHUB_RUN_ATTEMPT || '1') + '). 참여하지 말아 주세요';
    let open0 = false, cancelled = false;
    // 내 공고 시트(나의 공고 + 이번 문구)의 ⋯ → 취소하기 → 공고 취소하기
    const cancelMine = async () => {
      await C.goto(BASE + '/matching'); await C.getByRole('button', { name: '공고 패널 열기' }).click();
      await C.getByText('나의 공고', { exact: true }).waitFor();
      const sheet = C.locator('div').filter({ has: C.getByText('나의 공고', { exact: true }) }).filter({ hasText: msg }).filter({ has: C.getByRole('button', { name: '더보기', exact: true }) }).last();
      await sheet.getByRole('button', { name: '더보기', exact: true }).first().click(); await C.getByRole('menuitem', { name: '취소하기' }).click();
      await dlg(C).getByRole('button', { name: '공고 취소하기', exact: true }).click();
      await dlg(C).waitFor({ state: 'hidden', timeout: 15000 }).catch(() => {});
      cancelled = true;
    };
    try {
    await C.goto(BASE + '/matching'); await C.getByRole('button', { name: '공고 패널 열기' }).click();
    await C.getByPlaceholder(/친구들에게 전할 메시지/).fill(msg);
    const g = C.getByRole('group', { name: '시간', exact: true });
    for (const n of ['오전 오후', '시', '분']) { const s = g.getByLabel(n, { exact: true }); const v = await s.evaluate(e => { const o = [...e.options].filter(o => !o.disabled); return o.length ? o[o.length - 1].value : null; }); if (v == null) skip('오늘 고를 수 있는 시각 없음'); await s.selectOption(v); }
    await C.getByLabel('만날 장소').fill('역삼역');
    open0 = true; // 제출을 누른 순간부터 정리 대상(대기가 시간 초과돼도 finally 에서 취소)
    await C.getByRole('button', { name: /^(공고 등록하기|공고 업로드하기)$/ }).click();
    await C.getByText('나의 공고', { exact: true }).waitFor();
    const cardOf = p => p.locator('article, li, div').filter({ hasText: msg }).filter({ has: p.getByRole('button', { name: /참여하기|참여 취소하기/ }) }).last();
    const open = async p => { await p.goto(BASE + '/matching'); if (!(await appears(cardOf(p), 8000))) { await p.getByText(msg).first().click(); await sleep(800); } };
    // 참여하면 '참여했어요!' 창이 떠 카드를 가린다. 닫기를 누른다
    const closeJoined = async p => { const x = dlg(p).getByRole('button', { name: '닫기', exact: true }); if (await appears(x, 5000)) { await x.click(); await dlg(p).waitFor({ state: 'hidden', timeout: 5000 }).catch(() => {}); } };
    await open(A); await cardOf(A).getByRole('button', { name: '참여하기' }).click();
    await A.getByText(/참여했어요/).first().waitFor({ timeout: 15000 }); await closeJoined(A);
    await cardOf(A).getByRole('button', { name: '참여 취소하기' }).click();
    await A.getByText('참여를 취소했어요.').first().waitFor({ timeout: 15000 }); await ev.shot(A, 'withdrawn');
    await open(B); await cardOf(B).getByRole('button', { name: '참여하기' }).click();
    await B.getByText(/참여했어요/).first().waitFor({ timeout: 15000 });
    await cancelMine(); await ev.shot(C, 'cancelled');
    const l = await waitNoti(B, /참여한 공고가 취소됐어요/, 45000); ev.note('B 취소 알림', l ? '있음' : '없음');
    expect(l, 'B 알림에 "참여한 공고가 취소됐어요"', '없음');
    } finally {
      // 실패해도 공개 공고를 열어 두지 않는다
      if (open0 && !cancelled) await cancelMine().catch(e => console.log('  공고 정리 실패', String(e).slice(0, 120)));
    }
  });

  // 이번 실행에서 만든 밥약만 연다. 공고 밥약 번호는 대기실 번호(공고 번호), 초대 밥약은 초대 번호. 상세 주소는 ?detail=종류:번호
  async function openMeeting(p, key) {
    await p.goto(BASE + '/meeting?detail=' + encodeURIComponent(key)); await sleep(2500);
    // 목록에 그 밥약이 없으면 상세가 열리지 않는다(목록으로 버튼이 없다). 그때는 아무것도 누르지 않는다
    if (!(await appears(p.getByRole('button', { name: '밥약 목록으로' }), 10000))) throw new Error(key + ' 밥약 상세가 열리지 않음');
    return key;
  }
  await T('P23', '밥약에서 빠지기: 확정된 공고 밥약 → C 빠지기 → A 알림', [A, C], async ev => {
    if (stage !== 'finish' || !roomUrl) skip('공고 밥약 확정 실패');
    const key = await openMeeting(C, 'ANNOUNCEMENT:' + roomUrl); ev.note('상세', key);
    await C.getByRole('button', { name: '밥약에서 빠지기', exact: true }).click();
    await dlg(C).getByRole('button', { name: '밥약에서 빠지기', exact: true }).click();
    await C.waitForURL(u => !/detail=/.test(String(u)), { timeout: 15000 }).catch(() => {}); await ev.shot(C, 'left');
    const l = await waitNoti(A, /참가자가 밥약에서 빠졌어요/, 45000); ev.note('A 알림', l ? '있음' : '없음');
    expect(l, 'A 알림에 "참가자가 밥약에서 빠졌어요"', '없음');
  });
  await T('P24', '밥약 취소: 확정된 초대 밥약 → B 취소 → A 알림·목록에 취소됨', [A, B], async ev => {
    if (!invDone || !invId) skip('P14 초대 밥약 확정 실패');
    const key = await openMeeting(B, 'INVITATION:' + invId); ev.note('상세', key);
    await B.getByRole('button', { name: '밥약 취소하기', exact: true }).click();
    await dlg(B).getByRole('button', { name: '밥약 취소하기', exact: true }).click();
    await sleep(2000); await ev.shot(B, 'cancelled');
    const l = await waitNoti(A, /밥약이 취소됐어요/, 45000); ev.note('A 알림', l ? '있음' : '없음');
    expect(l, 'A 알림에 "밥약이 취소됐어요"', '없음');
  });

  await T('P25', '내 글 삭제: ⋯ → 삭제하기 → 확인 → 글 주소가 더 열리지 않음', [B], async ev => {
    if (!postUrl) skip('P04 게시물 주소 없음');
    await B.goto(postUrl);
    await morePost(B, true).click(); await B.getByRole('menuitem', { name: '삭제하기' }).click();
    await dlg(B).getByRole('button', { name: '삭제하기', exact: true }).click();
    await B.waitForURL(u => !/\/post\/\d+$/.test(new URL(u).pathname), { timeout: 15000 }).catch(() => {});
    await sleep(1500); await B.goto(postUrl); await sleep(3000);
    const still = await morePost(B, true).count(); const t = await bodyText(B);
    ev.note('삭제 뒤 글 주소', t.slice(0, 120)); await ev.shot(B, 'deleted');
    expect(still === 0, '삭제한 글의 더보기 메뉴가 없음', t.slice(0, 120));
  });

  // 7. 마지막: 세 사람 알림 화면 기록
  await T('P15', '알림 화면: 이 흐름에서 생긴 알림 카드(받은 사람 화면)', all, async ev => {
    for (const p of all) { const l = await notiLabels(p); ev.note(p.label, JSON.stringify(l.slice(0, 14))); await ev.shot(p, 'noti-final-' + p.label); }
  });
}

run().catch(e => { console.error('SUITE ERROR', String(e && e.stack || e).slice(0, 1500)); results.push({ id: 'SUITE', title: '시험 도구 오류', status: 'FAIL', reason: String(e && e.message || e).slice(0, 300) }); process.exitCode = 1; })
  .finally(async () => {
    save();
    const s = { PASS: 0, FAIL: 0, SKIP: 0 }; for (const r of results) s[r.status]++;
    console.log('SUMMARY', JSON.stringify(s));
    if (s.FAIL) process.exitCode = 1;
    await browser?.close().catch(() => {});
  });
