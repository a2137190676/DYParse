package com.re.douyinparse;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 主页「资料卡」抓取器（移植自 douyin_kuaishou_profile.py）。
 *
 * 原脚本思路（Python）：
 *   1) 带 Cookie 抓主页 HTML
 *   2) 用 HTMLParser 抽 &lt;meta og:*&gt; / &lt;title&gt;
 *   3) 再抽 &lt;script type="application/json"&gt; 里的内嵌 JSON
 *   4) 兜底找 RENDER_DATA / INITIAL_STATE / __NEXT_DATA__ / SSR_DATA 赋值块
 *   5) 递归遍历 JSON，按别名表抓昵称/简介/头像/粉丝/关注/获赞/作品数
 *
 * 实测（2026-12-18，本机）：
 *   · 快手 www.kuaishou.com/profile/xxx → 371KB、12 个 meta、无 JS 挑战 → 可用
 *   · 抖音 www.douyin.com/user/xxx      → 72KB 壳页，只有 1 个 meta、2 个 script，
 *                                         body 为空，返回的是 _$jsvmprt（字节跳动 JS 虚拟机保护）
 *                                         → 需要浏览器执行 JS 挑战，纯 HTTP 永远拿不到数据
 *
 * 所以本类定位是：
 *   · 快手 / 其它服务端渲染的主页 → 直接可用
 *   · 抖音 → 只能当「探活」，拿不到数据时如实返回 err，由上层决定改走 WebView
 *
 * 注意：本类只做资料卡（昵称/简介/头像/粉丝/作品数），
 *      不做作品列表，也没有翻页能力——原脚本同样没有。
 */
public class MetaProfileParser {

    static final String TAG = "DYP";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    static final int TIMEOUT_MS = 20000;
    static final int MAX_BYTES = 8 * 1024 * 1024;

    /** 抓取结果 */
    public static class Result {
        public boolean ok = false;
        public String requestedUrl = "";
        public String finalUrl = "";
        public String platform = "";
        public int httpStatus = 0;
        public String title = "";
        public String description = "";
        public String image = "";
        public String charset = "utf-8";
        public String err = "";
        /** 资料卡字段：nickname / signature / avatar / user_id / following / followers / likes / works */
        public final Map<String, String> profile = new LinkedHashMap<String, String>();
        /** 是否命中 JS 反爬壳（抖音 _\u0024jsvmprt） */
        public boolean jsChallenge = false;
    }

    /** 平台识别 */
    public static String identifyPlatform(String url){
        try{
            String h = new URL(url).getHost();
            if(h == null) return "未知";
            h = h.toLowerCase();
            if(h.contains("douyin")) return "抖音";
            if(h.contains("kuaishou") || h.endsWith("gifshow.com")) return "快手";
            return "未知";
        }catch(Throwable t){ return "未知"; }
    }

    /**
     * 抓主页资料卡。绝不抛异常。
     * @param cookie 可空；浏览器 Cookie header 形态（a=1; b=2）
     */
    public static Result parse(String url, String cookie){
        Result r = new Result();
        r.requestedUrl = url == null ? "" : url;
        r.platform = identifyPlatform(r.requestedUrl);
        try{
            if(url == null || url.length() < 8){ r.err = "链接为空"; return r; }
            String[] got = fetch(url, cookie);
            String html = got[0];
            r.finalUrl = got[1];
            r.httpStatus = parseInt(got[2], 0);
            r.charset = got[3];
            if(html == null || html.length() == 0){ r.err = "空响应"; return r; }

            // JS 反爬壳判定（抖音 _$jsvmprt / 空 body）
            if(html.indexOf("_$jsvmprt") >= 0 || isShellPage(html)){
                r.jsChallenge = true;
                r.err = "页面被 JS 反爬保护（需浏览器执行挑战），纯 HTTP 拿不到数据";
                Log.i(TAG, "METAPROF_JS_CHALLENGE url=" + r.requestedUrl
                        + " len=" + html.length());
                return r;
            }

            // 1) meta + title
            Map<String, String> meta = new LinkedHashMap<String, String>();
            String title = extractMetaAndTitle(html, meta);
            r.title = firstNonEmpty(meta.get("og:title"), meta.get("twitter:title"), title);
            r.description = firstNonEmpty(meta.get("og:description"), meta.get("description"),
                    meta.get("twitter:description"));
            r.image = firstNonEmpty(meta.get("og:image"), meta.get("twitter:image"));

            // 2) <script type="application/json"> 内嵌 JSON
            for(String js : extractJsonScripts(html)){
                Object o = safeParse(js);
                if(o != null) collectProfileFields(o, r.profile, 0);
            }

            // 3) 兜底：RENDER_DATA / INITIAL_STATE / __NEXT_DATA__ / SSR_DATA 赋值块
            if(r.profile.size() < 2){
                for(String blob : extractHydrationBlobs(html)){
                    Object o = safeParse(blob);
                    if(o != null) collectProfileFields(o, r.profile, 0);
                }
            }

            r.ok = r.profile.size() > 0 || r.title.length() > 0 || r.description.length() > 0;
            if(!r.ok){
                r.err = "未从返回的 HTML 中找到主页资料（可能需要登录或由前端动态加载）";
            }
            Log.i(TAG, "METAPROF ok=" + r.ok + " plat=" + r.platform
                    + " len=" + html.length() + " profileFields=" + r.profile.size()
                    + " title=" + (r.title == null ? "" : r.title));
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName() + ": " + t.getMessage();
            Log.i(TAG, "METAPROF_ERR " + t);
        }
        return r;
    }

    // ---------------- 抓取 ----------------

    /** @return {html, finalUrl, httpStatus, charset} */
    static String[] fetch(String url, String cookie){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(12000);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7");
            c.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*");
            if(cookie != null && cookie.trim().length() > 0){
                c.setRequestProperty("Cookie", cookie.trim());
            }
            int code = c.getResponseCode();
            in = (code >= 200 && code < 400) ? c.getInputStream() : c.getErrorStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if(in != null){
                byte[] buf = new byte[8192];
                int n; int got = 0;
                while((n = in.read(buf)) > 0){
                    bo.write(buf, 0, n);
                    got += n;
                    if(got > MAX_BYTES) break;
                }
            }
            String cs = "utf-8";
            try{
                String ct = c.getContentType();
                if(ct != null){
                    int i = ct.toLowerCase().indexOf("charset=");
                    if(i >= 0) cs = ct.substring(i + 8).trim();
                }
            }catch(Throwable t){}
            String html = new String(bo.toByteArray(), cs);
            String fin = c.getURL() == null ? url : c.getURL().toString();
            return new String[]{html, fin, String.valueOf(code), cs};
        }catch(Throwable t){
            Log.i(TAG, "METAPROF_HTTP_ERR " + t.getClass().getSimpleName());
            return new String[]{"", url, "0", "utf-8"};
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    /** 空壳页判定：body 里几乎没内容 */
    static boolean isShellPage(String html){
        try{
            int b = html.indexOf("<body");
            if(b < 0) return false;
            int e = html.indexOf('>', b);
            int end = html.indexOf("</body", e);
            if(e < 0 || end < 0) return false;
            String inner = html.substring(e + 1, end).trim();
            return inner.length() < 200;
        }catch(Throwable t){ return false; }
    }

    // ---------------- meta / title ----------------

    static final Pattern META_TAG = Pattern.compile("<meta\\s+[^>]*>", Pattern.CASE_INSENSITIVE);
    static final Pattern ATTR = Pattern.compile(
            "([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");

    static String extractMetaAndTitle(String html, Map<String, String> meta){
        try{
            Matcher m = META_TAG.matcher(html);
            while(m.find()){
                String tag = m.group();
                String key = "", val = "";
                Matcher a = ATTR.matcher(tag);
                String prop = "", name = "", itemprop = "", content = "";
                while(a.find()){
                    String k = a.group(1).toLowerCase();
                    String v = a.group(3) != null ? a.group(3)
                             : (a.group(4) != null ? a.group(4) : a.group(5));
                    if(v == null) v = "";
                    if(k.equals("property")) prop = v;
                    else if(k.equals("name")) name = v;
                    else if(k.equals("itemprop")) itemprop = v;
                    else if(k.equals("content")) content = v;
                }
                key = prop.length() > 0 ? prop : (name.length() > 0 ? name : itemprop);
                val = content;
                if(key.length() > 0 && val.length() > 0){
                    meta.put(key.toLowerCase(), unescapeHtml(val).trim());
                }
            }
            // title
            int ts = html.indexOf("<title");
            if(ts >= 0){
                int te = html.indexOf('>', ts);
                int tEnd = html.indexOf("</title", te);
                if(te > 0 && tEnd > te){
                    return unescapeHtml(html.substring(te + 1, tEnd)).trim().replaceAll("\\s+", " ");
                }
            }
        }catch(Throwable t){}
        return "";
    }

    static String unescapeHtml(String s){
        if(s == null) return "";
        return s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ");
    }

    // ---------------- script JSON ----------------

    static final Pattern SCRIPT_TAG = Pattern.compile(
            "<script([^>]*)>(.*?)</script>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /** 抽 <script type="application/json"> 或内容以 { [ 开头的脚本块 */
    static List<String> extractJsonScripts(String html){
        List<String> out = new ArrayList<String>();
        try{
            Matcher m = SCRIPT_TAG.matcher(html);
            while(m.find()){
                String attrs = m.group(1) == null ? "" : m.group(1);
                String body = m.group(2) == null ? "" : m.group(2).trim();
                if(body.length() < 20) continue;
                boolean isJson = attrs.toLowerCase().indexOf("json") >= 0;
                boolean looksJson = body.charAt(0) == '{' || body.charAt(0) == '[';
                if(isJson || looksJson) out.add(body);
                if(out.size() >= 30) break;
            }
        }catch(Throwable t){}
        return out;
    }

    static final Pattern HYDRATION = Pattern.compile(
            "(?:RENDER_DATA|INITIAL_STATE|INITIAL_DATA|__NEXT_DATA__|SSR_DATA)\\s*[:=]\\s*");

    /** 抽 RENDER_DATA / INITIAL_STATE 之类赋值块（平衡括号截取） */
    static List<String> extractHydrationBlobs(String html){
        List<String> out = new ArrayList<String>();
        try{
            Matcher m = HYDRATION.matcher(html);
            while(m.find()){
                int i = m.end();
                while(i < html.length() && Character.isWhitespace(html.charAt(i))) i++;
                if(i >= html.length()) continue;
                char c0 = html.charAt(i);
                if(c0 != '{' && c0 != '[') continue;
                String blob = balancedPrefix(html.substring(i));
                if(blob != null && blob.length() > 20) out.add(blob);
                if(out.size() >= 10) break;
            }
        }catch(Throwable t){}
        return out;
    }

    /** 取一个平衡的 JSON 前缀（正确处理字符串与转义） */
    static String balancedPrefix(String text){
        try{
            if(text == null || text.length() == 0) return null;
            char c0 = text.charAt(0);
            if(c0 != '{' && c0 != '[') return null;
            java.util.ArrayDeque<Character> stack = new java.util.ArrayDeque<Character>();
            boolean quoted = false, escaped = false;
            for(int i = 0; i < text.length(); i++){
                char ch = text.charAt(i);
                if(quoted){
                    if(escaped) escaped = false;
                    else if(ch == '\\') escaped = true;
                    else if(ch == '"') quoted = false;
                    continue;
                }
                if(ch == '"') quoted = true;
                else if(ch == '{' || ch == '[') stack.push(ch);
                else if(ch == '}' || ch == ']'){
                    if(stack.isEmpty()) return null;
                    char top = stack.pop();
                    if((ch == '}' && top != '{') || (ch == ']' && top != '[')) return null;
                    if(stack.isEmpty()) return text.substring(0, i + 1);
                }
            }
        }catch(Throwable t){}
        return null;
    }

    // ---------------- JSON 递归找资料字段 ----------------

    static final String[][] ALIASES = {
        {"nickname",  "nickname", "nickName", "user_name", "name"},
        {"signature", "signature", "user_signature", "description", "bio"},
        {"avatar",    "avatar", "avatar_url", "headurl", "headUrl"},
        {"user_id",   "uid", "user_id", "userId", "sec_uid", "secUid"},
        {"following", "following_count", "followingCount", "follow_count"},
        {"followers", "follower_count", "followerCount", "fans_count", "fansCount"},
        {"likes",     "total_favorited", "totalFavorited", "like_count", "likeCount"},
        {"works",     "aweme_count", "awemeCount", "photo_count", "photoCount", "作品数"},
    };

    /** 递归遍历 JSON，按别名表抓资料字段（不假设固定结构） */
    static void collectProfileFields(Object o, Map<String, String> out, int depth){
        if(o == null || depth > 18) return;
        if(o instanceof Map){
            Map m = (Map) o;
            // 小写键索引
            Map<String, Object> lower = new java.util.HashMap<String, Object>();
            for(Object k : m.keySet()){
                if(k == null) continue;
                lower.put(String.valueOf(k).toLowerCase(), m.get(k));
            }
            for(String[] pair : ALIASES){
                String outKey = pair[0];
                if(out.containsKey(outKey)) continue;
                for(int i = 1; i < pair.length; i++){
                    Object v = lower.get(pair[i].toLowerCase());
                    if(v == null) continue;
                    if(v instanceof String || v instanceof Number || v instanceof Boolean){
                        String sv = String.valueOf(v).trim();
                        if(sv.length() > 0 && !"null".equals(sv) && !"0".equals(sv)){
                            out.put(outKey, sv);
                            break;
                        }
                        if("0".equals(sv) && !out.containsKey(outKey)){
                            out.put(outKey, sv);
                            break;
                        }
                    }
                }
            }
            for(Object v : m.values()) collectProfileFields(v, out, depth + 1);
        } else if(o instanceof List){
            List l = (List) o;
            int lim = Math.min(l.size(), 5000);
            for(int i = 0; i < lim; i++) collectProfileFields(l.get(i), out, depth + 1);
        } else if(o instanceof String){
            String sv = (String) o;
            if(sv.length() > 0 && sv.length() < 2000000){
                char c0 = sv.trim().length() > 0 ? sv.trim().charAt(0) : ' ';
                if(c0 == '{' || c0 == '['){
                    Object nested = safeParse(sv.trim());
                    if(nested != null) collectProfileFields(nested, out, depth + 1);
                }
            }
        }
    }

    // ---------------- 工具 ----------------

    static Object safeParse(String text){
        try{ return new MainActivity.JP(text).parse(); }catch(Throwable t){ return null; }
    }

    static int parseInt(String s, int dft){
        try{ return Integer.parseInt(s.trim()); }catch(Throwable t){ return dft; }
    }

    static String firstNonEmpty(String... vals){
        if(vals == null) return "";
        for(String v : vals){
            if(v != null && v.trim().length() > 0) return v.trim();
        }
        return "";
    }
}
