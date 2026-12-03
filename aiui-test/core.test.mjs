// AIUI 版コアのテスト（Node で実行: node --test aiui-test/）
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHmac, randomBytes } from 'node:crypto';
import {
  sign, sha256, utf8, parse, target, actionsFor, sortForMenu, SwitchBotClient, Executor, A, handleUtterance,
} from '../aiui/lib/core.js';

const T = [
  target('L1', 'リビング照明', 'LIGHT', 'PHYSICAL', 'Ceiling Light'),
  target('L2', '寝室ライト', 'LIGHT', 'PHYSICAL', 'Color Bulb'),
  target('A1', 'エアコン', 'AIR_CONDITIONER', 'INFRARED', 'Air Conditioner'),
  target('C1', 'リビングカーテン', 'CURTAIN', 'PHYSICAL', 'Curtain3'),
  target('K1', '玄関', 'LOCK', 'PHYSICAL', 'Smart Lock Pro'),
  target('S1', 'おやすみ', 'SCENE', 'SCENE', 'Scene'),
];
const ok = (text) => {
  const r = parse(text, T);
  assert.equal(r.ok, true, `parse failed: ${text} -> ${JSON.stringify(r)}`);
  return r;
};

test('signature matches Python/Kotlin reference', () => {
  assert.equal(sign('tok', 'sec', '1700000000000', 'abc'), 'EbpDdMwP/0yzP+eoJF/QvsF/QYkSSstGBlOa51/DHzU=');
});

test('sha256 / hmac agree with node:crypto on random and multibyte input', () => {
  for (let i = 0; i < 200; i++) {
    const key = randomBytes(i % 90).toString('hex');
    const msg = randomBytes(i * 3).toString('base64') + 'リビング照明🌙';
    const want = createHmac('sha256', key).update(msg, 'utf8').digest('base64');
    assert.equal(sign('', key, '', msg), want);
  }
  assert.equal(Buffer.from(sha256(utf8(''))).toString('hex'), 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');
});

test('light on/off and brightness', () => {
  assert.deepEqual([ok('リビング照明つけて').target.id, ok('リビング照明つけて').action], ['L1', A.on()]);
  assert.deepEqual(ok('寝室ライト消して').action, A.off());
  assert.deepEqual(ok('寝室ライト30%').action, A.brightness(30));
  assert.deepEqual(ok('寝室ライトの明るさ５０').action, A.brightness(50));
});

test('air conditioner', () => {
  assert.deepEqual(ok('エアコン冷房25度').action, A.climate(25, 'COOL'));
  assert.deepEqual(ok('暖房つけて').action, A.climate(null, 'HEAT'));
  assert.deepEqual(ok('エアコン消して').action, A.off());
});

test('longest name, lock, scene, ambiguity', () => {
  assert.equal(ok('リビングカーテン開けて').target.id, 'C1');
  assert.deepEqual(ok('玄関ロックして').action, A.lock());
  assert.deepEqual(ok('玄関を開けて').action, A.unlock());
  assert.deepEqual(ok('おやすみ').action, A.run());
  assert.equal(parse('電気つけて', T).reason, 'ambiguous');
  assert.equal(parse('こんにちは', T).reason, 'noTarget');
  assert.equal(parse('リビング照明', T).reason, 'noAction');
});

test('menu never offers unlock; scenes first; sensors hidden', () => {
  assert.ok(actionsFor(T[4]).every((i) => i.action.type !== 'unlock'));
  const sorted = sortForMenu([T[1], T[5], target('H', 'ハブ', 'SENSOR', 'INFRARED', 'Hub Mini'), T[0]]);
  assert.deepEqual(sorted.map((t) => t.name), ['おやすみ', 'リビング照明', '寝室ライト']);
});

test('executor sends signed requests with expected bodies', async () => {
  const calls = [];
  const fakeFetch = async (url, init) => {
    for (const h of ['Authorization', 'sign', 't', 'nonce']) assert.ok(init.headers[h], h);
    calls.push(`${init.method} ${url.split('v1.1')[1]} ${init.body || ''}`);
    return { status: 200, text: async () => '{"statusCode":100,"body":{},"message":"success"}' };
  };
  const ex = new Executor(new SwitchBotClient({ token: 't', secret: 's', fetch: fakeFetch }));
  assert.equal((await ex.execute(T[2], A.climate(25, 'COOL'))).success, true);
  assert.equal((await ex.execute(T[2], A.climate(27, null))).success, true);
  assert.equal((await ex.execute(T[5], A.run())).success, true);
  assert.equal((await ex.execute(T[4], A.unlock())).success, false);
  assert.deepEqual(calls, [
    'POST /devices/A1/commands {"command":"setAll","parameter":"25,2,1,on","commandType":"command"}',
    'POST /devices/A1/commands {"command":"setAll","parameter":"27,2,1,on","commandType":"command"}',
    'POST /scenes/S1/execute ',
  ]);
});

test('API errors become readable feedback', async () => {
  const fakeFetch = async () => ({ status: 200, text: async () => '{"statusCode":161,"body":{},"message":"offline"}' });
  const ex = new Executor(new SwitchBotClient({ token: 't', secret: 's', fetch: fakeFetch }));
  const fb = await handleUtterance('リビング照明つけて', T, ex);
  assert.equal(fb.success, false);
  assert.equal(fb.speech, '機器がオフラインです');
});

test('loadTargets maps devices, remotes and scenes', async () => {
  const bodies = {
    '/devices': { deviceList: [{ deviceId: 'd1', deviceName: '寝室ライト', deviceType: 'Color Bulb' }], infraredRemoteList: [{ deviceId: 'r1', deviceName: 'エアコン', remoteType: 'DIY Air Conditioner' }] },
    '/scenes': [{ sceneId: 's1', sceneName: 'おやすみ' }],
  };
  const fakeFetch = async (url) => ({ status: 200, text: async () => JSON.stringify({ statusCode: 100, body: bodies[url.split('v1.1')[1]] }) });
  const ts = await new SwitchBotClient({ token: 't', secret: 's', fetch: fakeFetch }).loadTargets();
  assert.deepEqual(ts.map((t) => [t.name, t.kind, t.source]), [
    ['寝室ライト', 'LIGHT', 'PHYSICAL'], ['エアコン', 'AIR_CONDITIONER', 'INFRARED'], ['おやすみ', 'SCENE', 'SCENE'],
  ]);
});

test('network errors and timeouts are retried; API errors are not', async () => {
  let n = 0;
  const retries = [];
  const flaky = async () => {
    n++;
    if (n < 3) throw new Error('socket closed');
    return { status: 200, text: async () => '{"statusCode":100,"body":{"deviceList":[]}}' };
  };
  const c = new SwitchBotClient({ token: 't', secret: 's', fetch: flaky, retryDelayMs: 0, onRetry: (a, m) => retries.push(`${a}/${m}`) });
  await c.getDevices();
  assert.equal(n, 3);
  assert.deepEqual(retries, ['1/3', '2/3']);

  let m = 0;
  const apiErr = async () => { m++; return { status: 200, text: async () => '{"statusCode":161,"message":"offline"}' }; };
  await assert.rejects(new SwitchBotClient({ token: 't', secret: 's', fetch: apiErr, retryDelayMs: 0 }).getDevices(), /オフライン/);
  assert.equal(m, 1);

  const hang = () => new Promise(() => {});
  const slow = new SwitchBotClient({ token: 't', secret: 's', fetch: hang, retryDelayMs: 0, retries: 1, timeoutMs: 20 });
  await assert.rejects(slow.getDevices(), /タイムアウト/);
});
