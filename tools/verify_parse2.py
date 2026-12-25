import json, re
# 模拟修复后的 Java jarrArr + parse 逻辑，用 App 内真实响应验证
raw=open('/sdcard/yt_mweb_debug.json','r',encoding='utf-8').read()
print('raw len:',len(raw))

def jarr_arr(key):  # 模拟 jarrArr: 找 "key":[
    pat='"%s":['%key
    p=raw.find(pat)
    if p<0: return ''
    c=raw.find('[',p)
    depth=0; inq=False; esc=False
    for i in range(c,len(raw)):
        ch=raw[i]
        if inq:
            if esc: esc=False
            elif ch=='\\': esc=True
            elif ch=='"': inq=False
        else:
            if ch=='"': inq=True
            elif ch=='[': depth+=1
            elif ch==']':
                depth-=1
                if depth==0: return raw[c+1:i]
    return ''

def split_objs(arr):  # 模拟 splitObjs
    out=[]; depth=0; inq=False; esc=False; start=-1
    for i,ch in enumerate(arr):
        if inq:
            if esc: esc=False
            elif ch=='\\': esc=True
            elif ch=='"': inq=False
            continue
        if ch=='"': inq=True
        elif ch=='{':
            if depth==0: start=i
            depth+=1
        elif ch=='}':
            depth-=1
            if depth==0 and start>=0:
                out.append(arr[start:i+1]); start=-1
    return out

def jget(o,key):
    p=o.find('"%s"'%key)
    if p<0: return ''
    c=o.find(':',p+len(key)+2)
    if c<0: return ''
    i=c+1
    while i<len(o) and o[i] in ' \t': i+=1
    if i>=len(o) or o[i]!='"': return ''
    i+=1; b=''
    while i<len(o):
        ch=o[i]
        if ch=='\\':
            i+=1
            if i<len(o): b+=o[i]; i+=1
            continue
        if ch=='"': break
        b+=ch; i+=1
    return b

fmt=jarr_arr('formats')
print('formats 数组体长度:',len(fmt))
objs=split_objs(fmt)
print('formats 条目数:',len(objs))
for o in objs:
    t=jget(o,'type') or jget(o,'mimeType')
    url=jget(o,'url')
    print('  itag=%s type=%s url=%s'%(jget(o,'itag'),t[:40],url[:60]))
print('=== adaptiveFormats ===')
adp=jarr_arr('adaptiveFormats')
print('adaptive 长度:',len(adp),'条目:',len(split_objs(adp)))