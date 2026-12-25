# -*- coding: utf-8 -*-
import json

d = json.load(open('/sdcard/dycmt_debug.json'))
cs = d.get('comments') or []

# decorated_emoji_info 样本
print('=== decorated_emoji_info 样本 ===')
n = 0
for c in cs:
    dei = c.get('decorated_emoji_info')
    if dei:
        n += 1
        if n <= 2:
            print('text:', (c.get('text') or '')[:40])
            print(json.dumps(dei, ensure_ascii=False, indent=1)[:1000])
print('命中数:', n)

# sticker 样本
print('\n=== sticker 样本 ===')
n = 0
for c in cs:
    st = c.get('sticker')
    if st:
        n += 1
        if n <= 2:
            print('text:', (c.get('text') or '')[:40])
            print(json.dumps(st, ensure_ascii=False, indent=1)[:1200])
print('命中数:', n)

# video_list 样本
print('\n=== video_list 样本 ===')
n = 0
for c in cs:
    vl = c.get('video_list') or []
    if vl:
        n += 1
        if n <= 1:
            print(json.dumps(vl, ensure_ascii=False, indent=1)[:900])
print('命中数:', n)

# reply_comment 里的结构
print('\n=== reply_comment 内有无 sticker/emoji ===')
n = 0
for c in cs:
    for rc in (c.get('reply_comment') or []):
        if rc.get('sticker') or rc.get('decorated_emoji_info'):
            n += 1
            if n <= 1:
                print(json.dumps({'sticker': rc.get('sticker'),
                                  'dei': rc.get('decorated_emoji_info')},
                                 ensure_ascii=False)[:600])
print('命中数:', n)