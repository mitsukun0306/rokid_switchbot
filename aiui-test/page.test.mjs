// AIUI ページ（pages/index/index.ink）のロジックを Node 上で動かすテスト。
// タッチパッド操作（ArrowUp/Down, GlobalHook, Backspace）と音声認識をシミュレートする。
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, cpSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const AIUI = join(dirname(fileURLToPath(import.meta.url)), '..', 'aiui');

/** .ink の <script setup> を取り出し、wx をスタブにした一時コピーを作ってページ定義を読み込む。 */
async function loadPage({ token = 'tok', secret = 'sec', idle = 10 } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'glassbot-aiui-'));
  cpSync(AIUI, dir, { recursive: true });
  const ink = readFileSync(join(dir, 'pages/index/index.ink'), 'utf8');
  const js = ink.match(/<script setup>([\s\S]*?)<\/script>/)[1]
    .replace("import wx from 'wx';", 'const wx = globalThis.__wx;');
  writeFileSync(join(dir, 'pages/index/page.mjs'), js);
  writeFileSync(join(dir, 'config.js'),
    `export const config = { switchbotToken: '${token}', switchbotSecret: '${secret}', aliases: {}, ttsEnabled: true, speechLang: 'ja-JP', idleExitSeconds: ${idle} };`);
  const mod = await import(pathToFileURL(join(dir, 'pages/index/page.mjs')).href + '?' + Math.random());
  rmSync(dir, { recursive: true, force: true });
  // AIUI のページインスタンス相当: data + setData
  const page = Object.create(mod.default);
  page.data = JSON.parse(JSON.stringify(mod.default.data));
  page.setData = function (patch) { Object.assign(this.data, patch); };
  return page;
}

function installFakes() {
  const calls = [];
  const spoken = [];
  const store = {};
  const exits = [];
  globalThis.__wx = {
    speech: { playTTS: (t) => spoken.push(t) },
    exitMiniProgram: () => { exits.push(Date.now()); },
    getStorageSync: (k) => store[k],
    setStorageSync: (k, v) => { store[k] = JSON.parse(JSON.stringify(v)); },
  };
  let failNext = 0;
  globalThis.fetch = async (url, init) => {
    if (failNext > 0) { failNext--; throw new Error('timeout'); }
    const path = url.split('v1.1')[1];
    calls.push(`${init.method} ${path} ${init.body || ''}`);
    const bodies = {
      '/devices': {
        deviceList: [{ deviceId: 'L1', deviceName: 'リビング照明', deviceType: 'Ceiling Light' }],
        infraredRemoteList: [{ deviceId: 'A1', deviceName: 'エアコン', remoteType: 'Air Conditioner' }],
      },
      '/scenes': [{ sceneId: 'S1', sceneName: 'おやすみ' }],
    };
    return { status: 200, text: async () => JSON.stringify({ statusCode: 100, body: bodies[path] || {} }) };
  };
  let lastRec = null;
  globalThis.SpeechRecognition = class {
    constructor() { lastRec = this; }
    start() {}
    stop() { this.onend && this.onend(); }
    abort() { this.onend && this.onend(); }
    say(text) { this.onresult({ resultIndex: 0, results: [[{ transcript: text }]] }); }
  };
  return { calls, spoken, store, exits, rec: () => lastRec, failNext: (n) => { failNext = n; }, offline: () => { failNext = 1e9; } };
}

const key = (page, code) => {
  let prevented = false;
  page.lastTap = 0; // テストではタップ間隔の重複防止を無効化
  page.lastSwipeAt = 0; // テストではスワイプの待ち時間を無効化
  page.lastSwipeEventAt = 0;
  page.onKeyUp({ code, preventDefault: () => { prevented = true; } });
  return prevented;
};
/** 時間が経ったことにする（スワイプの待ち時間をリセット）。 */
const later = (page) => { page.lastSwipeAt = 0; page.lastSwipeEventAt = 0; };
const tick = () => new Promise((r) => setImmediate(r));
const settle = async () => { for (let i = 0; i < 10; i++) await tick(); };
/** 条件が満たされるまで待つ（再試行の setTimeout を含む非同期処理用）。 */
const waitFor = async (fn, ms = 2000) => {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (fn()) return;
    await new Promise((r) => setTimeout(r, 5));
  }
  assert.fail('waitFor timed out');
};
/** 2回タップ（決定） */
const choose = (page) => { key(page, 'GlobalHook'); key(page, 'GlobalHook'); };
const strip = (label) => label.replace(/^(> |   )/, '');
const selected = (page) => strip(page.data.rows.find((r) => r.rowCls.includes('row-on'))?.label || '');
const texts = (page) => page.data.msgs.map((m) => m.text);

test('shows setup message when token is missing', async () => {
  installFakes();
  const page = await loadPage({ token: '', secret: '' });
  page.onLoad();
  assert.equal(page.data.mode, 'setup');
  page.onUnload();
});

test('touchpad: browse list, open device menu, run action, go back', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  assert.equal(page.data.mode, 'list');
  assert.deepEqual(page.data.rows.map((r) => strip(r.label)), ['音声で話す', 'おやすみ', 'リビング照明', 'エアコン', '終了']);
  assert.ok(page.data.rows[0].label.startsWith('> ')); // 文字でも選択中が分かる
  assert.equal(selected(page), '音声で話す');

  assert.equal(key(page, 'ArrowDown'), true);
  key(page, 'ArrowDown');
  assert.equal(selected(page), 'リビング照明');

  key(page, 'GlobalHook'); // 1回目は予約だけ
  assert.equal(page.data.mode, 'list');
  assert.equal(page.data.footer, 'もう一度タップで決定');
  key(page, 'GlobalHook'); // 2回目で決定 → 操作メニュー
  assert.equal(page.data.mode, 'actions');
  assert.equal(page.data.title, 'リビング照明');
  assert.equal(selected(page), 'ON');

  key(page, 'ArrowDown');
  choose(page); // OFF を実行
  await tick(); await tick();
  assert.equal(page.data.mode, 'message');
  assert.deepEqual(texts(page), ['リビング照明', 'OFF']);
  assert.ok(fx.calls.includes('POST /devices/L1/commands {"command":"turnOff","parameter":"default","commandType":"command"}'));

  assert.equal(key(page, 'Backspace'), true); // 一覧へ戻る（アプリは閉じない）
  assert.equal(page.data.mode, 'list');
  assert.equal(selected(page), 'リビング照明'); // 元の位置に戻る
  page.onUnload();
});

test('scene runs immediately; Backspace on list falls through to host', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  key(page, 'ArrowDown'); // おやすみ
  choose(page);
  await tick(); await tick();
  assert.deepEqual(texts(page), ['おやすみ', '実行しました']);
  assert.ok(fx.calls.includes('POST /scenes/S1/execute '));
  page.showList();
  assert.equal(key(page, 'Backspace'), false); // 一覧では既定動作（アプリを閉じる）に任せる
  page.onUnload();
});

test('voice: tap to start, speak, tap to send', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  choose(page); // 「音声で話す」
  assert.equal(page.data.mode, 'listening');
  fx.rec().say('エアコン冷房25度');
  assert.ok(texts(page).includes('「エアコン冷房25度」'));
  key(page, 'GlobalHook'); // 話し終えてタップ
  await tick(); await tick();
  assert.deepEqual(texts(page), ['エアコン', '冷房 25℃']);
  assert.ok(fx.calls.includes('POST /devices/A1/commands {"command":"setAll","parameter":"25,2,1,on","commandType":"command"}'));
  page.onUnload();
});

test('voice: double tap cancels without sending', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  const before = fx.calls.length;
  choose(page);
  fx.rec().say('リビング照明つけて');
  assert.equal(key(page, 'Backspace'), true);
  await tick();
  assert.equal(page.data.mode, 'list');
  assert.equal(fx.calls.length, before);
  page.onUnload();
});

test('a single tap delivered as both GlobalHook and Enter acts once', async () => {
  installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  key(page, 'ArrowDown'); key(page, 'ArrowDown'); // リビング照明
  page.lastTap = 0;
  page.onKeyUp({ code: 'GlobalHook', preventDefault() {} });
  page.onKeyUp({ code: 'Enter', preventDefault() {} }); // 直後の Enter は同じタップとして無視される
  assert.equal(page.data.mode, 'list'); // 予約だけで、まだ決定していない
  assert.equal(page.data.footer, 'もう一度タップで決定');
  page.onUnload();
});

test('swipe works whether it arrives as keydown, keyup, or both, and with other key codes', async () => {
  installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  const ev = (o) => ({ preventDefault() {}, ...o });

  // keydown と keyup の両方が届いても1回だけ動く
  page.onKeyDown(ev({ code: 'ArrowDown' }));
  page.onKeyUp(ev({ code: 'ArrowDown' }));
  assert.equal(selected(page), 'おやすみ');
  later(page);

  // keyup だけ届く
  page.onKeyUp(ev({ code: 'ArrowDown' }));
  assert.equal(selected(page), 'リビング照明');
  later(page);

  // keydown だけ届く
  page.onKeyDown(ev({ code: 'ArrowUp' }));
  assert.equal(selected(page), 'おやすみ');
  later(page);

  // Android のキー番号（DPAD_DOWN=20）や左右キーでも動く
  page.onKeyUp(ev({ keyCode: 20 }));
  assert.equal(selected(page), 'リビング照明');
  later(page);
  page.onKeyUp(ev({ code: 'ArrowRight' }));
  assert.equal(selected(page), 'エアコン');
  later(page);
  page.onKeyUp(ev({ key: 'ArrowLeft' }));
  assert.equal(selected(page), 'リビング照明');

  // 受け取ったキーが画面下に出る
  assert.match(page.data.keyInfo, /ArrowLeft/);
  page.onUnload();
});

test('double tap: single tap never acts; pending tap expires and is cleared by a swipe', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await settle();
  key(page, 'ArrowDown'); // おやすみ（シーン）
  key(page, 'GlobalHook');
  await settle();
  assert.equal(fx.calls.filter((c) => c.includes('/scenes/S1/execute')).length, 0); // 1回では実行しない

  page.armed.at -= 3000; // 2秒経過
  key(page, 'GlobalHook'); // 期限切れなので、これは新しい1回目
  await settle();
  assert.equal(fx.calls.filter((c) => c.includes('/scenes/S1/execute')).length, 0);

  key(page, 'ArrowDown'); // スワイプで予約は解除
  key(page, 'ArrowUp');
  key(page, 'GlobalHook');
  await settle();
  assert.equal(fx.calls.filter((c) => c.includes('/scenes/S1/execute')).length, 0);
  key(page, 'GlobalHook'); // 2回目で実行
  await settle();
  assert.equal(fx.calls.filter((c) => c.includes('/scenes/S1/execute')).length, 1);
  page.onUnload();
});

test('a quick double tap that the glasses report as Backspace confirms instead of exiting', async () => {
  installFakes();
  const page = await loadPage();
  page.onLoad();
  await settle();
  key(page, 'ArrowDown'); key(page, 'ArrowDown'); // リビング照明
  page.onKeyUp({ code: 'GlobalHook', preventDefault() {} });
  let prevented = false;
  page.onKeyUp({ code: 'Backspace', preventDefault() { prevented = true; } });
  assert.equal(prevented, true);
  assert.equal(page.data.mode, 'actions');
  page.onUnload();
});

test('device menu has a 戻る item', async () => {
  installFakes();
  const page = await loadPage();
  page.onLoad();
  await settle();
  key(page, 'ArrowDown'); key(page, 'ArrowDown'); // リビング照明
  choose(page);
  assert.equal(page.data.mode, 'actions');
  key(page, 'ArrowUp'); // 先頭から上へ → 最後の「戻る」
  assert.equal(selected(page), '戻る');
  choose(page);
  assert.equal(page.data.mode, 'list');
  assert.equal(selected(page), 'リビング照明');
  page.onUnload();
});

test('first launch: a timed-out first request is retried automatically', async () => {
  const fx = installFakes();
  fx.failNext(2); // 最初の2回は通信失敗（初回の接続準備を想定）
  const page = await loadPage();
  page.onLoad();
  page.client.retryDelayMs = 0;
  await waitFor(() => page.data.mode === 'list');
  assert.ok(page.data.rows.length > 1);
  page.onUnload();
});

test('later launches show the saved list immediately even when offline', async () => {
  const fx = installFakes();
  let page = await loadPage();
  page.onLoad();
  await settle();
  page.onUnload();
  assert.ok(Array.isArray(fx.store.glassbot_targets_v1)); // 一覧が保存された

  fx.offline();
  page = await loadPage();
  page.onLoad();
  page.client.retryDelayMs = 0;
  assert.equal(page.data.mode, 'list'); // 通信を待たずに表示
  assert.deepEqual(page.data.rows.map((r) => strip(r.label)), ['音声で話す', 'おやすみ', 'リビング照明', 'エアコン', '終了']);
  await waitFor(() => /前回の一覧/.test(page.data.note));
  page.onUnload();
});

test('the 終了 item closes the app with a double tap', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await settle();
  key(page, 'ArrowUp'); // 先頭から上へ → 最後の「終了」
  assert.equal(selected(page), '終了');
  key(page, 'GlobalHook');
  assert.equal(fx.exits.length, 0); // 1回では閉じない
  key(page, 'GlobalHook');
  assert.equal(fx.exits.length, 1);
  page.onUnload();
});

test('closes automatically after the idle time, with a countdown; any key resets it', async () => {
  const fx = installFakes();
  const page = await loadPage({ idle: 1.5 });
  page.onLoad();
  await settle();
  await waitFor(() => /秒後に終了/.test(page.data.countdown));
  key(page, 'ArrowDown'); // 操作で継続
  assert.equal(page.data.countdown, '');
  assert.equal(fx.exits.length, 0);
  await waitFor(() => fx.exits.length === 1, 3000);
  page.onUnload();
});

test('does not close while sending a command', async () => {
  const fx = installFakes();
  const page = await loadPage({ idle: 0.6 });
  page.onLoad();
  await settle();
  let release;
  globalThis.fetch = () => new Promise((r) => { release = () => r({ status: 200, text: async () => '{"statusCode":100,"body":{}}' }); });
  key(page, 'ArrowDown'); // おやすみ
  choose(page);
  await new Promise((r) => setTimeout(r, 1200)); // 無操作時間を超えても
  assert.equal(fx.exits.length, 0); // 送信中は閉じない
  release();
  await waitFor(() => fx.exits.length === 1, 3000); // 終わってから無操作で閉じる
  page.onUnload();
});

test('idle exit can be turned off', async () => {
  const fx = installFakes();
  const page = await loadPage({ idle: 0 });
  page.onLoad();
  await settle();
  await new Promise((r) => setTimeout(r, 700));
  assert.equal(fx.exits.length, 0);
  page.onUnload();
});

test('one swipe moves only one item, even when the glasses send a burst of signals', async () => {
  installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  const ev = (o) => ({ preventDefault() {}, ...o });
  const start = selected(page);
  for (let i = 0; i < 12; i++) { page.onKeyDown(ev({ code: 'ArrowDown' })); page.onKeyUp(ev({ code: 'ArrowDown' })); }
  assert.equal(selected(page), 'おやすみ');
  assert.notEqual(start, 'おやすみ');
  page.onUnload();
});

test('after a move, the next swipe waits for the cooldown (1 s by default)', async () => {
  installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  const ev = (o) => ({ preventDefault() {}, ...o });
  page.onKeyUp(ev({ code: 'ArrowDown' }));
  assert.equal(selected(page), 'おやすみ');

  // 0.5 秒後の別のスワイプ（信号の間隔は 0.3 秒以上）→ まだ待ち時間中なので動かない
  page.lastSwipeAt = Date.now() - 500;
  page.lastSwipeEventAt = Date.now() - 500;
  page.onKeyUp(ev({ code: 'ArrowDown' }));
  assert.equal(selected(page), 'おやすみ');

  // 1 秒以上経てば動く
  page.lastSwipeAt = Date.now() - 1100;
  page.lastSwipeEventAt = Date.now() - 1100;
  page.onKeyUp(ev({ code: 'ArrowDown' }));
  assert.equal(selected(page), 'リビング照明');
  page.onUnload();
});
