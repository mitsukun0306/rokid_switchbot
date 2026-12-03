# GlassBot — Rokid AI Glasses × SwitchBot

Rokid AI Glasses から声で SwitchBot 機器を操作し、結果をグラスの視界に表示するアプリ。

```
 [Rokid Glasses]  ──Bluetooth──  [Android スマホ: このアプリ]  ──HTTPS──  [SwitchBot Cloud API v1.1]  ── ハブ ── 各機器
   表示・タップ・マイク              音声認識 / コマンド解析 / API 呼び出し
```

## 必要なもの

| 種類 | 内容 |
|---|---|
| ハード | Rokid AI Glasses、Android スマホ（Android 9 以上）、SwitchBot ハブ（ハブミニ / ハブ2 など。BLE 機器や赤外線家電をクラウドから操作するのに必須） |
| SwitchBot | アプリの **トークン** と **シークレット**（プロフィール → 設定 → アプリバージョンを 10 回タップ → 開発者向けオプション）。各機器で「クラウドサービス」を ON |
| 開発環境 | Android Studio（JDK 17）、Rokid 開発者アカウント、**Rokid CXR-M SDK**（スマホ側SDK） |
| API 制限 | SwitchBot API は 1 日 10,000 回まで |

## ★ Rokid AIUI 版（おすすめ: APK 転送・ケーブル不要）

`aiui/` フォルダは Rokid 公式の AIUI Studio で動く GlassBot。グラスへは Rokid アプリの QR 読み取りで配信される。

1. PC のブラウザで AIUI Studio を開き、Rokid アカウントでログイン
   - 国際版: https://aiui-global.rokid.com/ ／ 中国版: https://aiui.rokid.com/
2. 新しい智能体（エージェント）を作り、**GitHub インポート**を選ぶ
   - リポジトリ: `https://github.com/mitsukun0306/rokid_switchbot`
   - ブランチ: `main`（お試し中は `claude/glasses-app`）
   - サブディレクトリ: `aiui`
3. Studio のコード画面で `config.js` を開き、`switchbotToken` と `switchbotSecret` を入力して保存
   （**GitHub には書かない**。Studio 上だけで編集する）
4. 智能体の設定で「起動口令（起動フレーズ）」を決める（例:「GlassBot を開いて」）
5. Studio でビルド → デバッグ用 QR を表示 → スマホの Rokid アプリ「デバイス」→「スキャン」で読み取る
   →「已推送至眼镜（グラスに送信済み）」と出れば完了
6. グラスで起動フレーズを言う（または AIUI のアプリ一覧から開く）

グラスでの操作:

| 操作 | 動作 |
|---|---|
| テンプル（つる）を前後にスワイプ | 項目を1つ移動（動いたあと1秒は次のスワイプを受け付けない。秒数は `config.js` の `swipeCooldownMs`） |
| 2回タップ（1回目のあと2秒以内） | 決定 / 実行（1回だけでは何も実行しない） |
| 操作メニューの「戻る」 | 一覧へ |
| 一覧の最後の「終了」を2回タップ | アプリを閉じる |
| 10秒間なにも操作しない | 自動で閉じる（残り3秒でカウントダウン。`config.js` の `idleExitSeconds` で変更、0 で無効） |
| 「音声で話す」を2回タップ → 話す → タップ | 音声で操作（例:「エアコン冷房25度」） |

- 2回目以降の起動では、前回の機器一覧をすぐ表示して裏で更新する
- 通信がタイムアウトしても自動で再試行する（最大3回）
- 画面最下部の「入力: …」は受け取った操作の表示（スワイプが効かないときの診断用）

うまく動かないとき:
- 「読み込み失敗」→ グラスのネット接続を確認。Rokid 開発者コンソールで、通信先ドメイン `api.switch-bot.com` の登録（报备）を求められる場合がある
- 「初期設定」と出る → `config.js` のトークン/シークレットが空

ロジックは `aiui/lib/core.js`（Kotlin 版 core の移植）。テスト: `node --test aiui-test/core.test.mjs aiui-test/page.test.mjs`

## 構成

```
core/   純 Kotlin（PC でもテスト可）
  SwitchBotClient.kt     API v1.1 クライアント（HMAC-SHA256 署名）
  VoiceCommandParser.kt  日本語の発話 → 対象機器 + 動作
  CommandExecutor.kt     動作 → SwitchBot コマンド、HUD 表示用の結果文
  GlassBot.kt            上の 3 つをまとめた入口
  Cli.kt                 PC から試す CLI
app/    Android アプリ
  MainActivity.kt        設定・デバイス読み込み・音声操作
  VoiceInput.kt          Android 音声認識（ja-JP）
  glasses/GlassesBridge.kt   グラス入出力の抽象
  glasses/PhoneOnlyBridge.kt グラスなしで動作確認（画面プレビュー + TTS）
  glasses/RokidCxrBridge.kt  CXR-M SDK 実装（TODO 箇所を SDK に合わせて埋める）
glasses/  Rokid Glasses 本体で動くアプリ（タッチパッドのメニュー操作 + QR で初期設定）
  GlassesActivity.kt     機器一覧 → 操作メニュー → 結果表示
  ScanActivity.kt        スマホに表示した QR を読んでトークンを保存
```

## 話しかけ方の例

| 発話 | 動作 |
|---|---|
| 「リビングの電気つけて」/「寝室ライト消して」 | ON / OFF |
| 「寝室ライト 30%」/「明るさ 50」 | 明るさ（物理電球・シーリングライト） |
| 「エアコン冷房 25 度」/「暖房つけて」 | 赤外線エアコン setAll（前回の設定を引き継ぐ） |
| 「カーテン開けて」 | カーテン / ブラインド / ロールスクリーン |
| 「玄関ロックして」 | 施錠（**音声での解錠は既定で無効**） |
| 「おやすみ」 | シーン名に一致すればシーン実行 |
| 「温湿度計の状態」 | 温度・湿度・電池などを表示 |

機器名は SwitchBot アプリで付けた名前で照合する（最長一致）。「電気」のような一般名は、その種類の機器が 1 台だけなら自動で選ばれ、複数あるときは候補を表示する。

## 1. ケーブルなしでインストールする（PC 不要）

APK は GitHub Actions がクラウドでビルドし、Release「latest」に置く。

1. スマホのブラウザで `https://github.com/mitsukun0306/rokid_switchbot/releases/latest` を開く
2. `GlassBot.apk` をタップしてダウンロード
3. 「この提供元のアプリを許可」を求められたら、ブラウザに許可を出してインストール
4. 更新時も同じ手順で上書きインストールできる（署名鍵を固定しているため）

## 2. グラス本体に入れる（ケーブル・PC 不要）

グラス版 `GlassBot-Glasses.apk` は、グラス単体で Wi-Fi 経由で SwitchBot を操作する。

1. スマホのブラウザで Release ページから `GlassBot-Glasses.apk` をダウンロード（スマホにはインストールしない）
2. Hi Rokid アプリ → ホーム → ツールボックス →「眼鏡アプリ管理」で、ダウンロードした APK をグラスにインストール
   （メニュー名はアプリのバージョンや言語で異なることがある）
3. グラスが Wi-Fi に繋がっていることを確認（Hi Rokid アプリのグラス設定）
4. グラスで GlassBot Glasses を起動 → タップで QR 読み取り画面へ
5. スマホの GlassBot で「👓 グラス用QRを表示」→ グラスで QR を見る →「✔ 設定しました」

グラスでの操作:

| 操作 | 動作 |
|---|---|
| タッチパッドを前後にスワイプ | 項目を移動 |
| タップ | 選択 / 実行（シーンは選ぶと即実行） |
| 長押し | 音声で操作（グラスで音声認識が使える場合のみ） |
| 戻る | 一覧へ |

画面下の `[入力: ...]` には最後に受け取った操作が出る。スワイプが効かないときは、ここに出る文字を教えてもらえれば対応できる。

## 3. スマホ単体で動かす

1. アプリを開き、トークン / シークレットを入力 →「デバイスを読み込む」
2. 下の入力欄に「リビング照明つけて」と打って「送信」→ 実際に動けば SwitchBot 連携 OK
3. 「🎤 話しかける」で音声操作。グラスを Bluetooth で繋いでいれば、読み上げはグラスから聞こえる

## （任意）PC で試す

```bash
export SWITCHBOT_TOKEN=xxxxx SWITCHBOT_SECRET=yyyyy
./gradlew :core:run --args="say --dry-run リビングの電気つけて"
```

## 4. （任意）スマホ版からグラスに表示する（CXR-M SDK）

1. Rokid 開発者サイトで CXR-M SDK を入手し、`settings.gradle.kts` にリポジトリ、`app/build.gradle.kts` に依存を追加
2. `RokidCxrBridge.kt` の `TODO(CXR-M)` を埋める（接続、カスタムビューの表示・更新、タッチパッドのイベント → `onListenRequested`）
3. `MainActivity.USE_ROKID_SDK = true`

## 今後のアイデア

- 「よく使う操作」を常駐メニュー化し、タッチパッドのスワイプだけで操作
- 玄関に近づいたら（GPS）「エアコンつけますか？」と提案
- 温湿度計の値を、HUD の隅に定期表示
- 曖昧な発話は Claude API で解釈（例:「ちょっと暑い」→ 冷房を 1℃ 下げる）
