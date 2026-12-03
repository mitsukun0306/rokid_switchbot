/**
 * GlassBot コア（AIUI / QuickJS 用）。
 * Kotlin 版 core/ の移植: SwitchBot API v1.1 クライアント、日本語コマンド解析、メニュー定義、実行。
 * グラスの実行環境に依存しないよう、SHA-256 / HMAC / Base64 も自前で実装している。
 */

// ---------------- SHA-256 / HMAC-SHA256 / Base64 ----------------

const K = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
];

function rotr(x, n) {
  return (x >>> n) | (x << (32 - n));
}

export function utf8(str) {
  const out = [];
  for (let i = 0; i < str.length; i++) {
    let c = str.charCodeAt(i);
    if (c >= 0xd800 && c <= 0xdbff && i + 1 < str.length) {
      const d = str.charCodeAt(i + 1);
      if (d >= 0xdc00 && d <= 0xdfff) {
        c = 0x10000 + ((c - 0xd800) << 10) + (d - 0xdc00);
        i++;
      }
    }
    if (c < 0x80) out.push(c);
    else if (c < 0x800) out.push(0xc0 | (c >> 6), 0x80 | (c & 63));
    else if (c < 0x10000) out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
    else out.push(0xf0 | (c >> 18), 0x80 | ((c >> 12) & 63), 0x80 | ((c >> 6) & 63), 0x80 | (c & 63));
  }
  return new Uint8Array(out);
}

export function sha256(bytes) {
  const len = bytes.length;
  const padded = (((len + 9) + 63) >> 6) << 6;
  const m = new Uint8Array(padded);
  m.set(bytes);
  m[len] = 0x80;
  const dv = new DataView(m.buffer);
  const bits = len * 8;
  dv.setUint32(padded - 8, Math.floor(bits / 0x100000000));
  dv.setUint32(padded - 4, bits >>> 0);

  const H = [0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19];
  const w = new Uint32Array(64);
  for (let off = 0; off < padded; off += 64) {
    for (let t = 0; t < 16; t++) w[t] = dv.getUint32(off + t * 4);
    for (let t = 16; t < 64; t++) {
      const s0 = rotr(w[t - 15], 7) ^ rotr(w[t - 15], 18) ^ (w[t - 15] >>> 3);
      const s1 = rotr(w[t - 2], 17) ^ rotr(w[t - 2], 19) ^ (w[t - 2] >>> 10);
      w[t] = (w[t - 16] + s0 + w[t - 7] + s1) >>> 0;
    }
    let a = H[0], b = H[1], c = H[2], d = H[3], e = H[4], f = H[5], g = H[6], h = H[7];
    for (let t = 0; t < 64; t++) {
      const S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
      const ch = (e & f) ^ (~e & g);
      const t1 = (h + S1 + ch + K[t] + w[t]) >>> 0;
      const S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
      const maj = (a & b) ^ (a & c) ^ (b & c);
      const t2 = (S0 + maj) >>> 0;
      h = g; g = f; f = e; e = (d + t1) >>> 0;
      d = c; c = b; b = a; a = (t1 + t2) >>> 0;
    }
    H[0] = (H[0] + a) >>> 0; H[1] = (H[1] + b) >>> 0; H[2] = (H[2] + c) >>> 0; H[3] = (H[3] + d) >>> 0;
    H[4] = (H[4] + e) >>> 0; H[5] = (H[5] + f) >>> 0; H[6] = (H[6] + g) >>> 0; H[7] = (H[7] + h) >>> 0;
  }
  const out = new Uint8Array(32);
  const odv = new DataView(out.buffer);
  for (let i = 0; i < 8; i++) odv.setUint32(i * 4, H[i]);
  return out;
}

function concat(a, b) {
  const out = new Uint8Array(a.length + b.length);
  out.set(a);
  out.set(b, a.length);
  return out;
}

export function hmacSha256(key, message) {
  let k = key.length > 64 ? sha256(key) : key;
  const block = new Uint8Array(64);
  block.set(k);
  const ipad = new Uint8Array(64);
  const opad = new Uint8Array(64);
  for (let i = 0; i < 64; i++) {
    ipad[i] = block[i] ^ 0x36;
    opad[i] = block[i] ^ 0x5c;
  }
  return sha256(concat(opad, sha256(concat(ipad, message))));
}

const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

export function base64(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const a = bytes[i], b = bytes[i + 1], c = bytes[i + 2];
    const n = (a << 16) | ((b || 0) << 8) | (c || 0);
    out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63];
    out += i + 1 < bytes.length ? B64[(n >> 6) & 63] : '=';
    out += i + 2 < bytes.length ? B64[n & 63] : '=';
  }
  return out;
}

/** SwitchBot API v1.1 の署名: Base64(HMAC-SHA256(secret, token + t + nonce)) */
export function sign(token, secret, t, nonce) {
  return base64(hmacSha256(utf8(secret), utf8(token + t + nonce)));
}

function makeNonce() {
  try {
    if (typeof crypto !== 'undefined' && crypto.randomUUID) return crypto.randomUUID();
  } catch (e) {
    // fall through
  }
  let s = '';
  for (let i = 0; i < 32; i++) s += Math.floor(Math.random() * 16).toString(16);
  return s;
}

// ---------------- SwitchBot クライアント ----------------

export class SwitchBotError extends Error {
  constructor(message, statusCode) {
    super(message);
    this.statusCode = statusCode;
  }
}

export function describeStatus(code, message) {
  switch (code) {
    case 151: return 'この機器はその操作に未対応です';
    case 152: return '機器が見つかりません';
    case 160: return 'このコマンドには未対応です';
    case 161: return '機器がオフラインです';
    case 171: return 'ハブがオフラインです';
    case 190: return '機器の内部エラーです';
    default: return 'SwitchBotエラー ' + code + ': ' + (message || '');
  }
}

export class SwitchBotClient {
  constructor(opts) {
    this.token = String(opts.token || '').trim();
    this.secret = String(opts.secret || '').trim();
    this.baseUrl = opts.baseUrl || 'https://api.switch-bot.com/v1.1';
    this.fetch = opts.fetch || ((url, init) => fetch(url, init));
    this.now = opts.now || (() => Date.now());
    this.nonce = opts.nonce || makeNonce;
    // グラスはスマホ経由の Bluetooth 回線で通信するため、初回は接続準備で遅れやすい。
    // 通信エラー/タイムアウトのときだけ、間隔を空けて再試行する（API のエラー応答は再試行しない）。
    this.timeoutMs = opts.timeoutMs || 15000;
    this.retries = opts.retries === undefined ? 3 : opts.retries;
    this.retryDelayMs = opts.retryDelayMs === undefined ? 1000 : opts.retryDelayMs;
    this.onRetry = opts.onRetry || null;
    this.sleep = opts.sleep || ((ms) => new Promise((r) => setTimeout(r, ms)));
  }

  /** fetch に自前のタイムアウトを付ける。 */
  fetchWithTimeout(url, init) {
    let timer = null;
    const timeout = new Promise((_, reject) => {
      timer = setTimeout(() => reject(new Error('タイムアウト')), this.timeoutMs);
    });
    return Promise.race([this.fetch(url, init), timeout]).then(
      (res) => { clearTimeout(timer); return res; },
      (err) => { clearTimeout(timer); throw err; },
    );
  }

  headers() {
    const t = String(this.now());
    const nonce = this.nonce();
    return {
      Authorization: this.token,
      sign: sign(this.token, this.secret, t, nonce),
      t: t,
      nonce: nonce,
      'Content-Type': 'application/json; charset=utf8',
    };
  }

  async request(method, path, body) {
    let lastError = null;
    for (let attempt = 0; attempt <= this.retries; attempt++) {
      if (attempt > 0) {
        if (this.onRetry) this.onRetry(attempt, this.retries, lastError);
        await this.sleep(this.retryDelayMs * attempt);
      }
      try {
        return await this.requestOnce(method, path, body);
      } catch (e) {
        if (e instanceof SwitchBotError) throw e; // サーバーが答えたエラーは再試行しても同じ
        lastError = e;
      }
    }
    const msg = (lastError && lastError.message) || '通信エラー';
    throw new Error(msg === 'タイムアウト' ? '通信がタイムアウトしました' : '通信エラー: ' + msg);
  }

  async requestOnce(method, path, body) {
    // 署名の時刻とノンスは試行ごとに作り直す
    const init = { method: method, headers: this.headers() };
    if (body !== undefined) init.body = JSON.stringify(body);
    const res = await this.fetchWithTimeout(this.baseUrl + path, init);
    if (res.status === 401) throw new SwitchBotError('認証エラー: トークンを確認', 401);
    if (res.status === 429) throw new SwitchBotError('API上限(1日1万回)に達しました', 429);
    const text = await res.text();
    if (res.status < 200 || res.status > 299) throw new SwitchBotError('HTTP ' + res.status, res.status);
    let json;
    try {
      json = JSON.parse(text);
    } catch (e) {
      throw new SwitchBotError('応答を読めません', res.status);
    }
    if (json.statusCode !== 100) throw new SwitchBotError(describeStatus(json.statusCode, json.message), json.statusCode);
    return json.body || {};
  }

  getDevices() { return this.request('GET', '/devices'); }
  getStatus(id) { return this.request('GET', '/devices/' + id + '/status'); }
  sendCommand(id, cmd) {
    return this.request('POST', '/devices/' + id + '/commands', {
      command: cmd.command,
      parameter: cmd.parameter === undefined ? 'default' : cmd.parameter,
      commandType: 'command',
    });
  }
  getScenes() { return this.request('GET', '/scenes'); }
  executeScene(id) { return this.request('POST', '/scenes/' + id + '/execute'); }

  /** 機器とシーンをまとめて操作対象一覧にする。 */
  async loadTargets() {
    const devices = await this.getDevices();
    let scenes = [];
    try {
      scenes = await this.getScenes();
    } catch (e) {
      scenes = [];
    }
    const out = [];
    (devices.deviceList || []).forEach((d) => out.push(target(d.deviceId, d.deviceName, kindOf(d.deviceType || ''), 'PHYSICAL', d.deviceType || '')));
    (devices.infraredRemoteList || []).forEach((d) => out.push(target(d.deviceId, d.deviceName, kindOf(d.remoteType || ''), 'INFRARED', d.remoteType || '')));
    (Array.isArray(scenes) ? scenes : []).forEach((s) => out.push(target(s.sceneId, s.sceneName, 'SCENE', 'SCENE', 'Scene')));
    return out;
  }
}

// ---------------- 操作対象 ----------------

export const KIND_LABEL = {
  LIGHT: '照明', AIR_CONDITIONER: 'エアコン', CURTAIN: 'カーテン', PLUG: 'プラグ', BOT: 'ボット',
  TV: 'テレビ', FAN: '扇風機', HUMIDIFIER: '加湿器', LOCK: 'ロック', SENSOR: 'センサー', SCENE: 'シーン', OTHER: 'その他',
};
const KIND_ORDER = ['SCENE', 'LIGHT', 'AIR_CONDITIONER', 'CURTAIN', 'PLUG', 'BOT', 'TV', 'FAN', 'HUMIDIFIER', 'LOCK', 'SENSOR', 'OTHER'];

export function target(id, name, kind, source, rawType, aliases) {
  return { id: id, name: name, kind: kind, source: source, rawType: rawType, aliases: aliases || [] };
}

export function kindOf(type) {
  let t = String(type).toLowerCase();
  if (t.indexOf('diy ') === 0) t = t.slice(4);
  const has = (s) => t.indexOf(s) >= 0;
  if (has('air conditioner')) return 'AIR_CONDITIONER';
  if (has('light') || has('bulb')) return 'LIGHT';
  if (has('curtain') || has('blind') || has('shade')) return 'CURTAIN';
  if (has('lock')) return 'LOCK';
  if (has('plug')) return 'PLUG';
  if (t === 'bot') return 'BOT';
  if (has('tv') || has('set top box') || has('projector')) return 'TV';
  if (has('fan') || has('air purifier')) return 'FAN';
  if (has('humidifier')) return 'HUMIDIFIER';
  if (has('meter') || has('sensor') || has('hub')) return 'SENSOR';
  return 'OTHER';
}

// ---------------- 動作 ----------------

export const AC_MODES = {
  AUTO: { code: 1, label: '自動' }, COOL: { code: 2, label: '冷房' }, DRY: { code: 3, label: '除湿' },
  FAN: { code: 4, label: '送風' }, HEAT: { code: 5, label: '暖房' },
};

export const A = {
  on: () => ({ type: 'on' }),
  off: () => ({ type: 'off' }),
  open: () => ({ type: 'open' }),
  close: () => ({ type: 'close' }),
  lock: () => ({ type: 'lock' }),
  unlock: () => ({ type: 'unlock' }),
  run: () => ({ type: 'run' }),
  status: () => ({ type: 'status' }),
  brightness: (percent) => ({ type: 'brightness', percent: percent }),
  climate: (celsius, mode) => ({ type: 'climate', celsius: celsius === undefined ? null : celsius, mode: mode || null }),
};

/** グラスのメニューで選べる操作（よく使う順）。解錠は出さない。 */
export function actionsFor(t) {
  let items;
  switch (t.kind) {
    case 'SCENE': items = [{ label: '実行', action: A.run() }]; break;
    case 'LIGHT':
      items = [{ label: 'ON', action: A.on() }, { label: 'OFF', action: A.off() }];
      if (t.source === 'PHYSICAL') {
        items.push({ label: '明るさ 100%', action: A.brightness(100) });
        items.push({ label: '明るさ 50%', action: A.brightness(50) });
        items.push({ label: '明るさ 10%', action: A.brightness(10) });
      }
      break;
    case 'AIR_CONDITIONER':
      items = [
        { label: '冷房 26℃', action: A.climate(26, 'COOL') },
        { label: '暖房 22℃', action: A.climate(22, 'HEAT') },
        { label: '除湿', action: A.climate(null, 'DRY') },
        { label: 'OFF', action: A.off() },
      ];
      break;
    case 'CURTAIN': items = [{ label: '開ける', action: A.open() }, { label: '閉める', action: A.close() }]; break;
    case 'LOCK': items = [{ label: '施錠', action: A.lock() }]; break;
    case 'SENSOR': items = []; break;
    default: items = [{ label: 'ON', action: A.on() }, { label: 'OFF', action: A.off() }];
  }
  if (t.source === 'PHYSICAL') items.push({ label: '状態を見る', action: A.status() });
  return items;
}

/** 一覧の表示順（シーン → 照明 → エアコン → …）。操作できない機器は除く。 */
export function sortForMenu(targets) {
  return targets
    .filter((t) => actionsFor(t).length > 0)
    .slice()
    .sort((x, y) => KIND_ORDER.indexOf(x.kind) - KIND_ORDER.indexOf(y.kind) || (x.name < y.name ? -1 : x.name > y.name ? 1 : 0));
}

// ---------------- 日本語コマンド解析 ----------------

export function normalize(s) {
  let out = String(s);
  try {
    out = out.normalize('NFKC');
  } catch (e) {
    // 実行環境が normalize を持たない場合は全角英数だけ半角にする
    out = out.replace(/[！-～]/g, (c) => String.fromCharCode(c.charCodeAt(0) - 0xfee0));
  }
  return out.toLowerCase().replace(/[\s、。,.!?！？「」]/g, '');
}

const ON_WORDS = ['つけ', '点け', '付け', 'オン', 'on', '起動', '入れ', 'いれ', 'スタート', 'start'];
const OFF_WORDS = ['消', 'けし', 'けす', 'オフ', 'off', '止め', 'とめ', '停止', '切', 'きって', 'きる'];
const OPEN_WORDS = ['開け', 'あけ', '開いて', 'ひらいて', 'オープン', 'open'];
const CLOSE_WORDS = ['閉め', 'しめ', '閉じ', 'とじ', 'クローズ', 'close'];
const LOCK_WORDS = ['施錠', 'ロックして', '鍵かけ', '鍵閉め', 'かぎかけ', 'かぎしめ', '閉め', 'しめ', 'lock'];
const UNLOCK_WORDS = ['解錠', '開錠', 'ロック解除', '鍵開け', 'かぎあけ', '開け', 'あけ', 'unlock'];
const STATUS_WORDS = ['状態', 'ステータス', '何度', '温度は', '湿度', 'どうなって', 'status'];
const MODE_WORDS = [
  ['COOL', ['冷房', 'クーラー', 'れいぼう']],
  ['HEAT', ['暖房', 'だんぼう', 'ヒーター']],
  ['DRY', ['除湿', 'ドライ', 'じょしつ']],
  ['FAN', ['送風', 'そうふう']],
  ['AUTO', ['自動', 'オート', 'auto']],
];
const KIND_WORDS = [
  ['AIR_CONDITIONER', ['エアコン', '冷房', '暖房', 'クーラー']],
  ['LIGHT', ['電気', 'でんき', 'ライト', '照明', '明かり', 'あかり']],
  ['CURTAIN', ['カーテン', 'ブラインド']],
  ['TV', ['テレビ', 'tv']],
  ['FAN', ['扇風機', 'サーキュレーター', '空気清浄機']],
  ['HUMIDIFIER', ['加湿器']],
  ['LOCK', ['鍵', 'かぎ', 'ロック']],
];

const anyIn = (words, text) => words.some((w) => text.indexOf(normalize(w)) >= 0);

/** 戻り値: {ok:true, target, action} / {ok:false, reason:'noTarget'|'noAction'|'ambiguous', ...} */
export function parse(utterance, targets) {
  const text = normalize(utterance);
  if (!text) return { ok: false, reason: 'noTarget' };

  // 1) 名前・別名の最長一致
  const hits = [];
  targets.forEach((t) => {
    [t.name].concat(t.aliases || []).forEach((n) => {
      const key = normalize(n);
      if (key && text.indexOf(key) >= 0) hits.push({ t: t, key: key });
    });
  });
  let found = null;
  let remaining = text;
  if (hits.length > 0) {
    const longest = Math.max.apply(null, hits.map((h) => h.key.length));
    const best = [];
    hits.filter((h) => h.key.length === longest).forEach((h) => {
      if (!best.some((b) => b.t.id === h.t.id)) best.push(h);
    });
    if (best.length > 1) return { ok: false, reason: 'ambiguous', candidates: best.map((b) => b.t) };
    found = best[0].t;
    remaining = text.split(best[0].key).join(' ');
  } else {
    // 2) 「電気」などの一般名で、その種類が1台だけなら採用
    const kw = KIND_WORDS.find((k) => anyIn(k[1], text));
    if (!kw) return { ok: false, reason: 'noTarget' };
    const ofKind = targets.filter((t) => t.kind === kw[0]);
    if (ofKind.length === 0) return { ok: false, reason: 'noTarget' };
    if (ofKind.length > 1) return { ok: false, reason: 'ambiguous', candidates: ofKind };
    found = ofKind[0];
  }

  const action = detectAction(remaining, found);
  if (!action) return { ok: false, reason: 'noAction', target: found };
  return { ok: true, target: found, action: action };
}

function detectAction(text, t) {
  if (anyIn(STATUS_WORDS, text)) return A.status();
  switch (t.kind) {
    case 'SCENE':
      return A.run();
    case 'LOCK':
      if (anyIn(UNLOCK_WORDS, text)) return A.unlock();
      if (anyIn(LOCK_WORDS, text)) return A.lock();
      return null;
    case 'AIR_CONDITIONER': {
      if (anyIn(OFF_WORDS, text)) return A.off();
      const m = /(\d{2})(度|℃|°)/.exec(text);
      const temp = m && +m[1] >= 16 && +m[1] <= 30 ? +m[1] : null;
      const mode = MODE_WORDS.find((mw) => anyIn(mw[1], text));
      if (temp !== null || mode) return A.climate(temp, mode ? mode[0] : null);
      if (anyIn(ON_WORDS, text)) return A.on();
      return null;
    }
    case 'CURTAIN':
      if (anyIn(OPEN_WORDS, text)) return A.open();
      if (anyIn(CLOSE_WORDS, text)) return A.close();
      break;
    case 'LIGHT': {
      const p = /(\d{1,3})(%|パーセント)/.exec(text) || /明るさ(\d{1,3})/.exec(text);
      if (p) return A.brightness(Math.min(100, Math.max(1, +p[1])));
      break;
    }
    default:
      break;
  }
  if (anyIn(OFF_WORDS, text)) return A.off();
  if (anyIn(ON_WORDS, text)) return A.on();
  return null;
}

// ---------------- 実行 ----------------

/** 動作を SwitchBot コマンドに変換する。 */
export function toCommand(t, a, acState) {
  const raw = String(t.rawType || '');
  switch (a.type) {
    case 'on': return { cmd: { command: 'turnOn' }, done: 'ON' };
    case 'off': return { cmd: { command: 'turnOff' }, done: 'OFF' };
    case 'open':
      if (/blind/i.test(raw)) return { cmd: { command: 'fullyOpen' }, done: '開けます' };
      if (/shade/i.test(raw)) return { cmd: { command: 'setPosition', parameter: '0' }, done: '開けます' };
      return { cmd: { command: 'turnOn' }, done: '開けます' };
    case 'close':
      if (/blind/i.test(raw)) return { cmd: { command: 'closeUp' }, done: '閉めます' };
      if (/shade/i.test(raw)) return { cmd: { command: 'setPosition', parameter: '100' }, done: '閉めます' };
      return { cmd: { command: 'turnOff' }, done: '閉めます' };
    case 'lock': return { cmd: { command: 'lock' }, done: '施錠しました' };
    case 'brightness':
      if (t.source === 'INFRARED') throw new Error('赤外線ライトは明るさ指定に未対応です');
      return { cmd: { command: 'setBrightness', parameter: String(a.percent) }, done: '明るさ ' + a.percent + '%' };
    case 'climate': {
      if (t.source !== 'INFRARED') throw new Error('温度指定は赤外線エアコンのみ対応です');
      const prev = acState[t.id] || { temp: 26, mode: 'COOL' };
      const temp = a.celsius === null ? prev.temp : a.celsius;
      const mode = a.mode || prev.mode;
      acState[t.id] = { temp: temp, mode: mode };
      // setAll: 温度,モード(1自動 2冷房 3除湿 4送風 5暖房),風量(1自動),電源
      return { cmd: { command: 'setAll', parameter: temp + ',' + AC_MODES[mode].code + ',1,on' }, done: AC_MODES[mode].label + ' ' + temp + '℃' };
    }
    default:
      throw new Error('未対応の操作です');
  }
}

export class Executor {
  constructor(client, opts) {
    this.client = client;
    this.allowVoiceUnlock = !!(opts && opts.allowVoiceUnlock);
    this.acState = {};
  }

  /** 戻り値: { success, lines: [表示行], speech: 読み上げ文 } */
  async execute(t, a) {
    try {
      if (a.type === 'status') return await this.status(t);
      if (a.type === 'run') {
        await this.client.executeScene(t.id);
        return ok(t, '実行しました');
      }
      if (a.type === 'unlock') {
        if (!this.allowVoiceUnlock) return { success: false, lines: [t.name, '解錠は無効です'], speech: '安全のため解錠は無効になっています' };
        await this.client.sendCommand(t.id, { command: 'unlock' });
        return ok(t, '解錠しました');
      }
      const c = toCommand(t, a, this.acState);
      await this.client.sendCommand(t.id, c.cmd);
      return ok(t, c.done);
    } catch (e) {
      const msg = (e && e.message) || 'エラー';
      return { success: false, lines: [t.name, msg], speech: msg };
    }
  }

  async status(t) {
    if (t.source !== 'PHYSICAL') throw new Error('この機器は状態を取得できません');
    const s = await this.client.getStatus(t.id);
    const parts = [];
    if (s.power !== undefined) parts.push('電源 ' + String(s.power).toUpperCase());
    if (s.brightness !== undefined) parts.push('明るさ ' + s.brightness + '%');
    if (s.temperature !== undefined) parts.push(s.temperature + '℃');
    if (s.humidity !== undefined) parts.push('湿度 ' + s.humidity + '%');
    if (s.slidePosition !== undefined) parts.push('開度 ' + (100 - (+s.slidePosition || 0)) + '%');
    if (s.lockState !== undefined) parts.push(s.lockState === 'locked' ? '施錠中' : '解錠中');
    if (s.battery !== undefined) parts.push('電池 ' + s.battery + '%');
    const summary = parts.length ? parts : ['状態情報なし'];
    return { success: true, lines: [t.name].concat(summary.slice(0, 3)), speech: t.name + 'は、' + summary.join('、') };
  }
}

function ok(t, done) {
  return { success: true, lines: [t.name, done], speech: t.name + '、' + done };
}

/** 発話テキストを解析して実行する。 */
export async function handleUtterance(text, targets, executor) {
  const r = parse(text, targets);
  if (r.ok) return executor.execute(r.target, r.action);
  if (r.reason === 'noAction') return { success: false, lines: [r.target.name, '操作が分かりません'], speech: r.target.name + 'をどうしますか' };
  if (r.reason === 'ambiguous') {
    const names = r.candidates.slice(0, 3).map((c) => c.name);
    return { success: false, lines: ['候補が複数あります'].concat(names), speech: 'どれですか。' + names.join('、') };
  }
  return { success: false, lines: ['機器が見つかりません', '「' + text + '」'], speech: 'どの機器か分かりませんでした' };
}
