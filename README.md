# リエキ手帳（vagi7_rieki）

買取表とポケカ抽選をひとつにまとめた、自分用のAndroidアプリ（v1 / versionName 0.1.0）。

- **利益表**: 家電量販店の売値と買取店の買値を比較し、利益・利益率を一覧表示
- **抽選・招待**: Amazonの招待販売、ポケモンセンターオンラインの抽選をアカウントごとに「応募済み」管理
- **アカウント**: 複数のポケセンアカウントを端末内だけで管理（コピー＆ログイン画面をすぐ開ける）

アプリID: `com.vagi7.rieki` ／ minSdk 26 ／ targetSdk 35 ／ Kotlin + Jetpack Compose (Material 3)

## APKのビルド

GitHub Actions（`.github/workflows/build-apk.yml`）が `main` へのpushで自動ビルドし、
`app-debug` アーティファクトに `app-debug.apk` を残します。

- 実行結果: リポジトリの **Actions → Build debug APK**
- 手元でビルドする場合: JDK 17 と Android SDK 35 を用意して `gradle assembleDebug`
  （Gradle 8.9 / AGP 8.7.3。wrapperは同梱していないため、CIでは `gradle/actions/setup-gradle` の `gradle-version: 8.9` を使用）

### インストール

1. Actionsの実行ページから `app-debug.zip` をダウンロードして展開
2. `app-debug.apk` をAndroid端末に転送
3. 「提供元不明のアプリ」のインストールを許可して開く（デバッグ署名のため）

## データ更新の仕組み（Pickleから更新できます）

アプリは起動時と右上の「更新」ボタンで、リポジトリの次のファイルを取得します。

| ファイル | 内容 |
| --- | --- |
| `data/profit-latest.json` | 毎朝の利益表（`items` 配列） |
| `data/campaigns.json` | 抽選・招待の一覧（`campaigns` 配列） |

- 取得に失敗した場合やオフラインのときは、アプリに同梱した `app/src/main/assets/*.json` を表示します（最後に取得できたデータは端末にキャッシュされます）。
- 画面には「最終更新 M/d HH:mm」を表示します。
- `data/*.json` を更新して `main` にpushするだけで、次回起動または更新ボタンから反映されます。アプリ側の再ビルドは不要です。
- **応募済みチェックは消えません**: チェックは `campaignId::accountId` で端末内に保存され、取得した抽選リストとは別管理です。また、アプリ内で追加した独自の抽選も上書きされません。
- 抽選リストの `id` を変えると、その項目の応募済みチェックは引き継がれません。更新時は `id` を維持してください。

### 非公開リポジトリにする場合（任意）

アカウントタブの「データ更新（GitHub）」にGitHubトークン（読み取り専用のFine-grained PATを推奨）を設定すると、
GitHub API（`Accept: application/vnd.github.raw`）経由で取得します。トークンは端末内のSharedPreferencesにのみ保存され、リポジトリには含まれません。

## プライバシー

- アカウントのラベル・ログインID・メモ、GitHubトークン、「応募済み」の状態は、**端末内のアプリ専用領域（SharedPreferences）にのみ**保存されます。
- `android:allowBackup="false"` のため、クラウドバックアップにも含まれません。
- これらはリポジトリやGitHub、外部サーバーへ送信されません（トークンは取得時のAuthorizationヘッダーにのみ使用）。

## v1の範囲

- 抽選の自動応募やアカウントの自動切り替えは行いません。「ページを開く」でブラウザを開き、ログインIDのコピーと応募済みチェックで管理します。
- 利益表の取得先はこのリポジトリ固定です（v2以降で設定可能にする余地あり）。

## 構成

```
app/src/main/java/com/vagi7/rieki/
  MainActivity.kt
  data/        … 利益表パース、リポジトリ取得、端末内ストア
  ui/          … 3タブのCompose UI
app/src/main/assets/
  profit-latest.json  … 利益表の同梱フォールバック
  campaigns.json      … 抽選リストの同梱フォールバック
data/          … アプリが取得する最新データ（Pickleが更新）
.github/workflows/build-apk.yml
```
