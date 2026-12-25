# -*- coding: utf-8 -*-
import json

d = json.load(open('/sdcard/dycmt_debug.json'))
cs = d.get('comments') or []
print('status_code=', d.get('status_code'), ' total=', d.get('total'),
      ' n=', len(cs), ' cursor=', d.get('cursor'))

# 字段全集
keys = set()
for c in cs:
    keys.update(c.keys())
print('字段全集:', sorted(keys))

# 图片字段核对
n_il = 0
sample_il = None
for c in cs:
    il = c.get('image_list') or []
    iol = c.get('image_origin_list') or []
    im = c.get('images') or []
    if il or iol:
        n_il += 1
        if sample_il is None:
            sample_il = (c.get('text', '')[:30], il, iol)
print('带 image_list/image_origin_list 的评论数:', n_il)
if sample_il:
    print('样本 text:', sample_il[0])
    print('image_list:', json.dumps(sample_il[1], ensure_ascii=False)[:900])
    print('image_origin_list:', json.dumps(sample_il[2], ensure_ascii=False)[:400])

# 表情字段核对
n_emoji = 0
sample_emoji = None
for c in cs:
    te = c.get('text_extra') or []
    for t in te:
        el = t.get('emoji_list') or []
        if el:
            n_emoji += 1
            if sample_emoji is None:
                sample_emoji = (c.get('text', '')[:40], el)
            break
print('带 emoji_list 的评论数:', n_emoji)
if sample_emoji:
    print('样本 text:', sample_emoji[0])
    print('emoji_list:', json.dumps(sample_emoji[1], ensure_ascii=False)[:800])

# 找一条 text 里有 [xx] 的，看它的 text_extra 到底是什么
for c in cs:
    t = c.get('text') or ''
    if '[' in t and ']' in t:
        print('\n=== text 含 [xx] 的评论 ===')
        print('text:', t[:80])
        print('text_extra:', json.dumps(c.get('text_extra'), ensure_ascii=False)[:1200])
        break

# sticker 相关字段扫描
print('\n=== 所有含 sticker/emoji 关键字的字段 ===')
allkeys = set()
def walk(o, prefix=''):
    if isinstance(o, dict):
        for k, v in o.items():
            kk = prefix + '.' + k if prefix else k
            low = k.lower()
            if 'emoji' in low or 'sticker' in low or 'stick' in low:
                allkeys.add(kk)
            if isinstance(v, (dict, list)):
                walk(v, kk)
    elif isinstance(o, list):
        for x in o[:3]:
            walk(x, prefix)
walk(cs)
for k in sorted(allkeys):
    print(' ', k)