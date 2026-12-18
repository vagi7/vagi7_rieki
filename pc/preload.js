// Android版の window.Rieki ブリッジ互換スタブ。
// web/index.html は bridge() 経由で呼び、null が返るとブラウザ用フォールバックに落ちる設計なので、
// PC版で未対応の機能は null を返して既存のフォールバック（トースト表示・外部ブラウザ等）に任せる。
const { contextBridge, ipcRenderer } = require("electron");

ipcRenderer.on("rieki:onRefresh", (_e, metaJson) => {
  if (window.RiekiWeb && typeof window.RiekiWeb.onRefresh === "function") {
    window.RiekiWeb.onRefresh(metaJson);
  }
});

contextBridge.exposeInMainWorld("Rieki", {
  // データ一式＋保存済みstoreを返す（main側でGitHub取得済み）
  getBootstrap: () => ipcRenderer.sendSync("rieki:getBootstrap"),
  // アカウント・SIM・抽選状況などの保存（userData/store.json）
  setStore: (key, json) => { ipcRenderer.send("rieki:setStore", key, json); return "ok"; },
  // 最新データ再取得 → RiekiWeb.onRefresh で画面更新
  refresh: () => { ipcRenderer.send("rieki:refresh"); return "ok"; },
  // ログイン維持の状態はPC版では持たない
  sessionStates: () => "{}",
  // LinksMate裏更新は未対応。失敗コールバックで「更新中」表示を解除する
  refreshLinksSilent: () => {
    setTimeout(() => {
      if (window.RiekiWeb && typeof window.RiekiWeb.onLinksSilentFailed === "function") {
        window.RiekiWeb.onLinksSilentFailed("回線の自動取り込みはPC版では使えません。スマホアプリ版で取り込んでください");
      }
    }, 300);
    return "ok";
  },
  // 以下は null を返して index.html 側のフォールバックに任せる
  copyText: () => null,       // → navigator.clipboard
  openUrl: (url) => { ipcRenderer.send("rieki:openExternal", url); return "ok"; },
  openLogin: () => null,      // → 外部ブラウザでログイン画面を開く（自動入力なし）
  openLinksImport: () => null,
  scanJan: () => null,        // → 「JANスキャンはアプリ版で使えます」
  lookupJan: () => null,
  ocrScreenshot: () => null,  // → 「スクショ自動入力はアプリ版で使えます」
  showImages: () => null,     // → 画像リンク一覧シート
  gmailStatus: () => JSON.stringify({ available: false }),
  gmailConnect: () => null,
  gmailDisconnect: () => null,
  gmailLatestCode: () => null,
});
