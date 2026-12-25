# -*- coding: utf-8 -*-
import json
import requests

KEY = "bc0c0e92c3340d3b7df38c478851c366d9a9ec225448d86db47de67967eeb00d"
BASE = "https://api.zhcnli.cn/API/comment.php"

r = requests.get(BASE, params={
    "apikey": KEY,
    "aweme_id": "7718046459685868721",
    "count": "50",
    "expand": "2",
}, timeout=(5, 30), headers={"Accept": "application/json"})
d = r.json()
data = d.get("data") or {}
cs = data.get("comments") or []
print("total=%s count=%s n=%s" % (data.get("total"), data.get("count"), len(cs)))

# 打印第一条完整字段（不截断）
if cs:
    print("\n=== 第1条 完整 JSON ===")
    print(json.dumps(cs[0], ensure_ascii=False, indent=2))

# 找带表情的评论，看有没有额外字段
print("\n=== 含 [xx] 表情的评论字段名对比 ===")
for c in cs:
    t = c.get("text") or ""
    if "[" in t and "]" in t:
        print("text:", t[:60])
        print("keys:", sorted(c.keys()))
        for k in ("text_extra", "emoji", "emojis", "stickers", "rich_text"):
            if k in c:
                print("  %s = %s" % (k, json.dumps(c[k], ensure_ascii=False)[:400]))
        break

# 找带图片的评论
print("\n=== 含 images 的评论 ===")
for c in cs:
    im = c.get("images") or []
    if im:
        print("text:", (c.get("text") or "")[:40])
        print("images:", json.dumps(im, ensure_ascii=False)[:600])
        break
else:
    print("（本作品评论无图片）")

# 找带 videos 的
print("\n=== 含 videos 的评论 ===")
for c in cs:
    v = c.get("videos") or []
    if v:
        print("videos:", json.dumps(v, ensure_ascii=False)[:600])
        break
else:
    print("（本作品评论无视频）")