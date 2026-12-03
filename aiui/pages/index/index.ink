<script def>
{
  "navigationBarTitleText": "GlassBot",
  "description": "SwitchBot の機器一覧を表示し、タッチパッドの操作または日本語の音声で照明・エアコン・カーテン・シーンなどを操作する。結果を短い文字で表示し、読み上げる。",
  "schema": {
    "data": {
      "type": "object",
      "properties": {}
    }
  }
}
</script>

<script setup>
import wx from 'wx';
import { config } from '../../config.js';
import {
  SwitchBotClient, Executor, actionsFor, sortForMenu, handleUtterance, KIND_LABEL,
} from '../../lib/core.js';

const VOICE_ROW = { voice: true, label: '音声で話す', sub: '' };
const BACK_ITEM = { label: '戻る', back: true };
const EXIT_ROW = { exit: true, label: '終了', sub: '' };
const VISIBLE_ROWS = 5;
const CONFIRM_MS = 2000; // 1回目のタップから、この時間内の2回目で決定
const GESTURE_GAP_MS = 300; // この間隔より短く続く信号は同じスワイプとみなす
const CACHE_KEY = 'glassbot_targets_v1';

export default {
  data: {
    mode: 'loading', // loading | setup | list | actions | message | listening
    title: 'GlassBot',
    rows: [],
    msgs: [{ key: '0', text: '読み込み中…', cls: 'msg-main' }],
    footer: '',
    position: '',
    keyInfo: '',
    note: '',
    countdown: '',
  },

  onLoad() {
    this.index = 0;
    this.targets = [];
    this.items = [];
    this.current = null;
    this.lastTap = 0;
    this.lastTapCode = '';
    this.armed = null;
    this.armTimer = null;
    this.timer = null;
    this.recognition = null;
    this.heard = '';
    this.voiceAvailable = typeof SpeechRecognition !== 'undefined';
    this.busy = false;
    this.exited = false;
    this.startIdleWatch();

    const token = String(config.switchbotToken || '').trim();
    const secret = String(config.switchbotSecret || '').trim();
    if (!token || !secret) {
      this.setData({
        mode: 'setup',
        title: '初期設定',
        msgs: this.msgs(['config.js に', 'SwitchBot のトークンと', 'シークレットを入れてください'], true),
        footer: 'AIUI Studio のコード画面で編集',
      });
      return;
    }
    this.client = new SwitchBotClient({
      token: token,
      secret: secret,
      onRetry: (attempt, max) => this.onRetry(attempt, max),
    });
    this.executor = new Executor(this.client, { allowVoiceUnlock: false });
    this.load();
  },

  onUnload() {
    this.clearTimer();
    this.disarm();
    this.stopIdleWatch();
    this.abortVoice();
  },

  // ---------- データ ----------

  async load() {
    // 前回の一覧があればすぐ表示し、裏で最新に更新する（初回の通信が遅くても待たされない）
    const cached = this.readCache();
    if (cached && cached.length) {
      this.applyTargets(cached);
      this.showList();
      this.setData({ note: '一覧を更新中…' });
      this.refresh();
      return;
    }
    this.loadingFirstTime = true;
    this.busy = true;
    this.showMessage(['SwitchBot', '接続中…'], true, false);
    try {
      const all = await this.client.loadTargets();
      this.loadingFirstTime = false;
      this.busy = false;
      this.touch();
      this.applyTargets(all);
      this.writeCache(all);
      this.index = 0;
      this.showList();
    } catch (e) {
      this.loadingFirstTime = false;
      this.busy = false;
      this.touch();
      this.setData({
        mode: 'message',
        title: '読み込み失敗',
        msgs: this.msgs([String((e && e.message) || 'エラー').slice(0, 24), 'スマホとの接続を確認', 'タップで再試行'], true),
        footer: '',
      });
      this.retry = true;
    }
  },

  /** 裏で一覧を最新にする。失敗しても表示中の一覧はそのまま使える。 */
  async refresh() {
    try {
      const all = await this.client.loadTargets();
      const selectedId = this.selectedTargetId();
      this.applyTargets(all);
      this.writeCache(all);
      if (selectedId) {
        const i = this.targets.findIndex((t) => t.id === selectedId);
        if (i >= 0 && this.mode === 'list') this.index = i + (this.voiceAvailable ? 1 : 0);
      }
      this.setData({ note: '' });
      if (this.data.mode === 'list') this.render();
    } catch (e) {
      this.setData({ note: '最新の一覧を取得できませんでした（前回の一覧を表示中）' });
    }
  },

  applyTargets(all) {
    const aliases = config.aliases || {};
    all.forEach((t) => { t.aliases = aliases[t.name] || []; });
    this.allTargets = all;
    this.targets = sortForMenu(all);
  },

  selectedTargetId() {
    if (this.mode !== 'list') return null;
    const t = this.targets[this.index - (this.voiceAvailable ? 1 : 0)];
    return t ? t.id : null;
  },

  readCache() {
    try {
      const v = wx.getStorageSync(CACHE_KEY);
      return Array.isArray(v) ? v : null;
    } catch (e) {
      return null;
    }
  },

  writeCache(all) {
    try {
      wx.setStorageSync(CACHE_KEY, all.map((t) => ({ id: t.id, name: t.name, kind: t.kind, source: t.source, rawType: t.rawType })));
    } catch (e) {
      // 保存できなくても動作には影響しない
    }
  },

  /** 通信の再試行中であることを表示する。 */
  onRetry(attempt, max) {
    if (this.data.mode !== 'message') return;
    const first = this.data.msgs && this.data.msgs[0] ? this.data.msgs[0].text : 'SwitchBot';
    this.setData({ msgs: this.msgs([first, '再接続中… (' + attempt + '/' + max + ')'], true) });
  },

  // ---------- 画面 ----------

  listRows() {
    const rows = this.voiceAvailable ? [VOICE_ROW] : [];
    return rows
      .concat(this.targets.map((t) => ({ target: t, label: t.name, sub: KIND_LABEL[t.kind] || '' })))
      .concat([EXIT_ROW]);
  },

  showList() {
    this.clearTimer();
    this.mode = 'list';
    this.render();
  },

  render() {
    const all = this.mode === 'actions'
      ? this.items.map((i) => ({ label: i.label, sub: '' }))
      : this.listRows();
    const armed = this.isArmed();
    if (this.index >= all.length) this.index = Math.max(0, all.length - 1);
    const start = Math.min(Math.max(0, this.index - 2), Math.max(0, all.length - VISIBLE_ROWS));
    const rows = all.slice(start, start + VISIBLE_ROWS).map((r, i) => {
      const on = start + i === this.index;
      return {
        // 選択状態をキーにも含め、表示の差分更新で枠の切り替えが漏れないようにする
        key: String(start + i) + (on ? '-on' : ''),
        // 枠線が反映されない環境でも分かるよう、文字でも選択中を示す
        label: (on ? '> ' : '   ') + r.label,
        sub: on && armed ? 'もう一度タップ' : r.sub,
        rowCls: on ? 'row row-on' : 'row',
        labelCls: on ? 'label label-on' : 'label',
      };
    });
    this.setData({
      mode: this.mode,
      title: this.mode === 'actions' ? this.current.name : 'SwitchBot',
      rows: rows,
      position: all.length ? (this.index + 1) + '/' + all.length : '',
      footer: armed ? 'もう一度タップで決定' : 'スワイプ: 選ぶ  2回タップ: 決定',
    });
    if (!all.length) {
      this.setData({ rows: [{ key: '0', label: '操作できる機器がありません', sub: '', rowCls: 'row', labelCls: 'label' }] });
    }
  },

  /** 結果などを表示し、autoBack なら数秒後に一覧へ戻る。 */
  showMessage(lines, success, autoBack) {
    this.clearTimer();
    this.setData({ mode: 'message', title: '', msgs: this.msgs(lines, !success), footer: '' });
    if (autoBack) {
      this.timer = setTimeout(() => this.showList(), success ? 2500 : 4000);
    }
  },

  /** 表示行をテンプレート用のオブジェクトにする（1行目は大きく）。 */
  msgs(lines, dim) {
    return lines.map((text, i) => ({
      key: String(i),
      text: text,
      cls: (i === 0 ? 'msg-main' : 'msg') + (dim ? ' dim' : ''),
    }));
  },

  clearTimer() {
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  },

  // ---------- 操作 ----------

  move(delta) {
    if (this.data.mode !== 'list' && this.data.mode !== 'actions') return;
    const n = this.mode === 'actions' ? this.items.length : this.listRows().length;
    if (!n) return;
    this.disarm();
    this.index = (this.index + delta + n) % n;
    this.render();
  },

  tap() {
    const mode = this.data.mode;
    if (mode === 'listening') {
      this.stopVoice();
      return;
    }
    if (mode === 'message') {
      if (this.retry) {
        this.retry = false;
        this.load();
      } else if (this.targets.length) {
        this.showList();
      }
      return;
    }
    if (mode !== 'list' && mode !== 'actions') return;
    // 誤操作防止: 1回目のタップは「選択の予約」だけ。2回目のタップで決定する。
    if (!this.isArmed()) {
      this.arm();
      return;
    }
    this.disarm();
    this.select();
  },

  /** 現在の項目を決定する。 */
  select() {
    const mode = this.data.mode;
    if (mode === 'list') {
      const row = this.listRows()[this.index];
      if (!row) return;
      if (row.exit) {
        this.exitApp();
        return;
      }
      if (row.voice) {
        this.startVoice();
        return;
      }
      const t = row.target;
      if (t.kind === 'SCENE') {
        this.run(t, { type: 'run' });
        return;
      }
      this.current = t;
      this.items = actionsFor(t).concat([BACK_ITEM]);
      this.listIndex = this.index;
      this.index = 0;
      this.mode = 'actions';
      this.render();
      return;
    }
    if (mode === 'actions') {
      const item = this.items[this.index];
      if (!item) return;
      if (item.back) {
        this.index = this.listIndex || 0;
        this.showList();
        return;
      }
      this.run(this.current, item.action);
    }
  },

  arm() {
    this.disarm();
    this.armed = { mode: this.data.mode, index: this.index, at: Date.now() };
    this.armTimer = setTimeout(() => {
      this.armTimer = null;
      this.armed = null;
      if (this.data.mode === 'list' || this.data.mode === 'actions') this.render();
    }, CONFIRM_MS);
    this.render();
  },

  disarm() {
    if (this.armTimer) {
      clearTimeout(this.armTimer);
      this.armTimer = null;
    }
    this.armed = null;
  },

  isArmed() {
    const a = this.armed;
    return !!a && a.mode === this.data.mode && a.index === this.index && Date.now() - a.at <= CONFIRM_MS;
  },

  /** 戻る。処理したら true。 */
  back() {
    const mode = this.data.mode;
    if (mode === 'listening') {
      this.abortVoice();
      this.showList();
      return true;
    }
    if (mode === 'actions' || (mode === 'message' && this.targets.length)) {
      if (mode === 'actions') this.index = this.listIndex || 0;
      this.showList();
      return true;
    }
    return false;
  },

  async run(t, action) {
    this.busy = true;
    this.showMessage([t.name, '送信中…'], true, false);
    try {
      const fb = await this.executor.execute(t, action);
      this.afterResult(fb);
    } finally {
      this.busy = false;
      this.touch();
    }
  },

  // ---------- 終了 ----------
  // 無操作が続いたら自動で閉じる（通信中・聞き取り中は閉じない）。秒数は config.idleExitSeconds。

  idleLimitMs() {
    const sec = config.idleExitSeconds === undefined ? 10 : Number(config.idleExitSeconds);
    return sec > 0 ? sec * 1000 : 0;
  },

  startIdleWatch() {
    this.lastActivity = Date.now();
    this.scheduleIdleCheck();
  },

  scheduleIdleCheck() {
    if (!this.idleLimitMs() || this.exited) return;
    this.idleTimer = setTimeout(() => this.checkIdle(), 500);
  },

  stopIdleWatch() {
    if (this.idleTimer) {
      clearTimeout(this.idleTimer);
      this.idleTimer = null;
    }
  },

  /** 操作があったときに呼ぶ。無操作タイマーを最初からにする。 */
  touch() {
    this.lastActivity = Date.now();
    if (this.data.countdown) this.setData({ countdown: '' });
  },

  checkIdle() {
    this.idleTimer = null;
    if (this.exited) return;
    if (this.busy || this.data.mode === 'listening') this.lastActivity = Date.now();
    const remaining = this.idleLimitMs() - (Date.now() - this.lastActivity);
    if (remaining <= 0) {
      this.exitApp();
      return;
    }
    const text = remaining <= 3000 ? Math.ceil(remaining / 1000) + '秒後に終了（操作で継続）' : '';
    if (text !== this.data.countdown) this.setData({ countdown: text });
    this.scheduleIdleCheck();
  },

  exitApp() {
    if (this.exited) return;
    this.exited = true;
    this.stopIdleWatch();
    this.clearTimer();
    this.disarm();
    this.abortVoice();
    try {
      if (wx.exitMiniProgram) {
        wx.exitMiniProgram();
        return;
      }
    } catch (e) {
      // 次の方法を試す
    }
    try {
      wx.navigateBack();
    } catch (e) {
      // 閉じられない環境では何もしない
    }
  },

  afterResult(fb) {
    // 操作後は一覧に戻ったときに同じ機器が選ばれているようにする
    if (this.mode === 'actions') this.index = this.listIndex || 0;
    this.mode = 'list';
    this.showMessage(fb.lines, fb.success, true);
    this.speak(fb.speech);
  },

  speak(text) {
    if (!config.ttsEnabled || !text) return;
    try {
      if (typeof speechSynthesis !== 'undefined' && typeof SpeechSynthesisUtterance !== 'undefined') {
        const u = new SpeechSynthesisUtterance(text);
        u.lang = 'ja-JP';
        speechSynthesis.speak(u, 'flush');
        return;
      }
      if (wx.speech && wx.speech.playTTS) wx.speech.playTTS(text);
    } catch (e) {
      // 読み上げできなくても表示は出ている
    }
  },

  // ---------- 音声 ----------

  startVoice() {
    let rec = null;
    try {
      rec = new SpeechRecognition();
    } catch (e) {
      this.showMessage(['音声認識を', '開始できません'], false, true);
      return;
    }
    rec.lang = config.speechLang || 'ja-JP';
    rec.continuous = false;
    rec.interimResults = false;
    rec.maxAlternatives = 1;
    this.heard = '';
    this.voiceFailed = false;

    rec.onresult = (event) => {
      try {
        const results = event.results;
        for (let i = Number(event.resultIndex) || 0; results && i < results.length; i++) {
          const item = results[i];
          const s = item && item[0] ? String(item[0].transcript || '').trim() : '';
          if (s) this.heard = (this.heard + s).trim();
          this.touch();
        }
        if (this.heard) this.setData({ msgs: this.msgs(['聞き取り中', '「' + this.heard + '」'], false) });
      } catch (e) {
        // 途中結果の不正は無視
      }
    };
    rec.onerror = (event) => {
      this.voiceFailed = true;
      const err = event && event.error;
      if (err === 'not-allowed' || err === 'permission-denied') {
        this.showMessage(['マイクの権限がありません'], false, true);
      }
    };
    rec.onend = () => this.finishVoice();

    this.recognition = rec;
    this.clearTimer();
    this.setData({ mode: 'listening', title: '', msgs: this.msgs(['聞き取り中', '話し終えたらタップ'], false), footer: '2回タップ: キャンセル' });
    try {
      rec.start();
    } catch (e) {
      this.recognition = null;
      this.showMessage(['音声認識を', '開始できません'], false, true);
    }
  },

  stopVoice() {
    if (!this.recognition) return;
    try {
      this.recognition.stop();
    } catch (e) {
      this.finishVoice();
    }
  },

  abortVoice() {
    if (!this.recognition) return;
    const rec = this.recognition;
    this.recognition = null;
    try {
      rec.abort();
    } catch (e) {
      // ignore
    }
  },

  async finishVoice() {
    if (!this.recognition) return; // 既に処理済み / キャンセル済み
    this.recognition = null;
    const text = this.heard;
    this.heard = '';
    if (!text) {
      if (!this.voiceFailed || this.data.mode === 'listening') this.showMessage(['聞き取れませんでした'], false, true);
      return;
    }
    this.busy = true;
    this.showMessage(['「' + text + '」', '送信中…'], true, false);
    try {
      const fb = await handleUtterance(text, this.allTargets || this.targets, this.executor);
      this.mode = 'list';
      this.showMessage(fb.lines, fb.success, true);
      this.speak(fb.speech);
    } finally {
      this.busy = false;
      this.touch();
    }
  },

  // ---------- 入力 ----------
  // 前後スワイプ = ArrowUp / ArrowDown（端末により Left/Right や Android のキー番号で届く）、
  // タップ = GlobalHook（環境により Enter）、2回タップ = Backspace。
  // スワイプは keydown / keyup のどちらか先に届いた方で1回だけ動かす。

  onKeyDown(event) {
    const kind = keyKind(event);
    this.touch();
    this.showKey(event, 'down');
    if (kind === 'up' || kind === 'down') this.swipe(kind);
  },

  onKeyUp(event) {
    const kind = keyKind(event);
    this.touch();
    this.showKey(event, 'up');
    if (kind === 'up' || kind === 'down') {
      event.preventDefault(); // 既定のスクロールを止める（keyup でのみ有効）
      this.swipe(kind);
      return;
    }
    if (kind === 'tap') {
      if (event.code !== 'GlobalHook') event.preventDefault();
      // 1回のタップで GlobalHook と Enter の両方が届いても二重に数えない
      // （同じ種類のキーが続けて届いたときは、素早い2回タップとして数える）
      const now = Date.now();
      const code = String(event.code || event.key || event.keyCode);
      if (code !== this.lastTapCode && now - this.lastTap < 250) return;
      this.lastTap = now;
      this.lastTapCode = code;
      this.tap();
      return;
    }
    if (kind === 'back') {
      // 素早い2回タップを、グラスが「戻る」として送ってくる場合は決定として扱う
      if (this.isArmed() && Date.now() - this.lastTap < 800) {
        event.preventDefault();
        this.disarm();
        this.select();
        return;
      }
      if (this.back()) event.preventDefault();
    }
  },

  /**
   * 1回のスワイプで動くのは1項目だけ。
   * - 前の信号から GESTURE_GAP_MS 以内に届いた信号は同じスワイプの続き（keydown/keyup/連打）として無視
   * - 動いてから swipeCooldownMs（既定 1 秒）は次の移動を受け付けない
   */
  swipe(kind) {
    const now = Date.now();
    const prevEvent = this.lastSwipeEventAt || 0;
    this.lastSwipeEventAt = now;
    if (now - prevEvent < GESTURE_GAP_MS) return;
    if (now - (this.lastSwipeAt || 0) < this.swipeCooldownMs()) return;
    this.lastSwipeAt = now;
    this.move(kind === 'up' ? -1 : 1);
  },

  swipeCooldownMs() {
    const v = Number(config.swipeCooldownMs);
    return Number.isFinite(v) && v >= 0 ? v : 1000;
  },

  /** 受け取ったキーを画面下に表示する（スワイプが効かないときの診断用）。 */
  showKey(event, phase) {
    const parts = [event.code, event.key, event.keyCode].filter((v) => v !== undefined && v !== null && v !== '');
    this.setData({ keyInfo: '入力: ' + phase + ' ' + parts.join(' / ') });
  },
};

const UP_NAMES = ['ArrowUp', 'ArrowLeft', 'Up', 'Left', 'PageUp', 'DpadUp', 'DPAD_UP', 'DPAD_LEFT'];
const DOWN_NAMES = ['ArrowDown', 'ArrowRight', 'Down', 'Right', 'PageDown', 'Tab', 'DpadDown', 'DPAD_DOWN', 'DPAD_RIGHT'];
const TAP_NAMES = ['GlobalHook', 'Enter', 'NumpadEnter', 'DpadCenter', 'DPAD_CENTER', 'Select'];
const BACK_NAMES = ['Backspace', 'Escape', 'GoBack', 'BrowserBack', 'Back'];
// Web の keyCode と Android の KeyEvent 番号の両方
const UP_CODES = [37, 38, 19, 21, 92];
const DOWN_CODES = [39, 40, 20, 22, 93, 61];
const TAP_CODES = [13, 23, 66];
const BACK_CODES = [8, 27, 4, 67];

/** キーイベントを 'up' | 'down' | 'tap' | 'back' | null に分類する。 */
function keyKind(event) {
  const names = [event.code, event.key].filter((v) => typeof v === 'string');
  const kc = Number(event.keyCode);
  const match = (list, codes) => names.some((n) => list.indexOf(n) >= 0) || codes.indexOf(kc) >= 0;
  if (match(UP_NAMES, UP_CODES)) return 'up';
  if (match(DOWN_NAMES, DOWN_CODES)) return 'down';
  if (match(TAP_NAMES, TAP_CODES)) return 'tap';
  if (match(BACK_NAMES, BACK_CODES)) return 'back';
  return null;
}
</script>

<page>
  <view class="screen">
    <view class="header" ink:if="{{ title }}">
      <text class="title">{{ title }}</text>
      <text class="position" ink:if="{{ mode === 'list' || mode === 'actions' }}">{{ position }}</text>
    </view>

    <view class="list" ink:if="{{ mode === 'list' || mode === 'actions' }}">
      <view ink:for="{{ rows }}" ink:key="key" class="{{ item.rowCls }}">
        <text class="{{ item.labelCls }}">{{ item.label }}</text>
        <text class="sub">{{ item.sub }}</text>
      </view>
    </view>

    <view class="message" ink:else>
      <text ink:for="{{ msgs }}" ink:key="key" class="{{ item.cls }}">{{ item.text }}</text>
    </view>

    <text class="note" ink:if="{{ note }}">{{ note }}</text>
    <text class="countdown" ink:if="{{ countdown }}">{{ countdown }}</text>
    <text class="footer">{{ footer }}</text>
    <text class="keyinfo">{{ keyInfo }}</text>
  </view>
</page>

<style>
.screen {
  width: 480px;
  height: 352px;
  box-sizing: border-box;
  padding: 16px 20px;
  background-color: #000000;
  display: flex;
  flex-direction: column;
}

.header {
  display: flex;
  flex-direction: row;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}

.title {
  font-size: 22px;
  font-weight: bold;
  color: #40ff5e;
}

.position {
  font-size: 16px;
  color: rgba(64, 255, 94, 0.6);
}

.list {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.row {
  display: flex;
  flex-direction: row;
  justify-content: space-between;
  align-items: center;
  padding: 6px 12px;
  border-width: 2px;
  border-style: solid;
  border-color: #000000;
  border-radius: 12px;
}

.row-on {
  border-color: #40ff5e;
}

.label {
  font-size: 22px;
  color: rgba(64, 255, 94, 0.6);
}

.label-on {
  color: #40ff5e;
  font-weight: bold;
}

.sub {
  font-size: 14px;
  color: rgba(64, 255, 94, 0.6);
}

.message {
  flex-grow: 1;
  display: flex;
  flex-direction: column;
  justify-content: center;
  align-items: center;
  gap: 8px;
  border-width: 2px;
  border-style: solid;
  border-color: rgba(64, 255, 94, 0.4);
  border-radius: 12px;
  padding: 12px;
}

.msg-main {
  font-size: 28px;
  font-weight: bold;
  color: #40ff5e;
  text-align: center;
}

.msg {
  font-size: 22px;
  color: #40ff5e;
  text-align: center;
}

.dim {
  color: rgba(64, 255, 94, 0.6);
}

.footer {
  margin-top: 6px;
  font-size: 14px;
  color: rgba(64, 255, 94, 0.6);
}

.note {
  font-size: 13px;
  color: rgba(64, 255, 94, 0.6);
}

.countdown {
  font-size: 16px;
  color: #40ff5e;
}

.keyinfo {
  font-size: 12px;
  color: rgba(64, 255, 94, 0.4);
}
</style>
