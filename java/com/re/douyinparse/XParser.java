package com.re.douyinparse;

import android.content.Context;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * X（Twitter）解析器 —— 纯 HTTP，不走 WebView。
 *
 * 数据源（按优先级）：
 *   1) api.fxtwitter.com/i/status/{id}   第三方镜像，结构最全（videos + photos + mosaic）
 *   2) cdn.syndication.twimg.com/tweet-result?id={id}&lang=en&token=a
 *      官方免登录接口，但 mediaEntities 常为 0，视频信息在 top-level video 字段里
 *
 * 实测结论（2026-10-21，三条样本）：
 *   - 单视频：fxtwitter videos=1，1280x720，431s
 *   - 图片：  fxtwitter photos=2，PNG（pbs.twimg.com/media/xxx.png?name=orig）
 *   - 多视频：fxtwitter videos=2，720x1280，各 ~20s
 *   - video.twimg.com / pbs.twimg.com 国内可直连，不需要代理
 *   - vxtwitter 返回 403，不可用
 *
 * 直链特征：
 *   视频 https://video.twimg.com/amplify_video/{vid}/vid/avc1/{w}x{h}/{name}.mp4?tag=29
 *   图片 https://pbs.twimg.com/media/{key}.{png|jpg}?name=orig
 *   两者都支持 Range，下载时带上 Referer: https://x.com/ 更稳。
 */
public class XParser {

    static final String TAG = "DYP";
    static final String UA = "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    /** 解析结果 */
    public static class XVideo {
        public String id = "";
        public String author = "";
        public String authorId = "";
        public String text = "";
        public String coverUrl = "";
        public long timestampMs = 0;
        public long likes = 0;
        public long retweets = 0;
        public String pageUrl = "";
        public String err = "";
        /** 推文卡片里的外部短链（无媒体时深挖这个） */
        public String cardUrl = "";
        /** 卡片标题（imgur 等站点的预览标题） */
        public String cardTitle = "";
        /** 解析时的 Context */
        public java.lang.ref.WeakReference<Context> ctxRef = null;

        /** 视频直链（多视频时取第 1 条，其余在 videos 里） */
        public final List<String> videos = new ArrayList<String>();
        /** 视频尺寸，与 videos 一一对应："1280x720" */
        public final List<String> videoSize = new ArrayList<String>();
        /** 视频时长（秒），与 videos 一一对应 */
        public final List<String> videoDur = new ArrayList<String>();
        /** 视频封面，与 videos 一一对应 */
        public final List<String> videoPoster = new ArrayList<String>();
        /** 图片直链 */
        public final List<String> images = new ArrayList<String>();
        /** 画质档位 [label,url,w,h] */
        public final List<String[]> gears = new ArrayList<String[]>();

        public boolean hasVideo(){ return !videos.isEmpty(); }
        public boolean hasImages(){ return !images.isEmpty(); }
        public boolean ok(){ return hasVideo() || hasImages(); }

        public String firstVideo(){
            return videos.isEmpty() ? "" : videos.get(0);
        }

        public long firstDurationMs(){
            if(videoDur.isEmpty()) return 0;
            try{
                double d = Double.parseDouble(videoDur.get(0));
                return (long) (d * 1000);
            }catch(Throwable t){ return 0; }
        }

        /**
         * 转成 MainActivity.render() 认识的 JSON 字段。
         *
         * 多视频：把全部视频写进 i_mix（用 | 分隔，与 i_mixDur / i_mixSize 对齐），
         *         第 1 条同时写进 i_play，方便直接播放；
         * 图片：  写进 i_imgs。
         */
        public String toResultJson(){
            StringBuilder b = new StringBuilder(2048);
            b.append('{');
            kv(b, "i_id", id);
            kv(b, "i_author", author);
            kv(b, "i_desc", text);
            kv(b, "i_time", timestampMs > 0 ? String.valueOf(timestampMs) : "");
            long dur = firstDurationMs();
            kv(b, "i_dur", dur > 0 ? String.valueOf(dur) : "");
            kv(b, "i_cover", coverUrl);
            kv(b, "i_platform", "X");

            if(hasImages()){
                StringBuilder im = new StringBuilder();
                for(String u : images){
                    if(im.length() > 0) im.append('|');
                    im.append(u);
                }
                kv(b, "i_imgs", im.toString());
            }
            if(hasVideo()){
                kv(b, "i_play", firstVideo());
                if(videos.size() > 1){
                    // 多视频（X 的一条推可以带 2~4 个视频）
                    StringBuilder vs = new StringBuilder();
                    StringBuilder ds = new StringBuilder();
                    StringBuilder ss = new StringBuilder();
                    StringBuilder ps = new StringBuilder();
                    for(int i = 0; i < videos.size(); i++){
                        if(i > 0){ vs.append('|'); ds.append('|'); ss.append('|'); ps.append('|'); }
                        vs.append(videos.get(i));
                        ds.append(i < videoDur.size() ? videoDur.get(i) : "");
                        ss.append(i < videoSize.size() ? videoSize.get(i) : "");
                        ps.append(i < videoPoster.size() ? videoPoster.get(i) : "");
                    }
                    kv(b, "i_mix", vs.toString());
                    kv(b, "i_mixDur", ds.toString());
                    kv(b, "i_mixSize", ss.toString());
                    kv(b, "i_mixPoster", ps.toString());
                }
            }
            if(gears.size() > 1){
                StringBuilder g = new StringBuilder("[");
                for(int i = 0; i < gears.size(); i++){
                    String[] gg = gears.get(i);
                    if(i > 0) g.append(",");
                    g.append("{\"g\":\"").append(esc(gg[0])).append("\",");
                    g.append("\"q\":0,\"br\":0,\"hdr\":0,\"hevc\":0,");
                    g.append("\"w\":").append(gg[2]).append(",\"h\":").append(gg[3])
                     .append(",\"fps\":0,\"u\":\"").append(esc(gg[1])).append("\"}");
                }
                g.append("]");
                kv(b, "i_gears", g.toString());
            }
            StringBuilder st = new StringBuilder();
            if(likes > 0) st.append("赞 ").append(likes);
            if(retweets > 0){
                if(st.length() > 0) st.append("  ");
                st.append("转推 ").append(retweets);
            }
            kv(b, "i_stats", st.toString());
            b.append('}');
            return b.toString();
        }

        static void kv(StringBuilder b, String k, String v){
            if(v == null || v.length() == 0) return;
            if(b.length() > 1) b.append(',');
            b.append('"').append(k).append("\":\"").append(esc(v)).append('"');
        }

        static String esc(String s){
            StringBuilder b = new StringBuilder(s.length() + 16);
            for(int i = 0; i < s.length(); i++){
                char c = s.charAt(i);
                switch(c){
                    case '"':  b.append("\\\""); break;
                    case '\\': b.append("\\\\"); break;
                    case '\n': b.append("\\n"); break;
                    case '\r': b.append("\\r"); break;
                    case '\t': b.append("\\t"); break;
                    default:
                        if(c < 0x20) b.append(String.format("\\u%04x", (int) c));
                        else b.append(c);
                }
            }
            return b.toString();
        }
    }

    // ================= 对外入口 =================

    /** 该 URL 是否属于 X / Twitter */
    public static boolean isXUrl(String url){
        if(url == null) return false;
        String u = url.toLowerCase();
        return u.contains("x.com/") || u.contains("twitter.com/")
            || u.contains("t.co/") || u.contains("fxtwitter.com/")
            || u.contains("vxtwitter.com/");
    }

    /** 从各种形态的链接里抽 tweet id：
     *   x.com/{user}/status/{id}
     *   x.com/i/status/{id}
     *   twitter.com/{user}/status/{id}
     *   x.com/i/web/status/{id}
     *   mobile.twitter.com/...
     *   也接受纯数字 id
     */
    public static String extractId(String url){
        if(url == null) return "";
        String u = url.trim();
        if(u.matches("\\d{15,25}")) return u;
        try{
            Matcher m = Pattern.compile("/status(?:es)?/(\\d{10,25})").matcher(u);
            if(m.find()) return m.group(1);
            // /i/web/status/{id} 已被上面覆盖；再兜底一次纯数字段
            m = Pattern.compile("(\\d{15,25})").matcher(u);
            if(m.find()) return m.group(1);
        }catch(Throwable t){}
        return "";
    }

    /** 主入口：解析一条 X 链接。失败返回带 err 的对象，不返回 null。
     *  纯本地直连：fxtwitter → syndication（走用户自己的网络/代理）。 */
    public static XVideo resolve(Context ctx, String url){
        XVideo v = new XVideo();
        v.pageUrl = url;
        v.ctxRef = new java.lang.ref.WeakReference<Context>(ctx);
        if(url == null || url.length() == 0){ v.err = "空链接"; return v; }
        String id = extractId(url);
        if(id.length() == 0){ v.err = "链接里没找到 tweet id"; return v; }
        v.id = id;
        Log.i(TAG, "X_DIRECT try id=" + id);
        if(tryDirectSources(ctx, v, url, id)){
            Log.i(TAG, "X_DIRECT ok id=" + id + " videos=" + v.videos.size()
                    + " imgs=" + v.images.size());
            return v;
        }
        if(!v.ok()) v.err = "所有数据源都没拿到媒体（作品可能已删除/受保护/仅登录可见，或当前网络连不上 X）";
        return v;
    }

    /** 直连数据源（用户代理优先）：fxtwitter → syndication */
    static boolean tryDirectSources(Context ctx, XVideo v, String url, String id){
        try{
            String js = httpGetText(ctx, "https://api.fxtwitter.com/i/status/" + id, 12000, false);
            if(js != null && js.length() > 100 && js.indexOf("\"tweet\"") >= 0){
                if(parseFxTwitter(js, v)){
                    Log.i(TAG, "X_FX ok id=" + id + " videos=" + v.videos.size() + " imgs=" + v.images.size());
                    return true;
                }
            } else {
                Log.i(TAG, "X_FX miss len=" + (js == null ? -1 : js.length()));
            }
        }catch(Throwable t){
            Log.i(TAG, "X_FX_ERR " + t);
        }

        try{
            String js = httpGetText(ctx,
                    "https://cdn.syndication.twimg.com/tweet-result?id=" + id + "&lang=en&token=a", 12000, false);
            if(js != null && js.length() > 100 && js.indexOf("\"id_str\"") >= 0){
                if(parseSyndication(js, v)){
                    Log.i(TAG, "X_SYN ok id=" + id + " videos=" + v.videos.size() + " imgs=" + v.images.size());
                    return true;
                }
            } else {
                Log.i(TAG, "X_SYN miss len=" + (js == null ? -1 : js.length()));
            }
        }catch(Throwable t){
            Log.i(TAG, "X_SYN_ERR " + t);
        }
        return false;
    }

    // ================= fxtwitter =================

    /**
     * fxtwitter 结构：
     * { "code":200, "tweet": {
     *     "id":"...", "url":"...", "text":"...", "created_at":"Wed Oct 21 16:06:20 +0000 2026",
     *     "likes":163, "retweets":26,
     *     "author": {"name":"...", "screen_name":"...", "id":"..."},
     *     "media": {
     *        "all":    [ ... ],
     *        "videos": [ {"type":"video","url":"https://video.twimg.com/...", "width":1280,
     *                     "height":720,"duration":431.38,"thumbnail_url":"..."} ],
     *        "photos": [ {"type":"photo","url":"https://pbs.twimg.com/media/xxx.png?name=orig",
     *                     "width":570,"height":759} ]
     *     }
     * }}
     */
    static boolean parseFxTwitter(String js, XVideo v){
        try{
            Object root = Json.parse(js);
            if(!(root instanceof java.util.Map)) return false;
            java.util.Map t = (java.util.Map) get((java.util.Map) root, "tweet");
            if(t == null) return false;

            v.text = s(get(t, "text"));
            v.authorId = s(get(t, "id"));
            java.util.Map au = (java.util.Map) get(t, "author");
            if(au != null){
                String n = s(get(au, "name"));
                String sn = s(get(au, "screen_name"));
                v.author = n.length() > 0 ? (sn.length() > 0 ? n + " @" + sn : n) : sn;
            }
            v.likes = l(get(t, "likes"));
            v.retweets = l(get(t, "retweets"));
            v.timestampMs = parseFxDate(s(get(t, "created_at")));

            // 卡片外链：media 为 null 但 card 存在（第三方视频卡片）
            java.util.Map card = (java.util.Map) get(t, "card");
            if(card != null){
                v.cardUrl = s(get(card, "url"));
                v.cardTitle = s(get(card, "title"));
            }
            if(v.cardUrl.length() == 0){
                // 旧字段 twitter_card 或 raw_text 里的 t.co 链接
                v.cardUrl = s(get(t, "twitter_card"));
            }

            java.util.Map med = (java.util.Map) get(t, "media");
            if(med == null) return true;   // 纯文字推/卡片推，也算解析成功

            Object vsObj = get(med, "videos");
            if(vsObj instanceof List){
                for(Object o : (List) vsObj){
                    if(!(o instanceof java.util.Map)) continue;
                    java.util.Map m = (java.util.Map) o;
                    // 优先从 formats[] 里挑最高码率（fxtwitter 多档视频）
                    String u = s(get(m, "url"));
                    Object fo = get(m, "formats");
                    if(fo instanceof List && ((List) fo).size() > 0){
                        long bestBr = -1;
                        String bestU = "";
                        for(Object f : (List) fo){
                            if(!(f instanceof java.util.Map)) continue;
                            java.util.Map fm = (java.util.Map) f;
                            String fu = s(get(fm, "url"));
                            if(fu.length() == 0) continue;
                            long br = l(get(fm, "bitrate"));
                            if(br > bestBr){ bestBr = br; bestU = fu; }
                        }
                        if(bestU.length() > 0) u = bestU;
                    }
                    if(u.length() == 0) continue;
                    v.videos.add(u);
                    v.videoSize.add(s(get(m, "width")) + "x" + s(get(m, "height")));
                    v.videoDur.add(s(get(m, "duration")));
                    String poster = s(get(m, "thumbnail_url"));
                    v.videoPoster.add(poster);
                    if(v.coverUrl.length() == 0) v.coverUrl = poster;
                }
            }
            Object psObj = get(med, "photos");
            if(psObj instanceof List){
                for(Object o : (List) psObj){
                    if(!(o instanceof java.util.Map)) continue;
                    String u = s(get((java.util.Map) o, "url"));
                    if(u.length() == 0) continue;
                    if(!v.images.contains(u)) v.images.add(u);
                }
            }
            if(v.coverUrl.length() == 0 && !v.images.isEmpty()) v.coverUrl = v.images.get(0);
            return true;
        }catch(Throwable e){
            Log.i(TAG, "X_FX_PARSE_ERR " + e);
            return false;
        }
    }

    /** fxtwitter 的 created_at: "Wed Oct 21 16:06:20 +0000 2026" */
    static long parseFxDate(String s){
        if(s == null || s.length() < 20) return 0;
        try{
            java.text.SimpleDateFormat f =
                    new java.text.SimpleDateFormat("EEE MMM dd HH:mm:ss Z yyyy", java.util.Locale.US);
            java.util.Date d = f.parse(s);
            return d == null ? 0 : d.getTime();
        }catch(Throwable t){ return 0; }
    }

    // ================= syndication =================

    /**
     * syndication 结构（2026-10 实测）：
     *   { "id_str":"...", "text":"...", "created_at":"...",
     *     "user":{"name":"...","screen_name":"..."},
     *     "mediaEntities":[ ... ],   // 常常是 0
     *     "video": { "aspectRatio":[16,9], "contentType":"media_entity",
     *                "durationMs":431380, "poster":"https://pbs.twimg.com/...",
     *                "variants":[ {"type":"video/mp4","src":"https://video.twimg.com/..."} ] } }
     *
     * 注意：视频 variants 有的版本在 video.variants，有的在 mediaEntities[].video_info.variants。
     * 这里两条都尝试。
     */
    static boolean parseSyndication(String js, XVideo v){
        try{
            Object root = Json.parse(js);
            if(!(root instanceof java.util.Map)) return false;
            java.util.Map r = (java.util.Map) root;

            v.text = s(get(r, "text"));
            java.util.Map u = (java.util.Map) get(r, "user");
            if(u != null){
                String n = s(get(u, "name"));
                String sn = s(get(u, "screen_name"));
                v.author = n.length() > 0 ? (sn.length() > 0 ? n + " @" + sn : n) : sn;
            }
            v.timestampMs = parseIsoDate(s(get(r, "created_at")));

            // 顶层 video
            java.util.Map vd = (java.util.Map) get(r, "video");
            if(vd != null){
                String poster = s(get(vd, "poster"));
                if(poster.length() > 0) v.coverUrl = poster;
                List vs = (List) get(vd, "variants");
                String best = pickMp4(vs, v);
                if(best.length() > 0){
                    v.videos.add(best);
                    Object ar = get(vd, "aspectRatio");
                    if(ar instanceof List && ((List) ar).size() >= 2){
                        v.videoSize.add(((List) ar).get(0) + "x" + ((List) ar).get(1));
                    } else {
                        v.videoSize.add("");
                    }
                    long durMs = l(get(vd, "durationMs"));
                    v.videoDur.add(durMs > 0 ? String.valueOf(durMs / 1000.0) : "");
                    v.videoPoster.add(poster);
                }
            }

            // mediaEntities[]（图集 / 部分视频）
            Object meObj = get(r, "mediaEntities");
            if(meObj instanceof List){
                for(Object o : (List) meObj){
                    if(!(o instanceof java.util.Map)) continue;
                    java.util.Map m = (java.util.Map) o;
                    String type = s(get(m, "type"));
                    String mu = s(get(m, "media_url_https"));
                    java.util.Map vi = (java.util.Map) get(m, "video_info");
                    if(vi != null){
                        String best = pickMp4((List) get(vi, "variants"), v);
                        if(best.length() > 0 && !v.videos.contains(best)){
                            v.videos.add(best);
                            v.videoSize.add("");
                            long durMs = l(get(vi, "duration_millis"));
                            v.videoDur.add(durMs > 0 ? String.valueOf(durMs / 1000.0) : "");
                            v.videoPoster.add(mu);
                        }
                    } else if("photo".equals(type) && mu.length() > 0){
                        if(!v.images.contains(mu)) v.images.add(mu);
                    }
                }
            }
            if(v.coverUrl.length() == 0 && !v.images.isEmpty()) v.coverUrl = v.images.get(0);
            return true;
        }catch(Throwable e){
            Log.i(TAG, "X_SYN_PARSE_ERR " + e);
            return false;
        }
    }

    /** 从 variants 里挑码率最高的 video/mp4（有 bitrate 就比码率，否则取最后一个） */
    static String pickMp4(List variants, XVideo v){
        String best = "";
        long bestBr = -1;
        if(!(variants instanceof List)) return "";
        for(Object o : (List) variants){
            if(!(o instanceof java.util.Map)) continue;
            java.util.Map m = (java.util.Map) o;
            String ct = s(get(m, "content_type"));
            if(ct.length() == 0) ct = s(get(m, "type"));
            if(ct.indexOf("mp4") < 0) continue;
            String src = s(get(m, "url"));
            if(src.length() == 0) src = s(get(m, "src"));
            if(src.length() == 0) continue;
            long br = l(get(m, "bitrate"));
            if(br >= bestBr){ bestBr = br; best = src; }
            // 档位：URL 里带 /{w}x{h}/ 尺寸
            if(v != null){
                java.util.regex.Matcher mm = Pattern.compile("/(\\d+)x(\\d+)/").matcher(src);
                String label = "MP4", gw = "0", gh = "0";
                if(mm.find()){
                    gw = mm.group(1); gh = mm.group(2);
                    label = Math.min(Integer.parseInt(gw), Integer.parseInt(gh)) + "P";
                } else if(br > 0){
                    label = (br / 1000) + "kbps";
                }
                boolean dup = false;
                for(String[] ex : v.gears) if(ex[1].equals(src)) dup = true;
                if(!dup) v.gears.add(new String[]{label, src, gw, gh});
            }
        }
        return best;
    }

    /** syndication 的 created_at 是 ISO8601 */
    static long parseIsoDate(String s){
        if(s == null || s.length() < 10) return 0;
        try{
            String t = s.replace("Z", "+0000").replace(":", "");
            // 2026-10-21T16:06:20+0000 -> yyyy-MM-dd'T'HH:mm:ssZ
            java.text.SimpleDateFormat f =
                    new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.US);
            java.util.Date d = f.parse(t);
            return d == null ? 0 : d.getTime();
        }catch(Throwable t){
            try{
                java.text.SimpleDateFormat f =
                        new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", java.util.Locale.US);
                java.util.Date d = f.parse(s.replace("Z", "+0000").replace(":", ""));
                return d == null ? 0 : d.getTime();
            }catch(Throwable t2){ return 0; }
        }
    }

    // ================= HTTP =================

    static String httpGetText(Context ctx, String url, int timeout){
        return httpGetText(ctx, url, timeout, false);
    }

    static String httpGetText(Context ctx, String url, int timeout, boolean isApi){
        HttpURLConnection c = null;
        try{
            // 一律直连（用户自己的网络/代理/TUN 自然生效）
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json,*/*");
            c.setRequestProperty("Referer", "https://x.com/");
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            int code = c.getResponseCode();
            if(code < 200 || code >= 300){
                Log.i(TAG, "X_HTTP " + code + " " + url);
                return null;
            }
            java.io.InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), "UTF-8");
        }catch(Throwable t){
            Log.i(TAG, "X_HTTP_ERR " + url + " " + t);
            return null;
        }finally{
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    // ================= 小工具 =================

    static Object get(java.util.Map m, String k){
        return m == null ? null : m.get(k);
    }

    static String s(Object o){
        if(o == null) return "";
        if(o instanceof Double){
            double d = (Double) o;
            if(d == Math.floor(d) && !Double.isInfinite(d)) return String.valueOf((long) d);
        }
        return String.valueOf(o);
    }

    static long l(Object o){
        if(o == null) return 0;
        if(o instanceof Number) return ((Number) o).longValue();
        try{ return Long.parseLong(String.valueOf(o).trim()); }catch(Throwable t){ return 0; }
    }

    /**
     * 极简 JSON 解析器（项目里没有 gson/jackson，MainActivity 也是手写的）。
     * 支持 object / array / string / number / true / false / null，
     * 处理反斜杠转义（引号、反斜杠、斜杠、n、r、t、以及 u 开头的四位十六进制）。
     */
    static class Json {
        private final String s;
        private int i = 0;

        private Json(String s){ this.s = s; }

        static Object parse(String s) throws Exception {
            Json p = new Json(s);
            p.ws();
            Object v = p.value();
            p.ws();
            return v;
        }

        private void ws(){
            while(i < s.length()){
                char c = s.charAt(i);
                if(c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
                else break;
            }
        }

        private Object value() throws Exception {
            if(i >= s.length()) return null;
            char c = s.charAt(i);
            if(c == '{') return obj();
            if(c == '[') return arr();
            if(c == '"') return str();
            if(c == 't'){ i += 4; return Boolean.TRUE; }
            if(c == 'f'){ i += 5; return Boolean.FALSE; }
            if(c == 'n'){ i += 4; return null; }
            return num();
        }

        private java.util.Map obj() throws Exception {
            java.util.Map m = new java.util.LinkedHashMap();
            i++;  // {
            ws();
            if(i < s.length() && s.charAt(i) == '}'){ i++; return m; }
            while(i < s.length()){
                ws();
                if(s.charAt(i) != '"') throw new Exception("obj key expect \" at " + i);
                String k = str();
                ws();
                if(i < s.length() && s.charAt(i) == ':') i++;
                ws();
                Object v = value();
                m.put(k, v);
                ws();
                if(i < s.length() && s.charAt(i) == ','){ i++; continue; }
                if(i < s.length() && s.charAt(i) == '}'){ i++; break; }
                throw new Exception("obj expect , or } at " + i);
            }
            return m;
        }

        private List arr() throws Exception {
            List a = new ArrayList();
            i++;  // [
            ws();
            if(i < s.length() && s.charAt(i) == ']'){ i++; return a; }
            while(i < s.length()){
                ws();
                a.add(value());
                ws();
                if(i < s.length() && s.charAt(i) == ','){ i++; continue; }
                if(i < s.length() && s.charAt(i) == ']'){ i++; break; }
                throw new Exception("arr expect , or ] at " + i);
            }
            return a;
        }

        private String str() throws Exception {
            StringBuilder b = new StringBuilder();
            i++;  // "
            while(i < s.length()){
                char c = s.charAt(i);
                if(c == '\\'){
                    char e = s.charAt(i + 1);
                    switch(e){
                        case '"':  b.append('"');  i += 2; break;
                        case '\\': b.append('\\'); i += 2; break;
                        case '/':  b.append('/');  i += 2; break;
                        case 'b':  b.append('\b'); i += 2; break;
                        case 'f':  b.append('\f'); i += 2; break;
                        case 'n':  b.append('\n'); i += 2; break;
                        case 'r':  b.append('\r'); i += 2; break;
                        case 't':  b.append('\t'); i += 2; break;
                        case 'u':
                            b.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                            i += 6; break;
                        default: b.append(e); i += 2;
                    }
                } else if(c == '"'){
                    i++; return b.toString();
                } else {
                    b.append(c); i++;
                }
            }
            throw new Exception("str not closed");
        }

        private Object num(){
            int st = i;
            while(i < s.length()){
                char c = s.charAt(i);
                if((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.'
                        || c == 'e' || c == 'E') i++;
                else break;
            }
            String n = s.substring(st, i);
            if(n.length() == 0) return null;
            try{
                if(n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0)
                    return Long.parseLong(n);
                return Double.parseDouble(n);
            }catch(Throwable t){ return null; }
        }
    }
}