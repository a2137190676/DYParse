package com.re.douyinparse;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Instagram 解析器。
 *
 * 两条链路：
 *  A) 本地直连（优先）：带 CookieStore 里的 instagram.txt 直连 i.instagram.com，
 *     走用户自己的网络 / TUN（App 不套代理）。视频流走 CDN 直链。
 *
 * 匿名（无 cookie）只能拿到封面 JPEG，视频流一律 403 login_required。
 */
public class InsParser {

    static final String TAG = "DYP";

    /** IG 安卓端 App-ID（公开常量，用于 api/v1 请求头） */
    static final String IG_APP_ID = "936619743392459";
    static final String IG_UA =
        "Instagram 269.0.0.18.75 Android (30/11; 420dpi; 1080x2340; samsung; SM-G991B; o1s; exynos2100; en_US; 314665256)";

    public static class InsMedia {
        public String code = "";
        public String kind = "";        // p | reel
        public String mediaUrl = "";    // 视频直链（本地 cookie 拿到）或服务器中转地址
        public String coverUrl = "";    // 封面
        public String author = "";
        public String desc = "";
        public long durMs = 0;
        public boolean isVideo = false;
        public boolean local = false;   // true=本地直连解析
        /** 轮播图（sidecar）多图直链，| 分隔；单图作品为空 */
        public String images = "";
        /** 作品配乐：music_asset_info 的 progressive_download_url */
        public String musicUrl = "";
        public String musicTitle = "";
        public String musicAuthor = "";
        /** 作品原声：original_sound_info 的 progressive_download_url */
        public String originalUrl = "";
        public String audioUrl = "";
        public String originalTitle = "";
        public String err = "";
        /** 画质档位 [label,url,w,h]，供用户自选（同抖音） */
        public final java.util.List<String[]> gears = new java.util.ArrayList<String[]>();
        public boolean ok(){ return mediaUrl.length() > 0; }
    }

    public static boolean isInsUrl(String url){
        if(url == null) return false;
        String u = url.toLowerCase();
        return u.contains("instagram.com") || u.contains("instagr.am");
    }

    public static String extractCode(String url){
        if(url == null) return "";
        Matcher m = Pattern.compile("(?:/p/|/reel/|/reels/|/tv/)([A-Za-z0-9_-]{5,16})").matcher(url);
        return m.find() ? m.group(1) : "";
    }

    public static String kindOf(String url){
        if(url == null) return "p";
        String u = url.toLowerCase();
        return (u.contains("/reel/") || u.contains("/reels/")) ? "reel" : "p";
    }

    /** shortcode → media_id（IG 的 base64-url 变体解码） */
    public static long codeToId(String sc){
        final String AB = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        long n = 0;
        for(int i = 0; i < sc.length(); i++){
            int idx = AB.indexOf(sc.charAt(i));
            if(idx < 0) return 0;
            n = n * 64 + idx;
        }
        return n;
    }

    /** 主入口：纯本地直连（带 Cookie，走用户自己的网络）。 */
    public static InsMedia resolve(Context ctx, String url, boolean useSrvFallback){
        InsMedia v = new InsMedia();
        String code = extractCode(url);
        if(code.length() == 0){
            v.err = "链接里没找到 IG 短码（/p/ 或 /reel/）";
            return v;
        }
        v.code = code;
        v.kind = kindOf(url);

        // A) 本地：有 cookie 才试
        if(CookieStore.insReady(ctx)){
            try{
                InsMedia loc = resolveLocal(ctx, v.code, v.kind);
                if(loc != null && loc.ok()){
                    return loc;
                }
                if(loc != null && loc.err.length() > 0){
                    Log.i(TAG, "INS_LOCAL_FAIL " + loc.err);
                    v.err = loc.err;
                }
            }catch(Throwable t){
                Log.i(TAG, "INS_LOCAL_ERR " + t);
                v.err = "本地解析异常：" + t;
            }
        }else{
            v.err = "未填 Instagram Cookie（设置 → Cookie → Instagram）";
        }

        // B) GraphQL（带 Cookie）：能拿视频直链 + BGM
        try{
            InsMedia gql = resolveGraphql(ctx, v.code, v.kind);
            if(gql != null && gql.ok()) return gql;
        }catch(Throwable t){
            Log.i(TAG, "INS_GQL_ERR " + t);
        }

        // C) 网页兜底：embed 页 + 作品页（带 Cookie 若有），抠页面 JSON 里的直链
        try{
            InsMedia web = resolveWeb(ctx, v.code, v.kind);
            if(web != null && web.ok()) return web;
            if(web != null && web.err.length() > 0 && !CookieStore.insReady(ctx)){
                v.err = web.err;
            }
        }catch(Throwable t){
            Log.i(TAG, "INS_WEB_ERR " + t);
        }
        return v;
    }


    /** GraphQL 兜底：PolarisPostActionLoadPostQueryQuery */
    static InsMedia resolveGraphql(Context ctx, String code, String kind){
        InsMedia v = new InsMedia();
        v.code = code; v.kind = kind; v.local = true;
        String ck = "";
        try{ ck = CookieStore.header(ctx, CookieStore.PLATFORM_INS); }catch(Throwable t){}
        String[] docs = {"8845758582119845", "24368985919464652"};
        for(String doc : docs){
            try{
                String form = "doc_id=" + doc + "&variables="
                    + java.net.URLEncoder.encode("{\"shortcode\":\"" + code + "\"}", "UTF-8");
                HttpURLConnection c = (HttpURLConnection)
                    new URL("https://www.instagram.com/api/graphql").openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
                c.setRequestProperty("X-IG-App-ID", IG_APP_ID);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.setRequestProperty("Referer", "https://www.instagram.com/" + kind + "/" + code + "/");
                if(ck.length() > 0) c.setRequestProperty("Cookie", ck);
                java.io.OutputStream os = c.getOutputStream();
                os.write(form.getBytes("UTF-8")); os.close();
                int http = c.getResponseCode();
                String body = readAll(http >= 400 ? c.getErrorStream() : c.getInputStream());
                c.disconnect();
                Log.i(TAG, "INS_GQL doc=" + doc + " http=" + http
                        + " len=" + (body == null ? 0 : body.length()));
                if(http != 200 || body == null) continue;
                String t = body.replace("\\/", "/");
                Matcher mv = Pattern.compile("\"video_url\":\"([^\"]+)\"").matcher(t);
                if(mv.find() && mv.group(1).startsWith("http")){
                    v.mediaUrl = mv.group(1);
                    v.isVideo = true;
                }
                Matcher mi = Pattern.compile("\"display_url\":\"([^\"]+)\"").matcher(t);
                java.util.List<String> imgs = new java.util.ArrayList<String>();
                while(mi.find()){
                    String iu = hqImg(mi.group(1));
                    if(iu.startsWith("http") && !imgs.contains(iu)) imgs.add(iu);
                    if(imgs.size() >= 20) break;
                }
                if(!imgs.isEmpty()){
                    v.coverUrl = imgs.get(0);
                    if(v.mediaUrl.length() == 0){
                        v.mediaUrl = imgs.get(0);
                        if(imgs.size() > 1){
                            StringBuilder sb = new StringBuilder();
                            for(String iu : imgs){
                                if(sb.length() > 0) sb.append('|');
                                sb.append(iu);
                            }
                            v.images = sb.toString();
                        }
                    }
                }
                Matcher mm = Pattern.compile(
                    "\"progressive_download_url\":\"([^\"]+)\"").matcher(t);
                if(mm.find() && mm.group(1).startsWith("http")) v.musicUrl = mm.group(1);
                Matcher ma = Pattern.compile("\"username\":\"([^\"]+)\"").matcher(t);
                if(ma.find()) v.author = ma.group(1);
                if(v.ok()){
                    Log.i(TAG, "INS_GQL_OK video=" + v.isVideo + " bgm=" + (v.musicUrl.length() > 0));
                    return v;
                }
            }catch(Throwable t){
                Log.i(TAG, "INS_GQL_TRY_ERR " + t);
            }
        }
        return v;
    }

    /** IG 图片去缩略参数，拿原图 */
    public static String hqImg(String u){
        if(u == null) return "";
        return u.replaceAll("([?&])stp=[^&]*&?", "$1").replaceAll("[?&]$", "");
    }

    /** 网页兜底解析：embed/captioned 与作品页，提取 video_url / display_url / 轮播图 */
    static InsMedia resolveWeb(Context ctx, String code, String kind){
        InsMedia v = new InsMedia();
        v.code = code;
        v.kind = kind;
        v.local = true;
        String ck = "";
        try{ ck = CookieStore.header(ctx, CookieStore.PLATFORM_INS); }catch(Throwable t){}
        String[] urls = {
            "https://www.instagram.com/" + kind + "/" + code + "/embed/captioned/",
            "https://www.instagram.com/" + kind + "/" + code + "/",
            "https://www.instagram.com/p/" + code + "/embed/captioned/"
        };
        for(String u : urls){
            try{
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1");
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                if(ck.length() > 0) c.setRequestProperty("Cookie", ck);
                int http = c.getResponseCode();
                String html = http == 200 ? readAll(c.getInputStream()) : null;
                c.disconnect();
                Log.i(TAG, "INS_WEB http=" + http + " len=" + (html == null ? 0 : html.length())
                        + " url=" + u);
                if(html == null || html.length() < 1024) continue;
                // embed 页 JSON 双重转义：\\/ 与 \" 都要还原
                String t = html.replace("\\\\/", "/").replace("\\/", "/")
                        .replace("\\\"", "\"")
                        .replace("\\u0026", "&").replace("&amp;", "&");
                // 视频直链
                Matcher mv = Pattern.compile("\"video_url\":\"([^\"]+)\"").matcher(t);
                if(mv.find() && mv.group(1).startsWith("http")){
                    v.mediaUrl = mv.group(1);
                    v.isVideo = true;
                }
                // 图片（轮播多图 display_url 去重）
                java.util.List<String> imgs = new java.util.ArrayList<String>();
                Matcher mi = Pattern.compile("\"display_url\":\"([^\"]+)\"").matcher(t);
                while(mi.find()){
                    String iu = hqImg(mi.group(1));
                    if(iu.startsWith("http") && !imgs.contains(iu)) imgs.add(iu);
                    if(imgs.size() >= 20) break;
                }
                if(imgs.isEmpty()){
                    Matcher mj = Pattern.compile(
                        "https://scontent[^\" ]+\\.jpg[^\" ]*").matcher(t);
                    while(mj.find()){
                        String iu = mj.group(0);
                        if(!imgs.contains(iu)) imgs.add(iu);
                        if(imgs.size() >= 20) break;
                    }
                }
                if(!imgs.isEmpty()){
                    v.coverUrl = imgs.get(0);
                    if(v.mediaUrl.length() == 0){
                        v.mediaUrl = imgs.get(0);
                        v.isVideo = false;
                        if(imgs.size() > 1){
                            StringBuilder sb = new StringBuilder();
                            for(String iu : imgs){
                                if(sb.length() > 0) sb.append('|');
                                sb.append(iu);
                            }
                            v.images = sb.toString();
                        }
                    }
                }
                Matcher mm2 = Pattern.compile(
                    "\"progressive_download_url\":\"([^\"]+)\"").matcher(t);
                if(mm2.find() && mm2.group(1).startsWith("http")) v.musicUrl = mm2.group(1);
                if(v.ok()){
                    v.err = "";
                    Log.i(TAG, "INS_WEB_OK video=" + v.isVideo + " imgs=" + imgs.size());
                    return v;
                }
                if(t.contains("copyright_blocked") && t.contains("true")){
                    v.err = "该作品有版权限制，IG 不给直链（登录后重试）";
                }
            }catch(Throwable t){
                Log.i(TAG, "INS_WEB_TRY_ERR " + t);
            }
        }
        if(v.err.length() == 0){
            v.err = CookieStore.insReady(ctx)
                ? "IG 解析失败：登录态可能已失效，请在设置里重新登录 Instagram"
                : "IG 需要登录：设置 → Cookie → Instagram 登录后再解析";
        }
        return v;
    }

    /** 旧签名兼容 */
    public static InsMedia resolve(Context ctx, String url){
        return resolve(ctx, url, false);
    }

    // ================= 本地直连（带 cookie） =================

    static InsMedia resolveLocal(Context ctx, String code, String kind){
        InsMedia v = new InsMedia();
        v.code = code;
        v.kind = kind;
        v.local = true;

        long mid = codeToId(code);
        if(mid <= 0){
            v.err = "短码解析失败";
            return v;
        }
        String ck = CookieStore.header(ctx, CookieStore.PLATFORM_INS);
        String csrf = CookieStore.get(ctx, CookieStore.PLATFORM_INS, "csrftoken");
        if(csrf == null) csrf = "";
        Log.i(TAG, "INS_LOCAL try code=" + code + " mid=" + mid + " ck_len=" + ck.length());

        // 端点顺序：i.instagram.com（App 接口）最稳，web api 其次
        String[] urls = {
            "https://i.instagram.com/api/v1/media/" + mid + "/info/",
            "https://www.instagram.com/api/v1/media/" + mid + "/info/",
            "https://www.instagram.com/api/v1/media/" + mid + "/info/?__a=1&__d=dis"
        };
        String lastErr = "";
        for(int ui = 0; ui < urls.length; ui++){
            String infoUrl = urls[ui];
            String body = null;
            int http = 0;
            try{
                HttpURLConnection c = (HttpURLConnection) new URL(infoUrl).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
                c.setRequestProperty("Cookie", ck);
                c.setRequestProperty("X-IG-App-ID", IG_APP_ID);
                c.setRequestProperty("X-ASBD-ID", "129477");
                c.setRequestProperty("X-IG-WWW-Claim", "0");
                c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
                if(csrf.length() > 0) c.setRequestProperty("X-CSRFToken", csrf);
                c.setRequestProperty("Referer", "https://www.instagram.com/");
                c.setRequestProperty("Origin", "https://www.instagram.com");
                c.setRequestProperty("Accept", "*/*");
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                http = c.getResponseCode();
                InputStream is = http >= 400 ? c.getErrorStream() : c.getInputStream();
                body = readAll(is);
                c.disconnect();
            }catch(Throwable t){
                Log.i(TAG, "INS_LOCAL_HTTP_ERR[" + ui + "] " + t);
                lastErr = "连不上 Instagram（" + t + "）";
                continue;
            }
            Log.i(TAG, "INS_LOCAL_HTTP[" + ui + "] http=" + http
                    + " len=" + (body == null ? 0 : body.length())
                    + " body=" + head(oneLine(body), 300));

            if(http == 200 && body != null && body.length() > 0){
                InsMedia parsed = parseMediaInfo(body);
                if(parsed != null && parsed.ok()){
                    parsed.code = code;
                    parsed.kind = kind;
                    parsed.local = true;
                    Log.i(TAG, "INS_LOCAL_OK ep=" + ui + " video=" + parsed.isVideo
                            + " url=" + head(parsed.mediaUrl, 60));
                    return parsed;
                }
                lastErr = parsed != null && parsed.err.length() > 0 ? parsed.err : "响应里没有媒体地址";
                continue;
            }
            if(http == 404){ lastErr = "IG 接口 404（登录态失效或作品不可见，请重新登录 Instagram）"; continue; }
            if(http == 401){ lastErr = "Instagram 登录态失效（重新登录）"; continue; }
            if(http == 400){ lastErr = "IG 接口返回 400（端点 " + ui + "）"; continue; }
            if(http == 403){ lastErr = "IG 拒绝访问（403，可能风控或登录态失效）"; continue; }
            lastErr = "Instagram 返回 HTTP " + http;
        }

        v.err = lastErr;
        String web = tryOgVideo(code, kind);
        if(web.length() > 0){
            v.mediaUrl = web;
            v.isVideo = true;
            v.coverUrl = web;
            v.err = "";
            Log.i(TAG, "INS_LOCAL_OG_OK " + head(web, 60));
            return v;
        }
        return v;
    }

    /** 日志用：去掉换行 */
    static String oneLine(String s){
        if(s == null) return "";
        return s.replace("\r", " ").replace("\n", " ").replace("\t", " ");
    }

    /** 网页 og:video 兜底（不带 cookie，走用户网络） */
    static String tryOgVideo(String code, String kind){
        String[] paths = {
            "https://www.instagram.com/reel/" + code + "/",
            "https://www.instagram.com/p/" + code + "/"
        };
        for(String p : paths){
            try{
                HttpURLConnection c = (HttpURLConnection) new URL(p).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(12000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1");
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                int http = c.getResponseCode();
                if(http != 200){ c.disconnect(); continue; }
                String html = readAll(c.getInputStream());
                c.disconnect();
                if(html == null || html.length() < 1024) continue;
                Matcher m = Pattern.compile(
                    "<meta[^>]+property=\"og:video(?::secure_url)?\"[^>]+content=\"([^\"]+)\"")
                    .matcher(html);
                if(m.find()){
                    String u = m.group(1).replace("&amp;", "&");
                    if(u.startsWith("http")) return u;
                }
                Matcher m2 = Pattern.compile("\"video_url\":\"([^\"]+)\"").matcher(html);
                if(m2.find()){
                    String u = m2.group(1).replace("\\/", "/").replace("\\u0026", "&");
                    if(u.startsWith("http")) return u;
                }
            }catch(Throwable t){
                Log.i(TAG, "INS_OG_ERR " + t);
            }
        }
        return "";
    }

    /** 解析 i.instagram.com/api/v1/media/{id}/info/ 的 JSON */
    static InsMedia parseMediaInfo(String json){
        InsMedia v = new InsMedia();
        try{
            int i = json.indexOf("\"items\"");
            if(i < 0){ v.err = "无 items"; return v; }
            int md = json.indexOf("\"media_type\":", i);
            int mt = 1;
            if(md > 0){
                int e = md + 13;
                StringBuilder sb = new StringBuilder();
                while(e < json.length() && (Character.isDigit(json.charAt(e)) || json.charAt(e) == '-')){
                    sb.append(json.charAt(e)); e++;
                }
                try{ mt = Integer.parseInt(sb.toString()); }catch(Throwable t){}
            }
            v.isVideo = (mt == 2);
            // 作品配乐：music_asset_info / original_sound_info（放最前，轮播图也要）
            int mai = json.indexOf("\"music_asset_info\"", i);
            if(mai > 0){
                v.musicUrl = pick(json, mai, "progressive_download_url", null);
                if(v.musicUrl.length() == 0){
                    int pu = json.indexOf("\"progressive_download_url\"", mai);
                    if(pu > 0) v.musicUrl = pickStr(json, pu, "progressive_download_url");
                }
                v.musicTitle = pickStr(json, mai, "title");
                v.musicAuthor = pickStr(json, mai, "display_artist");
            }
            if(v.musicUrl.length() == 0){
                int osi = json.indexOf("\"original_sound_info\"", i);
                if(osi > 0){
                    v.musicUrl = pick(json, osi, "progressive_download_url", null);
                    v.musicTitle = pickStr(json, osi, "original_audio_title");
                    v.musicAuthor = pickStr(json, osi, "music_creator");
                }
            }
            // 原声独立字段：IG 有 original_sound_info 时背景音乐和原声是两条直链
            {
                int osi = json.indexOf("\"original_sound_info\"", i);
                if(osi > 0){
                    v.originalUrl = pick(json, osi, "progressive_download_url", null);
                    v.originalTitle = pickStr(json, osi, "original_audio_title");
                    if(v.originalTitle.length() == 0) v.originalTitle = pickStr(json, osi, "music_creator");
                }
            }
            // ===== 轮播图（sidecar，media_type=8）：carousel_media[].image_versions2 =====
            if(mt == 8){
                StringBuilder ims = new StringBuilder();
                java.util.HashSet<String> seenImg = new java.util.HashSet<String>();
                int ci = json.indexOf("\"carousel_media\"", i);
                if(ci > 0){
                    int p = ci;
                    while(true){
                        int nx = json.indexOf("\"image_versions2\"", p + 1);
                        if(nx < 0) break;
                        String u = pick(json, nx, "candidates", "url");
                        if(u.length() == 0) u = unesc(pickStr(json, nx, "display_url"));
                        if(u.length() > 0 && seenImg.add(u)){
                            if(ims.length() > 0) ims.append("|");
                            ims.append(u);
                        }
                        p = nx + 16;
                        if(ims.toString().split("\\|").length > 40) break;   // 安全上限
                    }
                }
                if(ims.length() > 0){
                    v.images = ims.toString();
                    v.mediaUrl = ims.toString().split("\\|")[0];
                    v.coverUrl = v.mediaUrl;
                    v.isVideo = false;
                    v.err = "";
                    return v;
                }
            }
            // 画质档位：video_versions / candidates 全部保留，用户自选
            extractGears(json, i, "video_versions", v.gears);
            if(v.gears.isEmpty()) extractGears(json, i, "candidates", v.gears);
            String video = pick(json, i, "video_versions", "url");
            if(video.length() == 0) video = unesc(pickStr(json, i, "video_url"));
            String img = pick(json, i, "candidates", "url");
            if(img.length() == 0) img = unesc(pickStr(json, i, "display_url"));
            String user = pickStr(json, i, "username");
            if(user.length() > 0) v.author = user;
            String cap = pickStr(json, i, "text");
            if(cap.length() > 0) v.desc = cap;
            long dur = pickLong(json, i, "video_duration");
            if(dur > 0) v.durMs = dur;

            if(video.length() > 0){
                v.mediaUrl = video;
                v.coverUrl = img;
                return v;
            }
            if(img.length() > 0){
                v.mediaUrl = img;
                v.coverUrl = img;
                v.isVideo = false;
                v.err = "";
                return v;
            }
            v.err = "JSON 里没有媒体地址（可能需要重新登录）";
        }catch(Throwable t){
            v.err = "JSON 解析异常 " + t;
        }
        return v;
    }

    static String pick(String json, int start, String key, String sub){
        try{
            int k = json.indexOf("\"" + key + "\"", start);
            if(k < 0) return "";
            if(sub == null) return unesc(pickStr(json, k, key));
            int u = json.indexOf("\"" + sub + "\"", k);
            if(u < 0) return "";
            return unesc(pickStr(json, u, sub));
        }catch(Throwable t){ return ""; }
    }

    static String pickStr(String json, int from, String key){
        try{
            int k = json.indexOf("\"" + key + "\"", from);
            if(k < 0) return "";
            int c = json.indexOf(':', k + key.length() + 2);
            if(c < 0) return "";
            int q1 = json.indexOf('"', c);
            if(q1 < 0) return "";
            int j = q1 + 1;
            StringBuilder sb = new StringBuilder();
            while(j < json.length()){
                char ch = json.charAt(j);
                if(ch == '\\'){
                    sb.append(ch);
                    if(j + 1 < json.length()){ sb.append(json.charAt(j + 1)); j += 2; continue; }
                }
                if(ch == '"') break;
                sb.append(ch);
                j++;
            }
            return sb.toString();
        }catch(Throwable t){ return ""; }
    }

    static long pickLong(String json, int from, String key){
        try{
            int k = json.indexOf("\"" + key + "\"", from);
            if(k < 0) return 0;
            int c = json.indexOf(':', k + key.length() + 2);
            if(c < 0) return 0;
            int j = c + 1;
            StringBuilder sb = new StringBuilder();
            while(j < json.length()){
                char ch = json.charAt(j);
                if(Character.isDigit(ch) || ch == '.' || ch == '-') sb.append(ch);
                else if(sb.length() > 0) break;
                j++;
            }
            double d = Double.parseDouble(sb.toString());
            return (long) (d * 1000);
        }catch(Throwable t){ return 0; }
    }

    static String unesc(String s){
        if(s == null) return "";
        return s.replace("\\/", "/").replace("\\u0026", "&").replace("\\\"", "\"");
    }

    static String head(String s, int n){
        if(s == null) return "";
        return s.length() <= n ? s : s.substring(0, n);
    }

    static String readAll(InputStream is){
        if(is == null) return "";
        try{
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            is.close();
            return new String(bo.toByteArray(), "UTF-8");
        }catch(Throwable t){ return ""; }
    }

    // ================= 渲染 =================


    /** 从 JSON 数组字段提取档位 [label,url,w,h] */
    static void extractGears(String json, int from, String field,
                             java.util.List<String[]> out){
        try{
            int p = json.indexOf("\"" + field + "\"", from);
            if(p < 0) return;
            int end = Math.min(json.length(), p + 20000);
            String seg = json.substring(p, end);
            Matcher m = Pattern.compile(
                "\"width\":(\\d+),\"height\":(\\d+),\"url\":\"([^\"]+)\"").matcher(seg);
            java.util.HashSet<String> seen = new java.util.HashSet<String>();
            while(m.find()){
                String u = unesc(m.group(3));
                if(!u.startsWith("http") || !seen.add(u)) continue;
                int w = Integer.parseInt(m.group(1));
                int h = Integer.parseInt(m.group(2));
                out.add(new String[]{Math.min(w, h) + "P", u,
                        String.valueOf(w), String.valueOf(h)});
                if(out.size() >= 12) break;
            }
            // url 在 width 前的形态
            if(out.isEmpty()){
                Matcher m2 = Pattern.compile(
                    "\"url\":\"([^\"]+)\",\"width\":(\\d+),\"height\":(\\d+)").matcher(seg);
                while(m2.find()){
                    String u = unesc(m2.group(1));
                    if(!u.startsWith("http") || !seen.add(u)) continue;
                    int w = Integer.parseInt(m2.group(2));
                    int h = Integer.parseInt(m2.group(3));
                    out.add(new String[]{Math.min(w, h) + "P", u,
                            String.valueOf(w), String.valueOf(h)});
                    if(out.size() >= 12) break;
                }
            }
        }catch(Throwable t){}
    }

    public static String toResultJson(InsMedia v){
        StringBuilder b = new StringBuilder(512);
        b.append('{');
        kv(b, "i_id", "ig_" + v.code);
        kv(b, "i_author", v.author.length() > 0 ? v.author : "Instagram");
        String d = v.desc;
        if(d == null) d = "";
        if(d.length() == 0){
            if(v.isVideo) d = v.local ? "Instagram Reel（本地解析）" : "Instagram Reel";
            else d = v.local ? "Instagram 图文（本地解析）" : "Instagram 图文";
        }
        kv(b, "i_desc", d);
        if(v.durMs > 0) b.append("\"i_dur\":\"").append(v.durMs).append("\",");
        if(v.coverUrl.length() > 0) kv(b, "i_cover", v.coverUrl);
        if(v.isVideo){
            // 视频：走 i_play（播放/下载都取这个）
            b.append("\"i_play\":\"").append(esc(v.mediaUrl)).append("\",");
        }else{
            // 图文：走 i_imgs（图片队列）；轮播图多张时整串灌入
            String im = v.images != null && v.images.length() > 0 ? v.images : v.mediaUrl;
            b.append("\"i_imgs\":\"").append(esc(im)).append("\",");
        }
        if(v.audioUrl != null && v.audioUrl.length() > 0) kv(b, "i_audio", v.audioUrl);
        // 配乐 + 原声：视频/图文都能灌（music_asset_info 背景音乐 / original_sound_info 原声）
        if(v.musicUrl != null && v.musicUrl.length() > 0){
            b.append("\"i_bgm\":\"").append(esc(v.musicUrl)).append("\",");
            if(v.musicTitle != null && v.musicTitle.length() > 0){
                b.append("\"i_bgmTitle\":\"").append(esc(v.musicTitle)).append("\",");
            }
        }
        if(v.originalUrl != null && v.originalUrl.length() > 0){
            b.append("\"i_orig\":\"").append(esc(v.originalUrl)).append("\",");
            if(v.originalTitle != null && v.originalTitle.length() > 0){
                b.append("\"i_origTitle\":\"").append(esc(v.originalTitle)).append("\",");
            }
        }
        if(v.gears.size() > 1){
            StringBuilder g = new StringBuilder("[");
            for(int i = 0; i < v.gears.size(); i++){
                String[] gg = v.gears.get(i);
                if(i > 0) g.append(",");
                g.append("{\"g\":\"").append(esc(gg[0])).append("\",");
                g.append("\"q\":0,\"br\":0,\"hdr\":0,\"hevc\":0,");
                g.append("\"w\":").append(gg[2]).append(",\"h\":").append(gg[3])
                 .append(",\"fps\":0,\"u\":\"").append(esc(gg[1])).append("\"}");
            }
            g.append("]");
            kv(b, "i_gears", g.toString());
        }
        kv(b, "i_platform", "instagram");
        b.append("\"i_ok\":1}");
        return b.toString();
    }

    static String esc(String s){
        if(s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for(int i = 0; i < s.length(); i++){
            char c = s.charAt(i);
            if(c == '"' || c == '\\' || c == '\n' || c == '\r') b.append('\\');
            b.append(c);
        }
        return b.toString();
    }

    static void kv(StringBuilder b, String k, String v){
        b.append('"').append(k).append("\":\"").append(esc(v)).append("\",");
    }
}