# リエキ手帳 (vagi7_rieki) — v2 ハイブリッド版

家電・スマホ・ゲーム機の**利益表**、**抽選/招待の応募管理**、**アカウント管理**、**SIM管理**を1つにまとめた個人用 Android アプリです。

v2 から **WebView + ネイティブシェル** のハイブリッド構成になりました。
画面（`web/index.html`）とデータ（`data/*.json`）は起動のたびに GitHub から取得するため、
**UI や機能を直して push するだけで、APK を入れ直さずにアプリへ反映**されます。

```
アプリ起動
  ├─ filesDir/web/index.html（前回のキャッシュ）を表示  ← なければ assets 同梱版
  └─ 裏で GitHub から取得（raw.githubusercontent.com、失敗時はキャッシュのまま）
       web/index.html / data/profit-latest.json / data/profit-history.json
       data/campaigns.json / data/watchlist.json / data/profit-latest.png
```

## 画面

| タブ | 内容 |
|---|---|
| 📊 利益表 | カテゴリ（すべて/スマホ/ゲーム機/家電）・検索・並び替え。各銘柄の最安仕入・最高買取・利益/利益率、買取5店へのリンク、価格推移グラフ。JANスキャンと一覧画像ビューア。 |
| 🎟️ 抽選 | 開催中 / 結果待ち / 過去。抽選ごとにアカウント別の応募状況（未応募→応募済み→当選→落選）と「ログインする」。Amazon招待は14日で自動的に過去へ。 |
| 👤 アカウント | サービス別（ポケセン/プレバン/Amazon/追加）のアカウント。電話・メール・パスワード・氏名・生年月日・住所を1タップコピー、スクショから自動入力、そのアカウントでログイン。 |
| 📶 SIM | キャリアタブ（Y!/SB/Do/UQ/au/楽天/＋）。SIMの契約中☆/解約済✖、契約日からの経過日数、詳細編集、MNP番号発行、キャリア切替（番号ごとMNP）。 |

## ネイティブ機能（RiekiBridge）

- **JANスキャン**: CameraX + ML Kit（`barcode-scanning` 同梱）で EAN-13/JAN を読み取り、該当商品を開く。未登録のJANは「その場検索」で商品名・画像・販売価格・買取5店の価格を自動表示（`JanLookup.kt`）。買取店・販売店に無いJANはGoogle検索（Yahoo!検索/DuckDuckGo経由）で実物の商品名・画像を取得（v2.3）。8桁EAN-8は連続2回同じ値が読めたときだけ採用し、13桁JANの部分読み誤爆を防ぐ。
- **メール認証コードの自動入力**（v2.3）: ログインブラウザでメールの6桁コードをコピーするだけで、パスコード欄へ自動入力（Google Cloudなどの設定は不要）。ログイン画面の「📧 Gmail」からGmailを開いてコピー→戻るだけ。上級者向けにOAuth連携（`GmailAuth.kt`）も「高度な設定」に退避。
- **1アカウント・ログイン維持**（v2.3）: Amazon/プレミアムバンダイは「本垢・サブ垢」の区別をなくし、一度ログインすればCookieを保持して次回以降もログイン状態を維持（`keepSession`）。ポケセンのアカウント切替時も、他サイト（Amazon/プレバン）のCookieは消さない。v2.4からはログイン後にアカウントタブが「✅ ログイン済み」表示になり、ボタンが「🌐 〜を開く」に変わる（Cookie + アプリ内記録、`SessionTracker.kt`。アプリ内の🍪ログアウトで解除）。
- **LinksMate連携**（v2.5）: マイページにログインすると回線（電話番号・グループ・SIM種別・MNP予約番号・有効期限）を自動で取り込む。番号はハイフンあり/なし両対応で、マイページに無い場合は `/mypage/simcardlist/` を取得して解析（v2.4で旧 `/mypage/sim/` の404を修正）。v2.5からはヘッダーの「グループ選択:」(#header-group-select) の**全グループ**を順に切り替え（`/mypage/group_change/` へ csrf 付きPOST）、グループごとの `/mypage/simcardlist/` と `/mypage/mnp/` を読んで、MNP予約番号（10桁・ラベル無しのセルでも可）と有効期限（`YYYY-MM-DD`に正規化）を回線ごとに紐づける。読み終わったら元のグループに戻す。「🔄 Linksから回線情報を更新」は、ログイン済みなら画面を出さずに非表示WebViewで裏更新し（55秒タイムアウト）、未ログインならログインブラウザに切り替える。
- **画像保存**（v2.2）: 利益表ビューアの「保存」でフル解像度PNGを端末ギャラリー（Pictures/Rieki）へ保存。
- **スクショOCR**: Android フォトピッカー + ML Kit 日本語テキスト認識（完全オフライン）。氏名・生年月日・電話・メール・郵便番号・住所を推定してフォームへ。
- **アプリ内ログインブラウザ**: Cookieを毎回クリアするセッション分離。上部にメール/パスワード/電話/氏名/生年月日のコピーチップと「自動入力」ボタン。アカウントから開いたときはログイン画面を検出して自動入力も試みます（送信はしません）。
- **一覧画像ビューア**: `data/profit-latest.png` をピンチズーム表示。
- **クリップボード / 外部ブラウザ**: `copyText(label, text)` / `openUrl(url)`。

## 個人情報の扱い

アカウント・SIM・抽選状況・メモ・GitHubトークンは **端末内の SharedPreferences のみ**に保存します
（`android:allowBackup="false"`、クラウドバックアップ/端末間転送からも除外）。
GitHub に push されるのは `web/` と `data/` の公開データだけで、個人情報は含まれません。

### ピクル自動同期（非公開リポジトリ）

設定 →「ピクル自動同期」から、**パスワード・ログインID・6桁コード設定・トークン類を除いた**データだけを、
**非公開**リポジトリ `vagi7/rieki-sync` の `sync.json` へ GitHub Contents API で自動同期できます
（許可キー：`sims`（💡/📡セット含む）・`carriers`・`visitEvents`・`visitStores`・`customItems`・`lottery`・`campaignMeta`・`customCampaigns`・`services`。
`accounts` / `autoPasscode` / `pat` は構造上含めず、`password`・`pin`・`secret`・`token` 等のキーは再帰的に除去）。
保存のたびに 2.5 秒デバウンスで同期します。同期用トークンは端末内の `localStorage`（`rieki_sync_cfg`）にのみ保存し、
バックアップ書き出し（`rieki-backup`）にも同期JSONにも含めません。公開リポジトリ `vagi7/vagi7_rieki` には送りません。
必要権限：fine-grained PAT、Repository access は `rieki-sync` のみ、Contents: Read and write。

## ビルド

```bash
# JDK 17 / Android SDK 35
gradle assembleDebug
# 出力: app/build/outputs/apk/debug/app-debug.apk
```

`versionCode 12` / `versionName 2.5.5` / `applicationId com.vagi7.rieki`（v1/v2と同じ署名なので上書き更新可）。

## 毎朝のデータ更新

`scripts/sync_app_data.py` が以下をまとめて行います（毎朝の利益表配信のあとに実行）。

1. `downloads/profit-table-<日付>.png` → `data/profit-latest.png`（＋ `assets/`）
1b. `downloads/profit-table-<日付>-{smartphone,game1,game2,appliance}.png` → `data/profit-latest-<key>.png`（＋ `assets/`）。アプリ「一覧画像」の4分割タブ用（v2.5.5）
2. `data/profit-history/*.json` → `data/profit-history.json`（アプリの推移グラフ用）
3. 最新スナップショット → `data/profit-latest.json`、`watchlist.json`、`campaigns.json`、`web/index.html` を `assets/` へ同期

```bash
python3 scripts/sync_app_data.py --date 2026-12-02
git add -A && git commit -m "data: 2026-12-02" && git push origin main
```
