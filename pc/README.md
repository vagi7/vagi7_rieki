# リエキ手帳 PC版（Windowsソフト）

Android版「リエキ手帳」（[vagi7/vagi7_rieki](https://github.com/vagi7/vagi7_rieki)）のPC版です。
Electron製で、起動時にGitHubから最新の画面（`web/index.html`）とデータ（`data/*.json`）を取得して表示します。
取得に失敗した場合は前回のキャッシュ、それも無ければ同梱コピーを表示するので、オフラインでも起動できます。

- 利益表・抽選・SIM・アカウント管理など、スマホ版と同じ画面を大画面向けに広げて表示
- アカウント・SIM・抽選状況などの入力データは、このPCのアプリ用フォルダ（`%APPDATA%\rieki-pc\store.json`）だけに保存され、GitHubには送信されません
- 外部リンクは既定のブラウザで開きます
- スマホ版専用機能（JANスキャン、スクショOCR、LinksMate自動取り込み、ログイン自動入力、Gmail認証コード）はPC版では使えません（押すとその旨が表示されます）

## exeを手に入れる最短手順（GitHub Actions）

自分のPCに開発環境が無くても、GitHub上でWindows用exeをビルドできます。

1. このフォルダの中身をGitHubリポジトリにpushする（新規リポジトリでも、`vagi7_rieki` のサブフォルダでも可。サブフォルダに入れる場合は `.github/workflows/build-pc.yml` をリポジトリ直下の `.github/workflows/` に置き、パスと `working-directory` をそのフォルダに合わせて直してください）
2. GitHubのリポジトリページで **Actions** タブを開く
3. 左側の **Build PC (Windows exe)** を選び、**Run workflow** を押す（push時にも自動で走ります）
4. 完了したら、その実行結果ページ下部の **Artifacts** から `RiekiPC` をダウンロードする
5. zipを展開すると `RiekiPC-1.0.0.exe` が入っています。インストール不要で、そのままダブルクリックで起動できます

※ 未署名exeのため、初回起動時にWindows SmartScreenの警告が出る場合があります。「詳細情報」→「実行」で起動できます。

## 自分のPCで動かす／ビルドする

Node.js（20以上推奨）が必要です。

```powershell
npm install     # 初回のみ（Electronを取得）
npm start       # そのまま起動して動作確認
npm run dist    # Windows用ポータブルexeを dist\ に作成
```

## 構成

| ファイル | 役割 |
|---|---|
| `main.js` | 起動時にGitHubから最新画面・データを取得（失敗時はキャッシュ→同梱の順）。外部リンクを既定ブラウザで開く。PC向けCSSを注入 |
| `preload.js` | Android版の `window.Rieki` ブリッジ互換。データ受け渡し・保存・更新を実装し、未対応機能は画面側のフォールバックに任せる |
| `assets/web/index.html` | 同梱コピー（オフライン初回起動用） |
| `assets/data/*.json` | 同梱データ（利益表・抽選・ウォッチリスト） |
| `.github/workflows/build-pc.yml` | GitHub ActionsでWindows exeをビルド |
