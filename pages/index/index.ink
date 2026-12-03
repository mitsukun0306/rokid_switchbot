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

const VOICE_ROW = { voice: true, label: '音声で話す', sub: 'タップ' };
const VISIBLE_ROWS = 5;

export default {
  data: {
    mode: 'loading', // loading | setup | list | actions | message | listening
    title: 'GlassBot',
    rows: [],
    msgs: [{ key: '0', text: '読み込み中…', cls: 'msg-main' }],
    footer: '',
    position: '',
  },

  onLoad() {
    this.index = 0;
    this.targets = [];
    this.items = [];
    this.current = null;
    this.lastTap = 0;
    this.timer = null;
    this.recognition = null;
    this.heard = '';
    this.voiceAvailable = typeof SpeechRecognition !== 'undefined';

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
    this.client = new SwitchBotClient({ token: token, secret: secret });
    this.executor = new Executor(this.client, { allowVoiceUnlock: false });
    this.load();
  },

  onUnload() {
    this.clearTimer();
    this.abortVoice();
  },

  // ---------- データ ----------

  async load() {
    this.showMessage(['SwitchBot', '読み込み中…'], false, false);
    try {
      const aliases = config.aliases || {};
      const all = await this.client.loadTargets();
      all.forEach((t) => { t.aliases = aliases[t.name] || []; });
      this.allTargets = all;
      this.targets = sortForMenu(all);
      this.index = 0;
      this.showList();
    } catch (e) {
      this.setData({
        mode: 'message',
        title: '読み込み失敗',
        msgs: this.msgs([String((e && e.message) || 'エラー').slice(0, 24), 'ネット接続を確認', 'タップで再試行'], true),
        footer: '',
      });
      this.retry = true;
    }
  },

  // ---------- 画面 ----------

  listRows() {
    const rows = this.voiceAvailable ? [VOICE_ROW] : [];
    return rows.concat(this.targets.map((t) => ({ label: t.name, sub: KIND_LABEL[t.kind] || '' })));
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
    if (this.index >= all.length) this.index = Math.max(0, all.length - 1);
    const start = Math.min(Math.max(0, this.index - 2), Math.max(0, all.length - VISIBLE_ROWS));
    const rows = all.slice(start, start + VISIBLE_ROWS).map((r, i) => ({
      key: String(start + i),
      label: r.label,
      sub: r.sub,
      rowCls: start + i === this.index ? 'row row-on' : 'row',
      labelCls: start + i === this.index ? 'label label-on' : 'label',
    }));
    this.setData({
      mode: this.mode,
      title: this.mode === 'actions' ? this.current.name : 'SwitchBot',
      rows: rows,
      position: all.length ? (this.index + 1) + '/' + all.length : '',
      footer: this.mode === 'actions' ? 'スワイプ: 選ぶ  タップ: 実行  2回タップ: 戻る' : 'スワイプ: 選ぶ  タップ: 決定',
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
    if (mode === 'list') {
      const offset = this.voiceAvailable ? 1 : 0;
      if (this.voiceAvailable && this.index === 0) {
        this.startVoice();
        return;
      }
      const t = this.targets[this.index - offset];
      if (!t) return;
      if (t.kind === 'SCENE') {
        this.run(t, { type: 'run' });
        return;
      }
      this.current = t;
      this.items = actionsFor(t);
      this.listIndex = this.index;
      this.index = 0;
      this.mode = 'actions';
      this.render();
      return;
    }
    if (mode === 'actions') {
      const item = this.items[this.index];
      if (item) this.run(this.current, item.action);
    }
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
    this.showMessage([t.name, '送信中…'], true, false);
    const fb = await this.executor.execute(t, action);
    this.afterResult(fb);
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
    this.showMessage(['「' + text + '」', '送信中…'], true, false);
    const fb = await handleUtterance(text, this.allTargets || this.targets, this.executor);
    this.mode = 'list';
    this.showMessage(fb.lines, fb.success, true);
    this.speak(fb.speech);
  },

  // ---------- 入力 ----------
  // 前後スワイプ = ArrowUp / ArrowDown、タップ = GlobalHook（環境により Enter）、2回タップ = Backspace

  onKeyUp(event) {
    const code = event.code;
    if (code === 'ArrowUp' || code === 'ArrowDown') {
      event.preventDefault();
      this.move(code === 'ArrowUp' ? -1 : 1);
      return;
    }
    if (code === 'GlobalHook' || code === 'Enter') {
      if (code === 'Enter') event.preventDefault();
      // 1回のタップで GlobalHook と Enter の両方が届いても二重に動かないようにする
      const now = Date.now();
      if (now - this.lastTap < 400) return;
      this.lastTap = now;
      this.tap();
      return;
    }
    if (code === 'Backspace') {
      if (this.back()) event.preventDefault();
    }
  },
};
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

    <text class="footer">{{ footer }}</text>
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
  margin-top: 8px;
  font-size: 14px;
  color: rgba(64, 255, 94, 0.6);
}
</style>
