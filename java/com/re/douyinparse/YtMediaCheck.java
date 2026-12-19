package com.re.douyinparse;

import android.content.Context;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 每次解析独立验证公开的媒体地址。只读取开头，不改写查询参数。 */
final class YtMediaCheck {
    private final Map<String,Boolean> results = new HashMap<String,Boolean>();
    private final Context context;
    private final String id;
    private long deadline;
    private int remaining = 14;
    private int rejected;
    private boolean missingAudio;
    private boolean invalidMedia;
    private String independentAudio = "", videoOnly = "";
    private boolean webmAudio;

    // Partial results stay separate from the playback and full-video download fields.
    void copyTracks(YtParser.YtVideo v){
        if(!id.equals(v.id)) return;
        if(v.audioUrl.isEmpty() && !independentAudio.equals(v.videoUrl)){
            v.audioUrl = independentAudio;
            v.webmAudio = webmAudio;
        }
        if(!v.ok() && !videoOnly.equals(v.audioUrl)) v.videoOnlyUrl = videoOnly;
    }

    YtMediaCheck(Context context, String id){ this.context = context; this.id = id; }

    static boolean validHeader(byte[] data, int count, String type, boolean audio){
        if(data == null || count < 12 || count > data.length) return false;
        String mime = type == null ? "" : type.toLowerCase(Locale.ROOT).split(";",2)[0].trim();
        if(!(mime.isEmpty() || "application/octet-stream".equals(mime) || "binary/octet-stream".equals(mime)
                || (audio ? "audio/mp4".equals(mime) : "video/mp4".equals(mime)))) return false;
        long size = ((data[0]&255L)<<24) | ((data[1]&255L)<<16) | ((data[2]&255L)<<8) | (data[3]&255L);
        return size >= 12 && data[4]=='f' && data[5]=='t' && data[6]=='y' && data[7]=='p';
    }

    /** Validate the prefix requested by Range, including the length when supplied. */
    static boolean validRange(String range, String length){
        if(range == null) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?i)bytes +0-([0-9]{1,4})/([0-9]{1,19}|\\*)").matcher(range.trim());
        if(!m.matches()) return false;
        try{
            long end = Long.parseLong(m.group(1));
            if(end < 11 || end > 1023) return false;
            if(!"*".equals(m.group(2)) && Long.parseLong(m.group(2)) <= end) return false;
            return length == null || Long.parseLong(length.trim()) == end + 1;
        }catch(NumberFormatException e){ return false; }
    }

    /** Full file length for a normal response or an exact resume. -1 = unknown, -2 = invalid. */
    static long downloadSize(int status, long start, String range, String length){
        try{
            long size = length == null ? -1 : Long.parseLong(length.trim());
            if(length != null && size <= 0) return -2;
            if(status == 200) return range == null ? size : -2;
            if(status != 206 || range == null || start < 0) return -2;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "(?i)bytes +([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19})").matcher(range.trim());
            if(!m.matches()) return -2;
            long end = Long.parseLong(m.group(2)), total = Long.parseLong(m.group(3));
            if(Long.parseLong(m.group(1)) != start || end < start || end != total - 1) return -2;
            return size < 0 || size == total - start ? total : -2;
        }catch(NumberFormatException e){ return -2; }
    }

    static void configure(HttpURLConnection conn){
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setRequestProperty("User-Agent",YtParser.UA);
        conn.setRequestProperty("Referer","https://www.youtube.com/");
        conn.setRequestProperty("Accept-Encoding","identity");
    }

    static boolean validWebmAudio(byte[] data,int count,String type){
        if(data == null || count < 12 || count > data.length) return false;
        String mime = type == null ? "" : type.split(";",2)[0].trim();
        return "audio/webm".equalsIgnoreCase(mime) && data[0] == 0x1a && data[1] == 0x45
                && (data[2]&255)==0xdf && (data[3]&255)==0xa3;
    }

    private boolean read(String url, boolean audio){ return read(url,audio,false); }
    private boolean read(String url, boolean audio, boolean webm){
        if(!YtParser.isDirectMedia(url)) return false;
        String key = (webm ? "w" : audio ? "a" : "v") + url;
        Boolean previous = results.get(key);
        if(previous != null) return previous.booleanValue();
        if(deadline == 0) deadline = System.nanoTime() + 15000000000L;
        long left = (deadline - System.nanoTime()) / 1000000L;
        if(remaining <= 0 || left < 200 || Thread.currentThread().isInterrupted()) return false;
        remaining--;
        HttpURLConnection conn = null;
        int status = 0;
        boolean ok = false;
        try{
            // googlevideo 直链经常先 302 到具体的 rr 节点，手动跟随并逐跳校验域名
            String target = url;
            for(int hop = 0; hop <= 3; hop++){
                if(conn != null) conn.disconnect();
                conn = MainActivity.openConn(context, target);
                configure(conn);
                conn.setConnectTimeout((int)Math.min(3000, left));
                conn.setReadTimeout((int)Math.min(3500, left));
                conn.setRequestProperty("Range","bytes=0-1023");
                status = conn.getResponseCode();
                if(status != 301 && status != 302 && status != 303
                        && status != 307 && status != 308) break;
                String loc = conn.getHeaderField("Location");
                if(loc == null || !YtParser.isDirectMedia(loc)) return false;
                target = loc;
            }
            if(status == 429){ remaining = 0; rejected = 429; }
            if(status == 403 && rejected == 0) rejected = status;
            if(status != 206 && status != 200) return false;
            String range = conn.getHeaderField("Content-Range");
            if(status == 206 && !validRange(range, conn.getHeaderField("Content-Length"))){
                invalidMedia = true;
                return false;
            }
            try(InputStream in = conn.getInputStream()){
                byte[] data = new byte[32];
                int n = 0;
                while(n < 12 && System.nanoTime() < deadline){
                    int k = in.read(data,n,data.length-n);
                    if(k <= 0) break;
                    n += k;
                }
                ok = webm ? validWebmAudio(data,n,conn.getContentType()) : validHeader(data,n,conn.getContentType(),audio);
                if(!ok) invalidMedia = true;
            }
            return ok;
        }catch(Exception ignored){ ok = false; return false; }
        finally{
            if(conn != null) conn.disconnect();
            results.put(key,Boolean.valueOf(ok));
            DypLog.i("YT_MEDIA_CHECK id=" + id + " track=" + (audio ? "audio" : "video")
                    + " http=" + status + " readable=" + ok);
        }
    }

    private static final Comparator<YtInnerTube.Track> ORDER = new Comparator<YtInnerTube.Track>(){
        public int compare(YtInnerTube.Track a,YtInnerTube.Track b){
            return a.betterThan(b) ? -1 : b.betterThan(a) ? 1 : 0;
        }
    };

    /** 先保留同画质的不同来源。验证完毕后才按分辨率合并。 */
    boolean select(YtInnerTube.Result r){
        if(!id.equals(r.id) || (!r.ok() && r.audios.isEmpty())) return false;
        if(!r.ok() && !r.videos.isEmpty()) return false;
        List<YtInnerTube.Track> videos = new ArrayList<YtInnerTube.Track>(r.videos);
        List<YtInnerTube.Track> audios = new ArrayList<YtInnerTube.Track>(r.audios);
        Collections.sort(videos,ORDER);
        Collections.sort(audios,ORDER);
        Map<Integer,String> good = new TreeMap<Integer,String>(Collections.reverseOrder());
        Set<String> muxed = new HashSet<String>();
        String selected = "", audio = "";
        int height = 0;
        boolean triedAudio = false;
        List<YtInnerTube.Track> verified = new ArrayList<YtInnerTube.Track>();
        for(YtInnerTube.Track t:videos){
            if(!t.mp4 || good.containsKey(t.height) || Thread.currentThread().isInterrupted()) continue;
            if(!t.muxed){
                if(!triedAudio){
                    triedAudio = true;
                    for(YtInnerTube.Track a:audios){
                        if(a.mp4 && !t.url.equals(a.url) && read(a.url,true)){ audio = a.url; break; }
                    }
                }
                if(audio.isEmpty() || audio.equals(t.url)){
                    missingAudio = true;
                    if(videoOnly.isEmpty() && !t.url.equals(audio) && read(t.url,false)) videoOnly = t.url;
                    continue;
                }
            }
            if(!read(t.url,false)) continue;
            verified.add(t);
            if(t.muxed) muxed.add(t.url);
            good.put(t.height,t.url);
        }
        // 默认播放档：音画合一优先；否则选 1080P 以内最高的 avc1（兼容性最好），
        // 更高的 av01/vp9 档位仍保留在 gears 里供手动切换。
        YtInnerTube.Track chosen = null;
        for(YtInnerTube.Track t:verified) if(t.muxed){ chosen = t; break; }
        if(chosen == null){
            for(YtInnerTube.Track t:verified){
                if(t.avc && t.height <= 1080 && (chosen == null || t.height > chosen.height)) chosen = t;
            }
        }
        if(chosen == null && !verified.isEmpty()) chosen = verified.get(0);
        if(chosen != null){ selected = chosen.url; height = chosen.height; }
        r.videoUrl = selected;
        r.qualityHeight = height;
        r.muxed = muxed.contains(selected);
        // Also check independent audio when only a muxed format or no video was returned.
        if(audio.isEmpty()){
            for(YtInnerTube.Track a:audios){
                if(!a.mp4 || a.url.equals(videoOnly) || good.containsValue(a.url)) continue;
                if(read(a.url,true)){ audio = a.url; break; }
            }
        }
        if(!audio.isEmpty()){
            independentAudio = audio;
            webmAudio = false;
        }else if(independentAudio.isEmpty()){
            for(YtInnerTube.Track a:audios){
                if(a.webm && !a.url.equals(videoOnly) && !good.containsValue(a.url) && read(a.url,true,true)){
                    independentAudio = a.url;
                    webmAudio = true;
                    break;
                }
            }
        }
        r.audioUrl = audio;
        r.muxedUrls.clear(); r.muxedUrls.addAll(muxed);
        r.gears.clear();
        for(Map.Entry<Integer,String> e:good.entrySet()){
            if(e.getKey()>0) r.gears.add(new String[]{e.getKey()+"P",e.getValue()});
        }
        if(selected.isEmpty() && r.err.isEmpty()) r.err = reason("未找到可读取的 MP4 音视频流");
        return !selected.isEmpty();
    }

    boolean stopped(){ return rejected == 429 || Thread.currentThread().isInterrupted(); }
    String reason(String other){
        if(rejected == 429) return "媒体请求过于频繁（HTTP 429），请稍后重试";
        if(rejected == 403) return "视频服务拒绝读取媒体（HTTP 403）";
        if(missingAudio) return "未找到可读取的配套音轨";
        if(invalidMedia) return "返回内容没有有效的 MP4 文件头";
        return other;
    }
}
