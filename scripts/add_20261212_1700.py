import json, shutil, io

PATHS = ["data/campaigns.json", "app/src/main/assets/data/campaigns.json"]

new = [
    {
        "id": "furuhonichiba-ichikawakouka-30th-20261214",
        "title": "ポケカ 30th CELEBRATION 1BOX（¥7,200／古本市場 市川鬼高店・LivePocket抽選）",
        "store": "古本市場",
        "type": "抽選",
        "url": "https://livepocket.jp/e/18de11m",
        "note": "受付12/12(土)10:00〜12/14(月)22:00。LivePocket会員登録のみで申込¥0（抽選）。当選すると1BOXを¥7,200で購入、受取は12/21(月)〜12/23(水)に店頭（当選QR＋現住所記載の顔写真付き本人確認書類の原本必須、シュリンク外し渡し）。当落は12/15〜12/21。千葉県市川市・松戸から約10kmの近場。30th BOXはシュリンクなしでも買取¥15,800前後（定価比+¥8,600）。",
        "apply_start": "2026-12-12",
        "apply_end": "2026-12-14",
        "result_date": "2026-12-21",
        "date": "2026-12-12",
        "applied_by_pickle": True,
        "applied_note": "12/12 17:20 LivePocketで申込完了（注文番号1072383418・¥0）",
    },
    {
        "id": "furuhonichiba-ichikawakouka-30thcardset-20261214",
        "title": "ポケカ 30th CELEBRATION カードセット9種セット（¥10,800／古本市場 市川鬼高店・LivePocket抽選）",
        "store": "古本市場",
        "type": "抽選",
        "url": "https://livepocket.jp/e/26decsat11",
        "note": "受付12/12(土)10:00〜12/14(月)22:00。申込¥0（抽選）・1人1回。当選すると9種セットを¥10,800で購入、受取は12/24(木)〜12/26(土)に店頭（当選QR＋現住所記載の顔写真付き本人確認書類の原本、学生証は不可）。当落は12/15〜12/21。カードセット9種は買取約¥13,500（+¥2,700）。千葉県市川市の近場。",
        "apply_start": "2026-12-12",
        "apply_end": "2026-12-14",
        "result_date": "2026-12-21",
        "date": "2026-12-12",
        "applied_by_pickle": True,
        "applied_note": "12/12 17:24 LivePocketで申込完了（注文番号1072383834・¥0）",
    },
    {
        "id": "torekaace-kasukabe-30th-20261213",
        "title": "ポケカ 30th CELEBRATION 1BOX（¥7,200／トレカエース春日部店・LivePocket抽選）",
        "store": "トレカエース",
        "type": "抽選",
        "url": "https://livepocket.jp/e/vbaf0",
        "note": "受付12/12(土)9:00〜12/13(日)23:00。申込¥0（抽選）・1人1回。当選すると1BOXを¥7,200で購入、購入は12/17(木)〜12/18(金)に店頭（運転免許証またはマイナンバーカード、シュリンク外し渡し）。当落発表12/14。埼玉県春日部市・松戸から約25kmの近場。",
        "apply_start": "2026-12-12",
        "apply_end": "2026-12-13",
        "result_date": "2026-12-14",
        "date": "2026-12-12",
        "applied_by_pickle": True,
        "applied_note": "12/12 17:28 LivePocketで申込完了（注文番号1072384196・¥0）",
    },
    {
        "id": "tsutaya-tatsumidai-30th-20261213",
        "title": "ポケカ 30th CELEBRATION 1BOX 再入荷分（¥7,200／TSUTAYA辰巳台店・LivePocket抽選）",
        "store": "TSUTAYA",
        "type": "抽選",
        "url": "https://livepocket.jp/e/xry3d",
        "note": "受付12/12(土)9:00〜12/13(日)22:00。申込¥0（抽選）・1人1BOX。当選すると1BOXを¥7,200で購入、購入は12/18(金)9:00〜12/21(月)22:00に店頭のみ（顔写真付き本人確認書類、シュリンク＆テープ外し渡し）。当落発表12/14〜12/15予定。千葉県市川市辰巳台・松戸から約10kmの近場。",
        "apply_start": "2026-12-12",
        "apply_end": "2026-12-13",
        "result_date": "2026-12-15",
        "date": "2026-12-12",
        "applied_by_pickle": True,
        "applied_note": "12/12 17:32 LivePocketで申込完了（注文番号1072384478・¥0）",
    },
    {
        "id": "furuhonichiba-hasuda-30thcardset-20261213",
        "title": "ポケカ 30th CELEBRATION カードセット9種セット（¥10,800／古本市場 蓮田店・LivePocket抽選）",
        "store": "古本市場",
        "type": "抽選",
        "url": "https://livepocket.jp/e/oiaub",
        "note": "受付〜12/13(日)22:00。申込¥0（抽選）・1人1回。当選すると9種セットを¥10,800で購入、購入は12/19(土)〜12/20(日)に店頭（抽選QR＋現住所入りの顔写真付き本人確認書類）。埼玉県蓮田市・松戸から約35kmの近場。カードセット9種は買取約¥13,500（+¥2,700）。",
        "apply_start": "2026-12-11",
        "apply_end": "2026-12-13",
        "date": "2026-12-12",
        "applied_by_pickle": True,
        "applied_note": "12/12 17:36 LivePocketで申込完了（注文番号1072384881・¥0）",
    },
    {
        "id": "torekaace-deiztown-tsukuba-30th-20261213",
        "title": "ポケカ 30th CELEBRATION 1BOX（¥7,200／トレカエース TSUTAYAデイズタウンつくば・LivePocket抽選）",
        "store": "トレカエース",
        "type": "抽選",
        "url": "https://livepocket.jp/e/g76ar",
        "note": "受付12/12(土)10:00〜12/13(日)22:00。申込¥0（抽選）・1人1回。当選すると1BOXを¥7,200で購入、購入は12/19(土)〜12/20(日)に店頭のみ（当選QR＋運転免許証またはマイナンバーカード、シュリンク外し渡し）。当落発表12/20予定。茨城県つくば市・松戸から約40kmの近場。",
        "apply_start": "2026-12-12",
        "apply_end": "2026-12-13",
        "result_date": "2026-12-20",
        "date": "2026-12-12",
        "applied_by_pickle": True,
        "applied_note": "12/12 17:40 LivePocketで申込完了（注文番号1072384981・¥0）",
    },
    {
        "id": "fewmany-shinjuku-30thcardset-20261213",
        "title": "ポケカ 30th CELEBRATION カードセット 抽選3種（FEWMANY 新宿マルイアネックス店・LivePocket抽選）",
        "store": "FEWMANY",
        "type": "抽選",
        "url": "https://livepocket.jp/e/o3bnd",
        "note": "受付12/13(日)11:00〜20:00の1日だけ。申込¥0（抽選）。カードセット3種（ナエトル・ヒコザル・ポッチャマ／ツタージャ・ポカブ・ミジュマル／ハリマロン・フォッコ・ケロマツ）。当落12/15(火)予定、受取12/20(日)10:30〜20:00店頭。身分証はマイナンバーカード必須。東京都新宿区の近場。12/13 11:00以降に応募する。",
        "apply_start": "2026-12-13",
        "apply_end": "2026-12-13",
        "result_date": "2026-12-15",
        "date": "2026-12-12",
        "applied_by_pickle": False,
        "applied_note": "未応募：受付が12/13(日)11:00開始のため、12/13の巡回で応募する",
    },
]

for p in PATHS:
    d = json.load(open(p, encoding="utf-8"))
    ids = {c["id"] for c in d["campaigns"]}
    added = 0
    for c in new:
        if c["id"] in ids:
            continue
        d["campaigns"].insert(0, c)
        added += 1
    d["updated_at"] = "2026-12-12T17:45:00+09:00"
    with open(p, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(p, "added", added, "total", len(d["campaigns"]))
