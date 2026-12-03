#!/usr/bin/env python3
"""data/stores.json を web/index.html の <script id="stores-json"> に埋め込む。

アプリ版は bootstrap（LocalStore/RemoteSync）から stores.json を読むが、
APK を更新していない端末でも店舗リストが使えるように、同じ内容を
index.html にも同梱しておく（Web UI だけで完結させるため）。

使い方: python3 tools/embed_stores.py
"""
import json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, "data", "stores.json")
HTML = os.path.join(ROOT, "web", "index.html")
CODE = {"yodobashi": "y", "bic": "b", "yamada": "m", "edion": "e"}

def build():
    with open(DATA, encoding="utf-8") as f:
        d = json.load(f)
    rows = [[CODE.get(s["chain"], s["chain"]), s["pref"], s["name"]] for s in d["stores"]]
    return json.dumps(rows, ensure_ascii=False, separators=(",", ":"))

def main():
    payload = build()
    block = '<script type="application/json" id="stores-json">%s</script>' % payload
    with open(HTML, encoding="utf-8") as f:
        html = f.read()
    pat = re.compile(r'<script type="application/json" id="stores-json">.*?</script>', re.S)
    if pat.search(html):
        html = pat.sub(lambda m: block, html, count=1)
    else:
        marker = "<script>\n"
        idx = html.index(marker)
        html = html[:idx] + block + "\n\n" + html[idx:]
    with open(HTML, "w", encoding="utf-8") as f:
        f.write(html)
    print("embedded", len(payload), "bytes")

if __name__ == "__main__":
    main()
