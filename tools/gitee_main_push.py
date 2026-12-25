# -*- coding: utf-8 -*-
# Gitee 补推 MainActivity.java 分片（raw 主下发版本）
import base64, json, time, urllib.request, urllib.error

ROOT = '/storage/emulated/0/MT2/mcp/DYParse'
TOKEN = open('/storage/emulated/0/Download/gitee_token.txt', encoding='utf-8').read().strip()
API = 'https://gitee.com/api/v5/repos/adaaixianzun/dyparse/contents/'

def req_json(url, method='GET', payload=None, timeout=300):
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
        print('GET ERR', rel, e.code)
    return None

def push_bytes(rel, data, msg):
    sha = get_sha(rel)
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
        print('OK', rel, '->', j.get('commit', {}).get('sha', '')[:8], 'bytes:', len(data))
        return True
    except urllib.error.HTTPError as e:
        print('PUT ERR', rel, e.code, e.read().decode('utf-8')[:200])
        return False

src = open(ROOT + '/java/com/re/douyinparse/MainActivity.java', 'rb').read()
print('MainActivity.java 本地字节:', len(src))
part1 = src[:716800]
part2 = src[716800:]
print('part1:', len(part1), 'part2:', len(part2))
ok = push_bytes('java/com/re/douyinparse/MainActivity.java.part1', part1, 'v2.1.6: raw-first update source')
time.sleep(5)
if ok:
    ok = push_bytes('java/com/re/douyinparse/MainActivity.java.part2', part2, 'v2.1.6: raw-first update source (part2)')
print('DONE', ok)