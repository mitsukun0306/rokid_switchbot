# Agent Manifest

## Identity
- **Name**: GlassBot
- **Version**: 0.1.0
- **Description**: Rokid Glasses から SwitchBot の家電を操作する。タッチパッドのメニューと日本語の音声コマンドに対応。
- **Author**: mitsukun0306

## Capabilities
- **Permissions**:
  - microphone
  - network
  - audio

## Notes for developers
- 個人設定（SwitchBot のトークン/シークレット）は `config.js` だけに書く。`pages/` や `lib/` に書かない。
- `config.js` に本物のトークンを書いた状態で GitHub に push しない（AIUI Studio 上でだけ編集する）。
- ロジックは `lib/core.js`（Node でテスト可能: `node --test aiui-test/core.test.mjs`）。
