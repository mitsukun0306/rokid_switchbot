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
async function loadPage({ token = 'tok', secret = 'sec' } = {}) {
  const dir = mkdtempSync(join(tmpdir(), 'glassbot-aiui-'));
  cpSync(AIUI, dir, { recursive: true });
  const ink = readFileSync(join(dir, 'pages/index/index.ink'), 'utf8');
  const js = ink.match(/<script setup>([\s\S]*?)<\/script>/)[1]
    .replace("import wx from 'wx';", 'const wx = globalThis.__wx;');
  writeFileSync(join(dir, 'pages/index/page.mjs'), js);
  writeFileSync(join(dir, 'config.js'),
    `export const config = { switchbotToken: '${token}', switchbotSecret: '${secret}', aliases: {}, ttsEnabled: true, speechLang: 'ja-JP' };`);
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
  globalThis.__wx = { speech: { playTTS: (t) => spoken.push(t) } };
  globalThis.fetch = async (url, init) => {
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
  return { calls, spoken, rec: () => lastRec };
}

const key = (page, code) => {
  let prevented = false;
  page.lastTap = 0; // テストではタップ間隔の重複防止を無効化
  page.onKeyUp({ code, preventDefault: () => { prevented = true; } });
  return prevented;
};
const tick = () => new Promise((r) => setImmediate(r));
const strip = (label) => label.replace(/^(> |   )/, '');
const selected = (page) => strip(page.data.rows.find((r) => r.rowCls.includes('row-on'))?.label || '');
const texts = (page) => page.data.msgs.map((m) => m.text);

test('shows setup message when token is missing', async () => {
  installFakes();
  const page = await loadPage({ token: '', secret: '' });
  page.onLoad();
  assert.equal(page.data.mode, 'setup');
});

test('touchpad: browse list, open device menu, run action, go back', async () => {
  const fx = installFakes();
  const page = await loadPage();
  page.onLoad();
  await tick(); await tick();
  assert.equal(page.data.mode, 'list');
  assert.deepEqual(page.data.rows.map((r) => strip(r.label)), ['音声で話す', 'おやすみ', 'リビング照明', 'エアコン']);
  assert.ok(page.data.rows[0].label.startsWith('> ')); // 文字でも選択中が分かる
  assert.equal(selected(page), '音声で話す');

  assert.equal(key(page, 'ArrowDown'), true);
  key(page, 'ArrowDown');
  assert.equal(selected(page), 'リビング照明');

  key(page, 'GlobalHook'); // 機器を選ぶ → 操作メニュー
  assert.equal(page.data.mode, 'actions');
  assert.equal(page.data.title, 'リビング照明');
  assert.equal(selected(page), 'ON');

  key(page, 'ArrowDown');
  key(page, 'GlobalHook'); // OFF を実行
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
  key(page, 'GlobalHook');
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
  key(page, 'GlobalHook'); // 「音声で話す」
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
  key(page, 'GlobalHook');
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
  page.onKeyUp({ code: 'Enter', preventDefault() {} }); // 直後の Enter は無視される
  assert.equal(page.data.mode, 'actions');
  assert.equal(selected(page), 'ON'); // 二重タップで ON が実行されていない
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

  // keyup だけ届く
  page.onKeyUp(ev({ code: 'ArrowDown' }));
  assert.equal(selected(page), 'リビング照明');

  // keydown だけ届く
  page.onKeyDown(ev({ code: 'ArrowUp' }));
  assert.equal(selected(page), 'おやすみ');
  page.lastMove = null;

  // Android のキー番号（DPAD_DOWN=20）や左右キーでも動く
  page.onKeyUp(ev({ keyCode: 20 }));
  assert.equal(selected(page), 'リビング照明');
  page.onKeyUp(ev({ code: 'ArrowRight' }));
  assert.equal(selected(page), 'エアコン');
  page.onKeyUp(ev({ key: 'ArrowLeft' }));
  assert.equal(selected(page), 'リビング照明');

  // 受け取ったキーが画面下に出る
  assert.match(page.data.keyInfo, /ArrowLeft/);
  page.onUnload();
});
