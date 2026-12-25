# -*- coding: utf-8 -*-
# 慢节奏逐文件推送源码到 Gitee master（每文件间隔 3 秒）
import base64, json, time, urllib.request, urllib.error

ROOT = '/storage/emulated/0/MT2/mcp/DYParse'
TOKEN = open('/storage/emulated/0/Download/gitee_token.txt', encoding='utf-8').read().strip()
API = 'https://gitee.com/api/v5/repos/adaaixianzun/dyparse/contents/'

# 文件 -> 提交信息
FILES = [
    ('AndroidManifest.xml', 'v2.1.6: xn popup provider + version 2010600'),
    ('build.sh', 'v2.1.6: pack classes2.dex + assets'),
    ('java/com/re/douyinparse/MainActivity.java', 'v2.1.6: xn update dialog + tg group'),
    ('version.json', 'v2.1.6 force update'),
    ('CHANGELOG.md', 'v2.1.6 changelog'),
    ('README.md', 'v2.1.6 readme'),
    ('assets/xn_popup.txt', 'v2.1.6 popup config'),
    ('tools/xn_popup_classes.dex', 'xn popup dex for build'),
]

def api(path):
    with urllib.request.urlopen(API + path, timeout=60) as r:
        return json.loads(r.read().decode('utf-8'))

def push(rel, msg):
    try:
        sha = api(rel + '?access_token=' + TOKEN).get('sha', '')
    except urllib.error.HTTPError as e:
        if e.code == 404:
            sha = ''
        else:
            print('GET ERR', rel, e.code); return False
    data = open(ROOT + '/' + rel, 'rb').read()
    payload = json.dumps({
        'access_token': TOKEN,
        'content': base64.b64encode(data).decode('ascii'),
        'message': msg,
        'sha': sha,
    }).encode('utf-8')
    req = urllib.request.Request(API + rel, data=payload, method='PUT',
                                 headers={'Content-Type': 'application/json;charset=UTF-8'})
    try:
        with urllib.request.urlopen(req, timeout=180) as r:
            j = json.loads(r.read().decode('utf-8'))
            print('OK', rel, '->', j.get('commit', {}).get('sha', '')[:8])
            return True
    except urllib.error.HTTPError as e:
        print('PUT ERR', rel, e.code, e.read().decode('utf-8')[:150])
        return False

for rel, msg in FILES:
    ok = push(rel, msg)
    if not ok:
        print('ABORT at', rel)
        break
    time.sleep(3)
print('DONE')