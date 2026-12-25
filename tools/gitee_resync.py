# -*- coding: utf-8 -*-
# Gitee 慢节奏：删 assets 两文件 + 推 Manifest + MainActivity.java 分片
import base64, json, time, urllib.request, urllib.error

ROOT = '/storage/emulated/0/MT2/mcp/DYParse'
TOKEN = open('/storage/emulated/0/Download/gitee_token.txt', encoding='utf-8').read().strip()
API = 'https://gitee.com/api/v5/repos/adaaixianzun/dyparse/contents/'

def req_json(url, method='GET', payload=None, timeout=180):
    r = urllib.request.Request(url, data=payload, method=method,
                               headers={'Content-Type': 'application/json;charset=UTF-8'})
    with urllib.request.urlopen(r, timeout=timeout) as resp:
        return json.loads(resp.read().decode('utf-8'))

def get_sha(rel):
    try:
        d = req_json(API + rel + '?access_token=' + TOKEN, timeout=60)
        if isinstance(d, dict) and d.get('sha'):
            return d['sha']
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        print('GET ERR', rel, e.code)
    return None

def delete(rel, msg):
    sha = get_sha(rel)
    if not sha:
        print('SKIP(不存在)', rel)
        return True
    payload = json.dumps({'access_token': TOKEN, 'message': msg, 'sha': sha}).encode('utf-8')
    try:
        req_json(API + rel, method='DELETE', payload=payload, timeout=120)
        print('OK DELETE', rel)
        return True
    except urllib.error.HTTPError as e:
        print('DEL ERR', rel, e.code, e.read().decode('utf-8')[:150])
        return False

def push(rel, msg):
    sha = get_sha(rel)
    data = open(ROOT + '/' + rel, 'rb').read()
    payload = {
        'access_token': TOKEN,
        'content': base64.b64encode(data).decode('ascii'),
        'message': msg,
    }
    if sha:
        payload['sha'] = sha
    body = json.dumps(payload).encode('utf-8')
    try:
        j = req_json(API + rel, method='PUT', payload=body, timeout=300)
        print('OK', rel, '->', j.get('commit', {}).get('sha', '')[:8])
        return True
    except urllib.error.HTTPError as e:
        print('PUT ERR', rel, e.code, e.read().decode('utf-8')[:150])
        return False

# 1) 删 Gitee 上的 assets 弹窗文件
ok = delete('assets/xn_popup.txt', 'remove local fallback popup')
time.sleep(5)
if ok:
    ok = delete('assets/xn_icon.png', 'remove local fallback icon')
time.sleep(5)

# 2) 推 Manifest（已删 provider）
if ok:
    ok = push('AndroidManifest.xml', 'v2.1.6: remove xn popup provider, raw-first update')
time.sleep(5)

# 3) MainActivity.java 分片（raw 主下发改动）
if ok:
    src = open(ROOT + '/java/com/re/douyinparse/MainActivity.java', 'rb').read()
    part1 = src[:716800]
    part2 = src[716800:]
    ok = push('java/com/re/douyinparse/MainActivity.java.part1', 'v2.1.6: raw-first update source')
    time.sleep(5)
    if ok:
        ok = push('java/com/re/douyinparse/MainActivity.java.part2', 'v2.1.6: raw-first update source (part2)')
print('DONE', ok)