// リエキ手帳 PC版 (Electron)
// 起動時に GitHub (vagi7/vagi7_rieki) から最新の web/index.html と data/*.json を取得し、
// userData/cache に保存して表示する。取得に失敗したら前回キャッシュ、無ければ同梱コピーを表示。
const { app, BrowserWindow, ipcMain, shell, Menu, net } = require("electron");
const fs = require("fs");
const path = require("path");

const RAW = "https://raw.githubusercontent.com/vagi7/vagi7_rieki/main/";
const FILES = [
  "web/index.html",
  "data/profit-latest.json",
  "data/profit-history.json",
  "data/campaigns.json",
  "data/watchlist.json",
  "data/stores.json",
];

const cacheDir = () => path.join(app.getPath("userData"), "cache");
const bundledDir = () => path.join(__dirname, "assets");
const storeFile = () => path.join(app.getPath("userData"), "store.json");

let online = false; // 直近の取得が成功したか（onRefresh の表示用）

async function fetchFile(rel) {
  // net.fetch はシステムのプロキシ設定を使う
  const res = await net.fetch(RAW + rel + "?t=" + Date.now(), {
    cache: "no-store",
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) throw new Error(rel + " HTTP " + res.status);
  const text = await res.text();
  if (rel.endsWith(".json")) JSON.parse(text); // 壊れたJSONでキャッシュを上書きしない
  if (rel.endsWith("index.html") && !text.includes("リエキ")) throw new Error("unexpected html");
  const dest = path.join(cacheDir(), rel);
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.writeFileSync(dest, text);
  return text;
}

// 画面と利益表だけでも取れれば成功扱い。他は取れた分だけ更新。
async function refreshFromGitHub() {
  const results = await Promise.allSettled(FILES.map(fetchFile));
  online = results[0].status === "fulfilled" && results[1].status === "fulfilled";
  return online;
}

function readData(rel) {
  for (const base of [cacheDir(), bundledDir()]) {
    try {
      return JSON.parse(fs.readFileSync(path.join(base, rel), "utf8"));
    } catch (e) { /* 次の候補へ */ }
  }
  return null;
}

function readStore() {
  try {
    return JSON.parse(fs.readFileSync(storeFile(), "utf8")) || {};
  } catch (e) {
    return {};
  }
}

function bootstrapJson() {
  return JSON.stringify({
    profit: readData("data/profit-latest.json"),
    history: readData("data/profit-history.json"),
    campaigns: readData("data/campaigns.json"),
    watchlist: readData("data/watchlist.json"),
    stores: readData("data/stores.json"),
    store: readStore(),
    meta: { dataSource: online ? "cache" : "asset", online },
  });
}

ipcMain.on("rieki:getBootstrap", (e) => { e.returnValue = bootstrapJson(); });
ipcMain.on("rieki:setStore", (_e, key, json) => {
  try {
    const store = readStore();
    store[key] = JSON.parse(json);
    fs.mkdirSync(path.dirname(storeFile()), { recursive: true });
    fs.writeFileSync(storeFile(), JSON.stringify(store));
  } catch (err) { console.warn("setStore", err); }
});
ipcMain.on("rieki:refresh", async (e) => {
  await refreshFromGitHub();
  e.sender.send("rieki:onRefresh", JSON.stringify({ online, dataSource: online ? "cache" : "asset" }));
});
ipcMain.on("rieki:openExternal", (_e, url) => {
  if (/^https?:\/\//i.test(String(url || ""))) shell.openExternal(url);
});

// PC向けCSS上書き（横幅を活かす。スマホ版レイアウトはそのまま広げるだけ）
const PC_CSS = `
  main, .brand, .tabs, #remind-bar { max-width: 1180px !important; }
  main { padding: 16px 24px 28px !important; }
  .sheet { max-width: 880px !important; }
  body { font-size: 15.5px; }
  .tabs button { font-size: 12px; padding: 7px 0; }
  ::-webkit-scrollbar { width: 12px; height: 12px; }
  ::-webkit-scrollbar-thumb { background: #C9C9C4; border-radius: 6px; border: 3px solid var(--bg); }
`;

async function createWindow() {
  const win = new BrowserWindow({
    width: 1280,
    height: 860,
    minWidth: 720,
    minHeight: 560,
    title: "リエキ手帳 PC版",
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, "preload.js"),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });

  // 外部リンク・window.open は既定ブラウザで開く
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    return { action: "deny" };
  });
  win.webContents.on("will-navigate", (e, url) => {
    if (!url.startsWith("file://")) {
      e.preventDefault();
      if (/^https?:\/\//i.test(url)) shell.openExternal(url);
    }
  });
  win.webContents.on("did-finish-load", () => {
    win.webContents.insertCSS(PC_CSS).catch(() => {});
  });

  await refreshFromGitHub(); // 失敗してもキャッシュ/同梱で起動する
  const cached = path.join(cacheDir(), "web", "index.html");
  const target = fs.existsSync(cached) ? cached : path.join(bundledDir(), "web", "index.html");
  await win.loadFile(target);
}

app.whenReady().then(() => {
  Menu.setApplicationMenu(null);
  createWindow();
  app.on("activate", () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});
app.on("window-all-closed", () => {
  if (process.platform !== "darwin") app.quit();
});
