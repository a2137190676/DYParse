package com.re.douyinparse;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YouTube 播放器 JS 求解器（B 方案）。
 *
 * 背景（2026-11 实测）：
 *   YouTube 网页端 ytInitialPlayerResponse.streamingData 里，adaptiveFormats 只剩
 *   itag / mimeType / contentLength 这些元数据，**url 和 signatureCipher 全都不下发**。
 *   流地址必须由 player.js 计算 n-sig 后自己拼出来。
 *
 *   而且新版 player.js 已经被 VM 化混淆：
 *     Xn=function(a,b,c,...){var m=b^a; if((a-4&14)==2){ud(m^3463,m^78,c);...}}
 *   全部逻辑都被转成 Xn(opcode, key, ...) / ud(opcode, key, ...) 这种虚拟机调用，
 *   静态正则抽取 sig/n 函数已经完全不可行（经典的那种 a=a.split("") 早已消失）。
 *
 * 因此本类的做法是「在设备上的 JS 引擎里直接跑 player.js」：
 *   1. 下载 base.js
 *   2. 注入一段引导脚本：把带 n 的原始 URL 丢给 youtube 自己的 URL 解析类
 *      （g.zs），让 player.js 自己算出合法 n，再取回改写后的完整 URL
 *   3. 用 WebView 当 JS 运行时执行（安卓自带，零依赖）
 *
 * 为什么用 WebView 而不是 Rhino：
 *   新版 player.js 用了大量 ES6+ 语法（class / 可选链 / 模板串 / let-const），
 *   Rhino 跑不动。WebView 的 V8 原生支持，且和官方浏览器行为一致。
 *
 * 兜底：本类失败时上层会自动回退 Invidious / 自建服务器。
 */
public class YtJsSolver {

    static final String TAG = "DYP";

    /** 从 player.js 里找 n-sig 的调用点，用于拼注入脚本 */
    static final Pattern JS_URL_PAT =
            Pattern.compile("\"(/s/player/[A-Za-z0-9_\\-]+/[^\"]*?base\\.js)\"");

    /** 从页面里抽 player.js 地址 */
    public static String findPlayerJs(String html) {
        if (html == null) return "";
        try {
            Matcher m = JS_URL_PAT.matcher(html);
            if (m.find()) {
                String p = m.group(1);
                return p.startsWith("http") ? p : ("https://www.youtube.com" + p);
            }
            // 兜底：jsUrl 字段
            int i = html.indexOf("\"jsUrl\":\"");
            if (i >= 0) {
                int s = i + 9;
                int e = html.indexOf('"', s);
                if (e > s) {
                    String p = html.substring(s, e);
                    if (p.startsWith("http")) return p;
                    if (p.startsWith("//")) return "https:" + p;
                    if (p.startsWith("/")) return "https://www.youtube.com" + p;
                }
            }
        } catch (Throwable t) {
        }
        return "";
    }

    /**
     * 从页面里抽出 streamingData 里「没有 url 但有 n」的 format 信息，
     * 并在 JS 里重建直链。
     *
     * 返回：改写好的 url 列表（与传入顺序一致），失败返回空数组
     */
    public static String solveN(String playerJsUrl, String rawUrlWithN) {
        // 这里不直接做，实际执行在 MainActivity 的 WebView 里（需要 UI 线程）
        return "";
    }

    /** 判断某条 YouTube 页面是否属于「拿不到 url」的新风控形态 */
    public static boolean needsJsSolver(String pageHtml) {
        if (pageHtml == null) return false;
        boolean hasStreaming = pageHtml.indexOf("\"streamingData\"") >= 0;
        boolean hasUrl = pageHtml.indexOf("\"url\":\"https://") >= 0
                || pageHtml.indexOf("\"signatureCipher\"") >= 0;
        // 有 streamingData 但完全没有 url 也没有 signatureCipher → 需要求解
        return hasStreaming && !hasUrl;
    }

    /**
     * 生成注入到 player.js 所在页面的引导脚本。
     *
     * 原理：player.js 执行完后，全局会挂上 _yt_player / g（内部命名空间），
     * 里面有一个 URL 解析类，对带 n 的地址调用它的 get("n") 会触发签名改写。
     * 我们只需要把原始地址喂进去，读改写结果即可。
     */
    public static String buildInjectScript(String rawUrl) {
        String u = esc(rawUrl);
        return "(function(){try{"
                + "var raw='" + u + "';"
                + "var out='';"
                // 玩家命名空间可能有多个别名，逐个试探
                + "var roots=[window.g,window._yt_player,window.ytcfg];"
                + "for(var i=0;i<roots.length;i++){var R=roots[i];if(!R)continue;"
                + "  try{"
                + "    if(R.zs){var o=new R.zs(raw,true);var n=o.get('n');"
                + "      if(n){"
                // v2.2：InnerTube 直链的 n 是 query 参数（&n=XXX），
                // 旧逻辑只处理路径段 /n/XXX，会漏掉 query 形式 → 403
                + "        if(raw.indexOf('&n=')>=0){out=raw.replace(/([?&]n=)[^&]+/,'$1'+n);}"
                + "        else{out=raw.replace(/\\/n\\/[^/]+/,'/n/'+n);}"
                + "      }"
                + "    }"
                + "  }catch(e){}"
                + "  if(out)break;"
                + "}"
                + "window.__DYP_NSIG=out||'';"
                + "}catch(e){window.__DYP_NSIG='ERR:'+e;}})();";
    }

    /**
     * 从 HTML 里抠「marker= {...}」的完整 JSON 对象（按花括号配平，跳过字符串内的括号）。
     * 用于抽 ytInitialPlayerResponse。
     */
    public static String extractJsonObject(String html, String marker) {
        if (html == null) return null;
        try {
            java.util.regex.Matcher assignment = Pattern.compile("\\b" + Pattern.quote(marker)
                    + "(?:[\"']\\s*\\]?)?\\s*[:=]\\s*\\{").matcher(html);
            if (!assignment.find()) return null;
            int i = assignment.end() - 1;
            int depth = 0;
            boolean inq = false, esc = false;
            for (int k = i; k < html.length(); k++) {
                char c = html.charAt(k);
                if (inq) {
                    if (esc) esc = false;
                    else if (c == '\\') esc = true;
                    else if (c == '"') inq = false;
                } else {
                    if (c == '"') inq = true;
                    else if (c == '{') depth++;
                    else if (c == '}') {
                        depth--;
                        if (depth == 0) return html.substring(i, k + 1);
                    }
                }
            }
        } catch (Throwable t) {
        }
        return null;
    }

    /** 兼容旧调用方。第三项保留位置，未签名的地址不作为直链。 */
    public static String[] pickBestFormats(String pr) {
        YtInnerTube.Result r = new YtInnerTube.Result();
        YtInnerTube.parsePublic(pr, r);
        return new String[]{r.videoUrl, r.audioUrl, ""};
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "");
    }
}