/**
 * GlassBot 個人設定。
 *
 * ⚠️ トークン/シークレットは AIUI Studio のコード画面でだけ書き込むこと。
 *    この内容を GitHub など公開の場所に push しないこと（家電を他人に操作されます）。
 *
 * 取得方法: SwitchBot アプリ → プロフィール → 設定 → アプリバージョンを10回タップ → 開発者向けオプション
 */
export const config = {
  switchbotToken: '',
  switchbotSecret: '',

  // 呼び名の追加（任意）。例: { 'リビング照明': ['電気', 'リビング'] }
  aliases: {},

  // 結果の読み上げ
  ttsEnabled: true,

  // 音声認識の言語
  speechLang: 'ja-JP',

  // 無操作でアプリを自動終了するまでの秒数（0 で自動終了しない）
  idleExitSeconds: 10,

  // スワイプで1項目動いたあと、次の移動を受け付けるまでの時間（ミリ秒）
  swipeCooldownMs: 1000,
};
