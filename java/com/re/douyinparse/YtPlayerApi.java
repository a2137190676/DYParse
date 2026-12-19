package com.re.douyinparse;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YouTube InnerTube player 接口（参考 yt-dlp 的客户端策略）。
 *
 * 网页版 ytInitialPlayerResponse 现在只给 SABR 分段信息或 signatureCipher，
 * 拿不到可直接下载的直链。yt-dlp 的做法是换客户端身份调
 * youtubei/v1/player：visionOS / Android VR / iOS Producer 这几个客户端
 * 返回的 adaptiveFormats 带明文 url，不需要 JS 解密、也不需要 PO Token。
 *
 * 前置条件：请求必须带 visitorData（从 watch 页面提取），否则会被判机器人
 * 返回 LOGIN_REQUIRED。visitorData 同时放进 context 和 X-Goog-Visitor-Id 头。
 */
final class YtPlayerApi {
    private YtPlayerApi(){}

    static final class Client {
        final String key;
        final int nameId;
        final String clientName;
        final String clientVersion;
        final String userAgent;
        final String extraJson; // client 对象里的附加字段（已拼好的 JSON 片段，可为空）
        /** 需要登录 Cookie 才试（出口 IP 被判机器人时的兜底）。 */
        final boolean authOnly;

        Client(String key, int nameId, String clientName, String clientVersion,
               String userAgent, String extraJson){
            this(key, nameId, clientName, clientVersion, userAgent, extraJson, false);
        }

        Client(String key, int nameId, String clientName, String clientVersion,
               String userAgent, String extraJson, boolean authOnly){
            this.key = key;
            this.nameId = nameId;
            this.clientName = clientName;
            this.clientVersion = clientVersion;
            this.userAgent = userAgent;
            this.extraJson = extraJson;
            this.authOnly = authOnly;
        }
    }

    /** 按 yt-dlp 当前默认顺序：visionos 优先，android_vr / ios_producer 兜底。 */
    static final Client[] CLIENTS = {
        new Client("visionos", 101, "VISIONOS", "1.02",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 "
                + "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            "\"deviceMake\":\"Apple\",\"deviceModel\":\"RealityDevice17,1\","
                + "\"osName\":\"visionOS\",\"osVersion\":\"26.5.23O471\""),
        new Client("android_vr", 28, "ANDROID_VR", "1.65.10",
            "com.google.android.apps.youtube.vr.oculus/1.65.10 "
                + "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            "\"deviceMake\":\"Oculus\",\"deviceModel\":\"Quest 3\","
                + "\"androidSdkVersion\":32,\"osName\":\"Android\",\"osVersion\":\"12L\""),
        new Client("ios_producer", 92, "IOS_PRODUCER", "0.147.945",
            "com.google.ios.youtubeproducer/0.147.945 "
                + "(iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            "\"deviceMake\":\"Apple\",\"deviceModel\":\"iPhone16,2\","
                + "\"osName\":\"iPhone\",\"osVersion\":\"18.3.2.22D82\""),
        // 电视客户端支持登录 Cookie：匿名身份被判机器人时，带登录态再试一次
        new Client("tv_samsung", 7, "TVHTML5", "5.20260707",
            "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 "
                + "(KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
            "\"deviceMake\":\"Samsung\",\"deviceModel\":\"UKS9800\","
                + "\"osName\":\"Tizen\",\"osVersion\":\"2.4.0\"", true),
    };

    private static final Pattern VISITOR =
            Pattern.compile("\"visitorData\"\\s*:\\s*\"([^\"]+)\"");

    /** 从 watch 页面 HTML 里提取 visitorData，提不到返回空串。 */
    static String extractVisitorData(String page){
        if(page == null) return "";
        Matcher m = VISITOR.matcher(page);
        return m.find() ? m.group(1) : "";
    }

    private static String jsonEsc(String s){
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String buildBody(Client c, String id, String visitorData){
        StringBuilder b = new StringBuilder(1024);
        b.append("{\"context\":{\"client\":{");
        b.append("\"clientName\":\"").append(c.clientName).append("\",");
        b.append("\"clientVersion\":\"").append(c.clientVersion).append("\",");
        if(!c.extraJson.isEmpty()) b.append(c.extraJson).append(',');
        b.append("\"userAgent\":\"").append(jsonEsc(c.userAgent)).append("\",");
        b.append("\"hl\":\"en\",\"gl\":\"US\"");
        if(visitorData != null && !visitorData.isEmpty()){
            b.append(",\"visitorData\":\"").append(jsonEsc(visitorData)).append('"');
        }
        b.append("}},");
        b.append("\"videoId\":\"").append(jsonEsc(id)).append("\",");
        b.append("\"playbackContext\":{\"contentPlaybackContext\":"
                + "{\"html5Preference\":\"HTML5_PREF_WANTS\"}},");
        b.append("\"contentCheckOk\":true,\"racyCheckOk\":true}");
        return b.toString();
    }

    /**
     * 合并两处保存的 YouTube Cookie：CookieStore 文件 + SharedPreferences
     * 里的完整串（登录抓取时两边都写，但关键项可能只在一边）。
     */
    static java.util.Map<String,String> ytCookieMap(Context ctx){
        java.util.Map<String,String> map = new java.util.LinkedHashMap<String,String>(
                CookieStore.load(ctx, CookieStore.PLATFORM_YT));
        try{
            String full = ctx.getSharedPreferences(MainActivity.SP, Context.MODE_PRIVATE)
                    .getString(MainActivity.KEY_YT_COOKIE, "");
            if(full != null && !full.isEmpty()) map.putAll(CookieStore.parse(full));
        }catch(Exception ignored){}
        return map;
    }

    static boolean ytAuthReady(Context ctx){
        java.util.Map<String,String> map = ytCookieMap(ctx);
        return map.containsKey("__Secure-1PSID") || map.containsKey("__Secure-3PSID");
    }

    private static String ytCookieHeader(Context ctx){
        StringBuilder b = new StringBuilder();
        for(java.util.Map.Entry<String,String> e : ytCookieMap(ctx).entrySet()){
            if(b.length() > 0) b.append("; ");
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        return b.toString();
    }

    /** 登录态鉴权头：SAPISIDHASH = sha1(时间戳 + SAPISID + Origin)。 */
    private static String sapisidHash(Context ctx){
        java.util.Map<String,String> cookies = ytCookieMap(ctx);
        String[][] pairs = {
            {"SAPISID", "SAPISIDHASH"},
            {"__Secure-1PAPISID", "SAPISID1PHASH"},
            {"__Secure-3PAPISID", "SAPISID3PHASH"},
        };
        long ts = System.currentTimeMillis() / 1000L;
        StringBuilder b = new StringBuilder();
        for(String[] pair : pairs){
            String value = cookies.get(pair[0]);
            if(value == null || value.isEmpty()) continue;
            try{
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
                byte[] digest = md.digest((ts + " " + value + " https://www.youtube.com")
                        .getBytes("UTF-8"));
                StringBuilder hex = new StringBuilder();
                for(byte x : digest) hex.append(String.format("%02x", x & 0xff));
                if(b.length() > 0) b.append(' ');
                b.append(pair[1]).append(' ').append(ts).append('_').append(hex);
            }catch(Exception ignored){}
        }
        return b.toString();
    }

    /**
     * 用指定客户端身份请求 player 接口并解析。
     * 网络/HTTP 失败时 Result.err 带原因（429 会写明，供上层进入冷却）。
     */
    static YtInnerTube.Result fetch(Context ctx, String id, String visitorData, Client c){
        YtInnerTube.Result r = new YtInnerTube.Result();
        r.id = id;
        HttpURLConnection conn = null;
        try{
            conn = MainActivity.openConn(ctx,
                    "https://www.youtube.com/youtubei/v1/player?prettyPrint=false");
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", c.userAgent);
            conn.setRequestProperty("X-YouTube-Client-Name", String.valueOf(c.nameId));
            conn.setRequestProperty("X-YouTube-Client-Version", c.clientVersion);
            if(visitorData != null && !visitorData.isEmpty()){
                conn.setRequestProperty("X-Goog-Visitor-Id", visitorData);
            }
            conn.setRequestProperty("Origin", "https://www.youtube.com");
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            if(c.authOnly){
                String cookie = ytCookieHeader(ctx);
                if(!cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
                String auth = sapisidHash(ctx);
                if(!auth.isEmpty()){
                    conn.setRequestProperty("Authorization", auth);
                    conn.setRequestProperty("X-Origin", "https://www.youtube.com");
                }
            }
            byte[] body = buildBody(c, id, visitorData).getBytes("UTF-8");
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream out = conn.getOutputStream();
            out.write(body);
            out.close();
            int code = conn.getResponseCode();
            if(code < 200 || code >= 300){
                r.err = "player 接口 HTTP " + code;
                DypLog.i("YT_API_HTTP client=" + c.key + " code=" + code);
                return r;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while((n = in.read(buf)) > 0){
                if(bo.size() + n > 8388608){ r.err = "player 响应过大"; return r; }
                bo.write(buf, 0, n);
            }
            in.close();
            YtInnerTube.parsePublic(new String(bo.toByteArray(), "UTF-8"), r);
            return r;
        }catch(Exception e){
            r.err = "player 接口请求失败 " + e.getClass().getSimpleName();
            DypLog.i("YT_API_ERR client=" + c.key + " " + e.getClass().getSimpleName());
            return r;
        }finally{
            if(conn != null) conn.disconnect();
        }
    }
}
