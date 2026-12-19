package com.re.douyinparse;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** YouTube 播放和下载仅使用手机网络。 */
public class YtParser {

    static final String PAGE_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final int PAGE_MS = 12000;
    static final String UA = "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    /** 解析结果 */
    public static class YtVideo {
        public String id = "";
        public String title = "";
        public String author = "";
        public String thumb = "";
        public long durationSec = 0;
        public String videoUrl = "";   // YouTube CDN 视频地址
        public String audioUrl = "";
        String videoOnlyUrl = "";
        boolean webmAudio;

        boolean hasAudioLink(){ return !isPlaylist() && isDirectMedia(audioUrl) && !audioUrl.equals(videoUrl); }
        boolean hasSilentLink(){ return !isPlaylist() && isDirectMedia(videoOnlyUrl); }
        String mp3Source(String selected){
            if(hasAudioLink()) return audioUrl;
            if(!containsVideo(selected)) return "";
            if(muxedUrls.contains(selected) || (muxed && videoUrl.equals(selected))) return selected;
            return muxed && isDirectMedia(videoUrl) ? videoUrl : "";
        }
        String trackCards(){
            StringBuilder b = new StringBuilder();
            if(hasSilentLink()) b.append("【视频直链·无声】").append(videoOnlyUrl).append('\n');
            if(hasAudioLink()) b.append("【音频直链】").append(audioUrl).append('\n');
            return b.toString();
        }
        String previewStatus(){
            if(hasAudioLink() && hasSilentLink()) return "音视频轨可分别复制 · 未合成";
            if(hasAudioLink()) return "有独立音轨 · 可复制或转 MP3";
            if(hasSilentLink()) return "仅有无声视频直链";
            if(err.contains("SABR")) return "仅分段播放 · 暂无可用直链";
            if(err.contains("403")) return "媒体读取被拒绝（403）· 无可用直链";
            if(err.contains("429")) return "请求频繁（429）· 请稍后再试";
            if(err.contains("登录")) return "需在 YouTube 验证 · 无可用直链";
            return "官方播放器 · 暂无可用直链";
        }
        public boolean muxed;
        final java.util.Set<String> muxedUrls = new java.util.HashSet<String>();

        /** 每档单独判断音轨。音画合一流无需再拼独立音轨。 */
        String audioFor(String selected){
            if(selected == null || selected.isEmpty() || isRelay(selected)
                    || (muxed && selected.equals(videoUrl)) || muxedUrls.contains(selected)) return "";
            return audioUrl == null || selected.equals(audioUrl) ? "" : audioUrl;
        }
        public String err = "";
        /** 全部视频档 {标签, url}，按分辨率降序排列 */
        public final List<String[]> gears = new ArrayList<String[]>();
        public String pageUrl = "";

        /** 播放列表条目 */
        public static class Item {
            public String id = "";
            public String title = "";
            public long durSec = 0;
        }
        public final List<Item> items = new ArrayList<Item>();

        boolean containsVideo(String url){
            if(!ok() || url == null || url.isEmpty()) return false;
            if(url.equals(videoUrl)) return true;
            for(String[] g:gears) if(g.length>=2 && url.equals(g[1])) return true;
            return false;
        }
        public boolean hasMetadataOnly(){
            return !ok() && !isPlaylist() && !hasAudioLink() && !hasSilentLink() && id.matches("[A-Za-z0-9_-]{11}") && !title.isEmpty();
        }
        public boolean isPlaylist(){ return !items.isEmpty(); }
        public boolean ok(){ return (isPlaylist() || canUseMedia(videoUrl, audioFor(videoUrl))) && err.isEmpty(); }

        public String toResultJson(){
            StringBuilder b = new StringBuilder(2048);
            b.append('{');
            kv(b, "i_id", id);
            kv(b, "i_author", author);
            kv(b, "i_desc", title);
            kv(b, "i_dur", durationSec > 0 ? String.valueOf(durationSec * 1000) : "");
            kv(b, "i_cover", thumb);
            kv(b, "i_platform", "YouTube");
            if(ok() && isDirectMedia(videoUrl)) kv(b, "i_play", videoUrl);
            if(hasAudioLink()) kv(b, "i_audio", audioUrl);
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

    /** 是否 YouTube 链接 */
    public static boolean isYtUrl(String url){
        if(url == null) return false;
        String u = url.toLowerCase();
        return u.contains("youtube.com") || u.contains("youtu.be");
    }

    static boolean isRelay(String url){
        if(url == null || !url.contains("/api/yt/")) return false;
        try{
            String path = new URL(url).getPath();
            return path.endsWith("/api/yt/stream") || path.endsWith("/api/yt/file");
        }catch(Exception e){ return false; }
    }

    static boolean isDirectMedia(String url){
        if(url == null || !url.startsWith("https://")) return false;
        try{
            URL u = new URL(url);
            String host = u.getHost().toLowerCase(java.util.Locale.ROOT);
            return u.getUserInfo() == null && (u.getPort() == -1 || u.getPort() == 443) && (host.equals("googlevideo.com") || host.endsWith(".googlevideo.com"))
                    && !u.getPath().isEmpty() && !isRelay(url);
        }catch(Exception e){ return false; }
    }

    static boolean canUseMedia(String video, String audio){
        return isDirectMedia(video) && (audio == null || audio.isEmpty() || isDirectMedia(audio));
    }

    static String canonicalUrl(String input){
        String id = YtInvidious.extractId(input);
        return id.isEmpty() ? input : "https://www.youtube.com/watch?v=" + id;
    }

    private static YtVideo fromPlayer(String url, String id, YtInnerTube.Result r){
        YtVideo v = new YtVideo();
        v.pageUrl = url;
        v.id = id;
        v.title = r.title;
        v.author = r.author;
        v.durationSec = r.durationSec;
        v.thumb = "https://i.ytimg.com/vi/" + id + "/maxresdefault.jpg";
        v.videoUrl = r.videoUrl;
        v.audioUrl = r.audioUrl;
        v.muxed = r.muxed;
        v.muxedUrls.addAll(r.muxedUrls);
        v.gears.addAll(r.gears);
        v.err = r.err;
        return v;
    }

    private static YtInnerTube.Result pageResult(Context ctx, String id) throws InterruptedException {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<String> data = new AtomicReference<String>();
        final AtomicReference<String> error = new AtomicReference<String>();
        YtPageSolve.resolve(ctx,id,PAGE_MS,new YtPageSolve.Cb(){
            public void onDone(String json,String err){
                data.set(json); error.set(err); latch.countDown();
            }
        });
        YtInnerTube.Result result = new YtInnerTube.Result();
        result.id = id;
        if(!latch.await(PAGE_MS+1000,TimeUnit.MILLISECONDS)) result.err = "页面回调超时";
        else if(data.get() == null) result.err = error.get() == null ? "页面无响应" : error.get();
        else YtInnerTube.parsePublic(data.get(),result);
        return result;
    }

    static YtInnerTube.Result htmlResult(String page, String id){
        YtInnerTube.Result result = new YtInnerTube.Result();
        result.id = id;
        String raw = YtJsSolver.extractJsonObject(page, "ytInitialPlayerResponse");
        if(raw == null) result.err = page == null ? "网页请求失败" : "页面未包含播放器响应";
        else YtInnerTube.parsePublic(raw,result);
        return result;
    }

    static String localReason(String current, String next){
        if(next == null || next.isEmpty()) return current;
        if(current == null || current.isEmpty() || next.contains("LOGIN_REQUIRED")
                || next.startsWith("UNPLAYABLE") || next.startsWith("AGE_CHECK_REQUIRED")) return next;
        if(current.contains("LOGIN_REQUIRED") || current.startsWith("UNPLAYABLE")
                || current.startsWith("AGE_CHECK_REQUIRED")) return current;
        if(next.contains("SABR") || next.contains("需要签名")) return next;
        return current;
    }

    static String publicPage(String input, String id){
        if(id == null || !id.matches("[A-Za-z0-9_-]{11}")) return "";
        if(input != null && input.contains("/shorts/" + id)) return "https://www.youtube.com/shorts/" + id;
        return "https://www.youtube.com/watch?v=" + id;
    }

    private static YtVideo readyVideo(String url, String id, YtInnerTube.Result r,
                                      YtVideo meta, YtMediaCheck check){
        YtVideo ready = fromPlayer(url,id,r);
        if(ready.title.isEmpty()) ready.title = meta.title;
        if(ready.author.isEmpty()) ready.author = meta.author;
        if(ready.durationSec == 0) ready.durationSec = meta.durationSec;
        check.copyTracks(ready);
        return ready;
    }

    /**
     * 解析顺序（参考 yt-dlp）：先取 watch 页面拿 visitorData，再依次用
     * visionOS / Android VR / iOS Producer 客户端身份调 InnerTube player
     * 接口拿明文直链；都不行再退回网页 ytInitialPlayerResponse 和 WebView。
     * 只有读到真实的媒体数据才交给播放和下载。
     */
    public static YtVideo resolve(Context ctx, String input){
        YtVideo v = new YtVideo();
        if(input == null || input.trim().isEmpty()){ v.err = "空链接"; return v; }
        String id = YtInvidious.extractId(input);
        if(id.isEmpty()) return YtCatalog.load(ctx,input,false);
        String url = publicPage(input,id);
        v.id = id;
        v.pageUrl = url;
        DypLog.i("YT_START id=" + id + " route=phone page=" + (url.contains("/shorts/") ? "shorts" : "watch"));
        YtMediaCheck check = new YtMediaCheck(ctx,id);
        String reason = "";
        boolean sawSabrOnly = false;
        boolean sawLogin = false;
        // 1) watch 页面：提取 visitorData（player 接口防机器人必需），同时留作网页兜底
        String page = null;
        if(System.currentTimeMillis() >= localCooldownUntil){
            page = httpGetText(ctx,url,8500);
        }
        String visitorData = YtPlayerApi.extractVisitorData(page);
        if(visitorData.isEmpty() && System.currentTimeMillis() >= localCooldownUntil){
            // watch 页没取到（同意页/登录页等）：换 embed 页和首页再取
            visitorData = YtPlayerApi.extractVisitorData(
                    httpGetText(ctx,"https://www.youtube.com/embed/" + id,6000));
            if(visitorData.isEmpty()){
                visitorData = YtPlayerApi.extractVisitorData(
                        httpGetText(ctx,"https://www.youtube.com/",6000));
            }
        }
        DypLog.i("YT_VISITOR id=" + id + " has=" + !visitorData.isEmpty()
                + " ytLogin=" + YtPlayerApi.ytAuthReady(ctx));
        // 2) InnerTube player 接口，多客户端依次尝试
        for(YtPlayerApi.Client client : YtPlayerApi.CLIENTS){
            if(Thread.currentThread().isInterrupted()){ v.err="解析已取消"; return v; }
            if(System.currentTimeMillis() < localCooldownUntil || check.stopped()) break;
            if(client.authOnly && !YtPlayerApi.ytAuthReady(ctx)) continue;
            YtInnerTube.Result r = YtPlayerApi.fetch(ctx,id,visitorData,client);
            if(r.err.contains("429")){
                localCooldownUntil = System.currentTimeMillis() + 3 * 60 * 1000L;
            }
            copyMetadata(v,r);
            sawSabrOnly |= r.sabr && r.videos.isEmpty() && !r.manifest;
            sawLogin |= r.err.startsWith("LOGIN_REQUIRED");
            DypLog.i("YT_SOURCE id=" + id + " source=" + client.key
                    + " videos=" + r.videos.size() + " audios=" + r.audios.size()
                    + " formats=" + r.videoFormats + "/" + r.audioFormats + " sabr=" + r.sabr
                    + " manifest=" + r.manifest
                    + (r.err.isEmpty() ? "" : " err=" + r.err));
            if(check.select(r)) return readyVideo(url,id,r,v,check);
            reason = localReason(reason,r.err);
            // 视频本身不可用（已删除/私有）时换客户端也没用，直接停
            if(r.err.startsWith("ERROR") || r.err.startsWith("UNPLAYABLE")) break;
        }
        // 3) 网页 ytInitialPlayerResponse 兜底（复用已取的页面，不重复请求）
        if(page != null && !check.stopped()
                && System.currentTimeMillis() >= localCooldownUntil
                && !Thread.currentThread().isInterrupted()){
            YtInnerTube.Result r = htmlResult(page,id);
            copyMetadata(v,r);
            sawSabrOnly |= r.sabr && r.videos.isEmpty() && !r.manifest;
            sawLogin |= r.err.startsWith("LOGIN_REQUIRED");
            DypLog.i("YT_SOURCE id=" + id + " source=html"
                    + " videos=" + r.videos.size() + " audios=" + r.audios.size()
                    + " formats=" + r.videoFormats + "/" + r.audioFormats + " sabr=" + r.sabr
                    + " manifest=" + r.manifest + " config=" + r.hasStreamConfig);
            if(check.select(r)) return readyVideo(url,id,r,v,check);
            reason = localReason(reason,r.err);
        }
        // 4) WebView 页面兜底
        if(!check.stopped() && System.currentTimeMillis() >= localCooldownUntil
                && !Thread.currentThread().isInterrupted()){
            try{
                YtInnerTube.Result r = pageResult(ctx,id);
                copyMetadata(v,r);
                sawSabrOnly |= r.sabr && r.videos.isEmpty() && !r.manifest;
                sawLogin |= r.err.startsWith("LOGIN_REQUIRED");
                DypLog.i("YT_SOURCE id=" + id + " source=webview"
                        + " videos=" + r.videos.size() + " audios=" + r.audios.size()
                        + " formats=" + r.videoFormats + "/" + r.audioFormats + " sabr=" + r.sabr
                        + " manifest=" + r.manifest);
                if(check.select(r)) return readyVideo(url,id,r,v,check);
                reason = localReason(reason,r.err);
            }catch(InterruptedException e){
                Thread.currentThread().interrupt(); v.err = "解析已取消"; return v;
            }catch(Exception e){ DypLog.i("YT_PAGE_ERR " + e.getClass().getSimpleName()); }
        }
        if(Thread.currentThread().isInterrupted()){ v.err = "解析已取消"; return v; }
        if(System.currentTimeMillis() < localCooldownUntil) reason = "YouTube 请求频繁（HTTP 429），请稍后重试";
        else if(sawSabrOnly && sawLogin) reason = "仅取得 SABR 分段信息，另一页面要求登录或验证";
        else if(reason.contains("LOGIN_REQUIRED")) reason = "YouTube 要求登录或进行验证";
        else if(reason.contains("SABR")) reason = "仅提供 SABR 分段播放";
        else if(reason.isEmpty()) reason = "没有可直接读取的视频流";
        v.err = check.reason(reason);
        check.copyTracks(v);
        if(v.hasAudioLink() || v.hasSilentLink()){
            DypLog.i("YT_PARTIAL id="+id+" audio="+v.hasAudioLink()+" silentVideo="+v.hasSilentLink());
        }
        if(v.title.isEmpty() && !check.stopped() && System.currentTimeMillis() >= localCooldownUntil){
            String endpoint = "https://www.youtube.com/oembed?url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D"
                    + id + "&format=json";
            applyOEmbed(v,httpGetText(ctx,endpoint,4000));
        }
        DypLog.i("YT_LOCAL_ONLY id=" + id);
        if(v.hasMetadataOnly()) DypLog.i("YT_INFO_ONLY id=" + id + " seconds=" + v.durationSec);
        return v;
    }

    static String embedUrl(String id){
        if(id == null || !id.matches("[A-Za-z0-9_-]{11}")) return "";
        return "https://www.youtube.com/embed/" + id + "?playsinline=1&autoplay=0&fs=0";
    }

    static void applyOEmbed(YtVideo v, String json){
        if(json == null || json.isEmpty() || v.ok() || !v.title.isEmpty() || embedUrl(v.id).isEmpty()) return;
        try{
            Object body = XParser.Json.parse(json);
            if(!(body instanceof java.util.Map)) return;
            java.util.Map data = (java.util.Map)body;
            if(!"video".equals(data.get("type")) || !"YouTube".equals(data.get("provider_name"))) return;
            // 校验响应指向当前视频，不加载返回的 HTML。
            String html = s(data.get("html"));
            String src = "src=" + '"' + "https://www.youtube.com/embed/" + v.id;
            if(!html.contains(src + "?") && !html.contains(src + '"')) return;
            if(!(data.get("title") instanceof String)) return;
            v.title = s(data.get("title")).trim();
            v.author = s(data.get("author_name")).trim();
            v.thumb = "https://i.ytimg.com/vi/" + v.id + "/hqdefault.jpg";
        }catch(Exception ignored){}
    }

    private static void copyMetadata(YtVideo v, YtInnerTube.Result info){
        if(info != null && !info.title.isEmpty() && !v.id.isEmpty() && v.id.equals(info.id)){
            v.title = info.title;
            v.author = info.author;
            v.durationSec = info.durationSec;
            v.thumb = "https://i.ytimg.com/vi/" + v.id + "/hqdefault.jpg";
        }
    }

    private static volatile long localCooldownUntil;

    /** 使用手机网络读取 YouTube 网页及官方 oEmbed。 */
    static String httpGetText(Context ctx, String url, int readMs){
        HttpURLConnection c = null;
        java.io.InputStream in = null;
        try{
            c = MainActivity.openConn(ctx, url);
            boolean metadata = url.startsWith("https://www.youtube.com/oembed?");
            c.setConnectTimeout(metadata ? 3500 : 6000);
            c.setReadTimeout(readMs);
            c.setRequestProperty("User-Agent",PAGE_UA);
            if(metadata){
                c.setRequestProperty("Accept","application/json");
            }else{
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*");
                c.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
                // 桌面 UA 必须配套 Sec-Fetch 头，否则 YouTube 会退回精简页
                c.setRequestProperty("Sec-Fetch-Dest", "document");
                c.setRequestProperty("Sec-Fetch-Mode", "navigate");
                c.setRequestProperty("Sec-Fetch-Site", "none");
                c.setRequestProperty("Sec-Fetch-User", "?1");
                c.setRequestProperty("Upgrade-Insecure-Requests", "1");
                // 跳过地区同意页，否则页面里没有 visitorData
                c.setRequestProperty("Cookie", "CONSENT=YES+cb.20240101-01-p0.en+FX+1; SOCS=CAI");
            }
            int code = c.getResponseCode();
            if(code < 200 || code >= 300){
                DypLog.i("YT_LOCAL_HTTP " + code);
                // 429 限流：进入 3 分钟冷却，避免播放重试反复触发持续 429
                if(code == 429){
                    localCooldownUntil = System.currentTimeMillis() + 3 * 60 * 1000L;
                    DypLog.i("YT_LOCAL_COOLDOWN_SET 429 触发 3 分钟冷却");
                }
                return null;
            }
            in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n; int limit = metadata ? 65536 : 16777216;
            while((n = in.read(buf)) > 0){
                if(bo.size() + n > limit) return null;
                bo.write(buf, 0, n);
            }
            return new String(bo.toByteArray(), "UTF-8");
        }catch(Throwable t){
            DypLog.i("YT_LOCAL_GEX " + t.getClass().getSimpleName());
            return null;
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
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
}