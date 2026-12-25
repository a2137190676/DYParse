# -*- coding: utf-8 -*-
import json
import requests

KEY = "bc0c0e92c3340d3b7df38c478851c366d9a9ec225448d86db47de67967eeb00d"
BASE = "https://api.zhcnli.cn/API/comment.php"

TARGETS = [
    ("已知可通作品(16条)", "7718046459685868721"),
    ("带图评论作品", "7717249077532296299"),
]

for label, aid in TARGETS:
    print("=" * 60)
    print(label, aid)
    try:
        r = requests.get(BASE, params={
            "apikey": KEY, "aweme_id": aid, "count": "50", "expand": "2"
        }, timeout=(5, 30), headers={"Accept": "application/json"})
        d = r.json()
    except Exception as e:
        print("  请求失败:", repr(e))
        continue
    print("  code=%s msg=%s" % (d.get("code"), d.get("msg")))
    data = d.get("data")
    if not isinstance(data, dict):
        print("  data 非对象:", str(data)[:100])
        continue
    cs = data.get("comments") or []
    print("  total=%s n=%s" % (data.get("total"), len(cs)))
    if not cs:
        continue
    keys = set()
    for c in cs:
        keys.update(c.keys())
    print("  字段全集:", sorted(keys))
    n_img = 0
    n_vid = 0
    sample_img = None
    for c in cs:
        im = c.get("images") or []
        vd = c.get("videos") or []
        if im:
            n_img += 1
            if sample_img is None:
                sample_img = (c.get("text", "")[:40], im)
        if vd:
            n_vid += 1
    print("  带 images 的评论数:", n_img, " 带 videos:", n_vid)
    if sample_img:
        print("  图片样本 text:", sample_img[0])
        print("  图片样本结构:", json.dumps(sample_img[1], ensure_ascii=False)[:1200])