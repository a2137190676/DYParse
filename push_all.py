#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""DYParse 脱敏推送（Gitee + GitHub 通用）。
- secret 类（Wxsph/Qishui/Doubao/CxzMusic/ZhcnSecret）一律推 secret_src/ 的 .empty 占位版
- payload 走临时文件，不经过命令行参数（大文件 CHANGELOG.md 不会炸）
- 用法：python3 push_all.py gitee [每文件间隔秒]   /  python3 push_all.py github [每文件间隔秒]
"""
import base64, json, os, sys, time, urllib.request, urllib.error

ROOT = "/storage/emulated/0/MT2/mcp/DYParse"

CFGS = {
    "gitee": {
        "token_file": "/storage/emulated/0/Download/gitee_token.txt",
        "owner": "adaaixianzun", "repo": "dyparse", "branch": "master",
        "api": "https://gitee.com/api/v5/repos/adaaixianzun/dyparse",
    },
    "github": {
        "token_file": "/storage/emulated/0/Download/github_token.txt",
        "owner": "a2137190676", "repo": "DYParse", "branch": "main",
        "api": "https://api.github.com/repos/a2137190676/DYParse",
    },
}

# 真版密钥类：推送时用 secret_src/ 里的 .empty 占位版替代
SECRET_BASES = ["WxsphSecret", "QishuiSecret", "DoubaoSecret", "CxzMusicSecret", "ZhcnSecret"]
# tools 里不上仓库的脚本（含服务器信息 / 公开 AIza key）
SKIP_TOOL_PREFIX = ("deploy_", "srv_probe", "probe_", "push_api.py")

MSG = os.environ.get("GIT_MSG", "v2.2.1: 画质选择下载生效+触感开关+X解析误报修复+下载双份修复")


def req(url, data=None, method="GET", headers=None, timeout=180):
    h = {"User-Agent": "DYParse-release", "Accept": "application/json"}
    if headers:
        h.update(headers)
    body = None
    if data is not None:
        body = data if isinstance(data, bytes) else json.dumps(data).encode()
        h.setdefault("Content-Type", "application/json")
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")


class Pusher:
    def __init__(self, plat, gap):
        cfg = CFGS[plat]
        self.plat = plat
        self.gap = gap
        self.tok = open(cfg["token_file"]).read().strip()
        self.api = cfg["api"]
        self.branch = cfg["branch"]
        self.hdr = {"Authorization": "token " + self.tok}

    def get_sha(self, path):
        code, txt = req(self.api + "/contents/" + path + "?ref=" + self.branch, headers=self.hdr)
        try:
            d = json.loads(txt)
            return d.get("sha", "") if isinstance(d, dict) else ""
        except Exception:
            return ""

    def push_file(self, lf, rf):
        """lf=本地文件 rf=远程路径。返回 (ok, note)"""
        # 脱敏：secret 类用 .empty 占位版
        base = os.path.basename(lf)
        if base.endswith(".java") and base[:-5] in SECRET_BASES:
            src = os.path.join(ROOT, "secret_src", base[:-5] + ".java.empty")
            if os.path.isfile(src):
                lf = src
            else:
                print("  !! no empty for %s, skip" % base)
                return False, "no-empty"
        data = open(lf, "rb").read()
        b64 = base64.b64encode(data).decode()
        sha = self.get_sha(rf)
        if self.plat == "gitee":
            payload = {"access_token": self.tok, "content": b64, "message": MSG, "branch": self.branch}
            url = self.api + "/contents/" + rf
            if sha:
                payload["sha"] = sha
            code, txt = req(url, payload, "PUT")
        else:
            payload = {"message": MSG + ": " + rf, "content": b64, "branch": self.branch}
            if sha:
                payload["sha"] = sha
            url = self.api + "/contents/" + rf
            code, txt = req(url, payload, "PUT", headers=self.hdr)
        try:
            d = json.loads(txt)
            if "commit" in d or "content" in d:
                print("  OK  %s  http=%d" % (rf, code))
                return True, "ok"
            print("  ERR %s  http=%d  %s" % (rf, code, str(d.get("message", ""))[:100]))
            return False, str(d.get("message", ""))[:100]
        except Exception:
            print("  ERR %s  http=%d  %s" % (rf, code, txt[:120]))
            return False, "parse"

    def run(self, files):
        ok = fail = 0
        for lf, rf in files:
            if not os.path.isfile(lf):
                print("  MISS %s" % lf)
                fail += 1
                continue
            good, note = self.push_file(lf, rf)
            if good:
                ok += 1
            else:
                fail += 1
            time.sleep(self.gap)
        print("=== 完成：OK=%d FAIL=%d ===" % (ok, fail))


def build_file_list():
    files = []
    # 文档与配置
    for f in ["README.md", "CHANGELOG.md", "version.json", "build.sh", ".gitignore",
              "CONTRIBUTING.md", "LICENSE", "AndroidManifest.xml", "fetch_libs.sh",
              "push_all.py"]:
        p = os.path.join(ROOT, f)
        if os.path.isfile(p):
            files.append((p, f))
    # java 源码（secret 类由 push_file 内部脱敏）
    jdir = os.path.join(ROOT, "java/com/re/douyinparse")
    for f in sorted(os.listdir(jdir)):
        if f.endswith(".java"):
            files.append((os.path.join(jdir, f), "java/com/re/douyinparse/" + f))
    # res
    rdir = os.path.join(ROOT, "res")
    for root, _, names in os.walk(rdir):
        for n in sorted(names):
            if n.endswith((".xml", ".png", ".webp")):
                p = os.path.join(root, n)
                files.append((p, os.path.relpath(p, ROOT)))
    # tools（py/sh，排除敏感脚本）
    tdir = os.path.join(ROOT, "tools")
    for n in sorted(os.listdir(tdir)):
        if not (n.endswith(".py") or n.endswith(".sh")):
            continue
        if n.startswith(SKIP_TOOL_PREFIX):
            print("  SKIP tools/%s（含服务器信息/公开key）" % n)
            continue
        files.append((os.path.join(tdir, n), "tools/" + n))
    return files


if __name__ == "__main__":
    plat = sys.argv[1] if len(sys.argv) > 1 else "gitee"
    gap = float(sys.argv[2]) if len(sys.argv) > 2 else 1.5
    files = build_file_list()
    print("=== %s 推送：%d 个文件，间隔 %.1fs ===" % (plat, len(files), gap))
    Pusher(plat, gap).run(files)