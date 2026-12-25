#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Gitee 大文件推送：base64 放进请求体，不走命令行参数（避免 Argument list too long）"""
import base64, json, sys, urllib.request

TOKEN = open("/storage/emulated/0/Download/gitee_token.txt").read().strip()
API = "https://gitee.com/api/v5/repos/adaaixianzun/dyparse/contents"
MSG = "v2.1.7: 画质直链分档分卡 + 背景音乐直链 + 下载性能 + 网易云音乐"

def api_req(url, payload, method):
    data = json.dumps(payload).encode()
    r = urllib.request.Request(url, data=data, method=method,
        headers={"Content-Type": "application/json",
                 "User-Agent": "DYParse-push"})
    try:
        with urllib.request.urlopen(r, timeout=300) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")

def push(path):
    code, txt = api_req(API + "/" + path + "?access_token=" + TOKEN, {}, "GET")
    sha = ""
    if code == 200:
        try:
            sha = json.loads(txt).get("sha", "")
        except Exception:
            pass
    b64 = base64.b64encode(open(path, "rb").read()).decode()
    payload = {"access_token": TOKEN, "content": b64, "message": MSG, "branch": "master"}
    if sha:
        payload["sha"] = sha
    method = "PUT" if sha else "POST"
    code, txt = api_req(API + "/" + path, payload, method)
    try:
        d = json.loads(txt)
        status = "OK " + str(d.get("commit", {}).get("sha", "?"))[:10]
    except Exception:
        status = "FAIL http=%d %s" % (code, txt[:120])
    print(path, status)

for f in sys.argv[1:]:
    push(f)
