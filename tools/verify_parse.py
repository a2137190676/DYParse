import json
# 用 App 内真实 MWEB 响应（yt_mweb_debug.json）模拟修复后的 Java parse 逻辑
d=json.load(open('/sdcard/yt_mweb_debug.json'))
sd=d.get('streamingData') or {}
formats=sd.get('formats') or []
adaptive=sd.get('adaptiveFormats') or []
items=formats+adaptive
print('formats=%d adaptive=%d'%(len(formats),len(adaptive)))
bestVideo=''; bestScore=-1; bestH=0; bestItag=0
for o in items:
    t=o.get('type','') or o.get('mimeType','')   # ★ type 兜底（本次修复点）
    url=o.get('url','')
    if not url.startswith('http'): continue
    hasN=('&n=' in url) or ('?n=' in url)
    ipBound=('ip=' in url) and ('local=true' not in url)
    br=int(o.get('bitrate',0) or 0)
    if t.startswith('video'):
        mp4='mp4' in t
        h=o.get('height',0) or 0
        score=br+(5000000 if mp4 else 0)+(0 if hasN else 500000000)-(400000000 if ipBound else 0)
        print('候选 itag=%s %s br=%d h=%dp hasN=%s ipBound=%s score=%d'%(
            o.get('itag'),t[:22],br,h,hasN,ipBound,score))
        if score>bestScore:
            bestScore=score; bestVideo=url; bestH=h; bestItag=o.get('itag')
print('=== 结果 ===')
print('选中 itag=%s h=%dp'%(bestItag,bestH))
print('url头:',bestVideo[:120])