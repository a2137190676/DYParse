package com.re.douyinparse;

import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 公开页面中的播放器 JSON。此类只解码数据，不发起网络请求。 */
public class YtInnerTube {
    public static class Result {
        public String id = "";
        public String title = "";
        public String author = "";
        public String thumb = "";
        public long durationSec = 0;
        public String videoUrl = "";
        public String audioUrl = "";
        public String err = "";
        public int qualityHeight = 0;
        public boolean muxed;
        boolean sabr, hasStreamConfig, manifest;
        int videoFormats, audioFormats;
        final List<Track> videos = new ArrayList<Track>();
        final List<Track> audios = new ArrayList<Track>();
        public final java.util.Set<String> muxedUrls = new java.util.HashSet<String>();
        /** 全部视频档 {标签, url} —— 最高画质在前 */
        public final List<String[]> gears = new ArrayList<String[]>();
        public boolean ok(){ return err.isEmpty() && !videoUrl.isEmpty(); }
    }

    public static void parsePublic(String raw, Result r){ parse(raw, r); }

    private static Map<?, ?> object(Object o){
        return o instanceof Map ? (Map<?, ?>)o : Collections.emptyMap();
    }

    private static String text(Map<?, ?> obj, String key){
        Object value = obj.get(key);
        return value instanceof String ? (String)value : "";
    }

    static final class Track {
        final String url;
        final int height;
        final long bitrate;
        final boolean muxed, mp4, webm, avc;
        /** 编码兼容性排序：avc1 最稳，av01 很多机器没硬解。 */
        final int codecRank;

        Track(Map<?, ?> item, String type, String url, boolean muxed){
            this.url = url;
            this.muxed = muxed;
            String mime = type.split(";",2)[0].trim();
            mp4 = "audio/mp4".equals(mime) || "video/mp4".equals(mime);
            webm = "audio/webm".equals(mime);
            String lower = type.toLowerCase(java.util.Locale.ROOT);
            avc = lower.contains("avc1");
            codecRank = avc ? 3 : lower.contains("vp09") || lower.contains("vp9") ? 2
                    : lower.contains("av01") ? 1 : 0;
            bitrate = YtParser.l(item.get("bitrate"));
            int h = (int)YtParser.l(item.get("height"));
            if(h <= 0){
                Matcher m = Pattern.compile("(\\d{2,4})p").matcher(text(item,"qualityLabel") + " " + text(item,"resolution"));
                if(m.find()) h = Integer.parseInt(m.group(1));
            }
            height = h;
        }

        boolean betterThan(Track other){
            if(other == null) return true;
            if(muxed != other.muxed) return muxed;
            if(mp4 != other.mp4) return mp4;
            if(height != other.height) return height > other.height;
            if(codecRank != other.codecRank) return codecRank > other.codecRank;
            return bitrate > other.bitrate;
        }
    }

    /** Only inspect the two format arrays belonging to this player response. */
    static void parse(String raw, Result r){
        r.videoUrl = r.audioUrl = r.title = r.author = r.err = "";
        r.gears.clear();
        r.muxedUrls.clear();
        r.videos.clear(); r.audios.clear();
        r.qualityHeight = 0;
        r.muxed = false;
        r.sabr = r.hasStreamConfig = r.manifest = false;
        r.videoFormats = r.audioFormats = 0;
        r.durationSec = 0;
        try{
            Map<?, ?> root = object(XParser.Json.parse(raw));
            if(root.isEmpty()){ r.err = "播放器响应格式错误"; return; }
            Map<?, ?> details = object(root.get("videoDetails"));
            String id = text(details, "videoId");
            if(!id.isEmpty() && !r.id.isEmpty() && !id.equals(r.id)){
                r.err = "播放器返回了其他视频"; return;
            }
            if(!id.isEmpty()) r.id = id;
            Map<?, ?> play = object(root.get("playabilityStatus"));
            String status = text(play, "status");
            if(!status.isEmpty() && !"OK".equals(status)){
                String reason = text(play,"reason").replace('\n',' ').replace('\r',' ').trim();
                if(reason.length() > 96) reason = reason.substring(0,96);
                if(reason.contains("://")) reason = "";
                r.err = status + (reason.isEmpty() ? "" : " " + reason);
                return;
            }
            if(root.get("error") instanceof Map){
                Map<?, ?> error = object(root.get("error"));
                r.err = "播放器接口错误 " + YtParser.l(error.get("code")) + " " + text(error,"status");
                return;
            }
            r.title = text(details, "title");
            r.author = text(details, "author");
            r.durationSec = YtParser.l(details.get("lengthSeconds"));
            Map<?, ?> sd = object(root.get("streamingData"));
            r.sabr = sd.containsKey("serverAbrStreamingUrl");
            r.manifest = sd.containsKey("hlsManifestUrl") || sd.containsKey("dashManifestUrl");
            Map<?,?> media = object(object(root.get("playerConfig")).get("mediaCommonConfig"));
            r.hasStreamConfig = !text(object(media.get("mediaUstreamerRequestConfig")),"videoPlaybackUstreamerConfig").isEmpty();
            Track video = null, audio = null;
            Map<Integer, Track> heights = new TreeMap<Integer, Track>(Collections.reverseOrder());
            int count = 0, encoded = 0;
            for(String key : new String[]{"formats", "adaptiveFormats"}){
                Object formats = sd.get(key);
                if(!(formats instanceof List)) continue;
                for(Object entry : (List<?>)formats){
                    Map<?, ?> item = object(entry);
                    count++;
                    String mime = text(item, "mimeType");
                    if(mime.isEmpty()) mime = text(item, "type");
                    if(mime.startsWith("video/")) r.videoFormats++;
                    else if(mime.startsWith("audio/")) r.audioFormats++;
                    String url = text(item, "url");
                    if(url.isEmpty()){
                        if(item.containsKey("signatureCipher") || item.containsKey("cipher")) encoded++;
                        continue;
                    }
                    if(!YtParser.isDirectMedia(url)) continue;
                    if(mime.startsWith("video/")){
                        Track track = new Track(item,mime,url,"formats".equals(key));
                        r.videos.add(track);
                        if(track.muxed) r.muxedUrls.add(url);
                        if(track.betterThan(video)) video = track;
                        if(track.height > 0 && track.betterThan(heights.get(track.height))) heights.put(track.height,track);
                    }else if(mime.startsWith("audio/")){
                        Track track = new Track(item,mime,url,false);
                        r.audios.add(track);
                        if(track.betterThan(audio)) audio = track;
                    }
                }
            }
            if(video == null){
                if(sd.containsKey("serverAbrStreamingUrl")) r.err = "SABR 响应没有视频直链";
                else if(encoded > 0) r.err = "视频格式需要签名，未提供直链";
                else if(sd.containsKey("hlsManifestUrl") || sd.containsKey("dashManifestUrl")) r.err = "仅返回流媒体清单";
                else if(count > 0) r.err = "没有可用的视频地址（格式数 " + count + "）";
                else r.err = sd.isEmpty() ? "播放器未返回 streamingData" : "播放器未返回音视频格式";
                return;
            }
            r.videoUrl = video.url;
            r.qualityHeight = video.height;
            r.muxed = video.muxed;
            if(audio != null) r.audioUrl = audio.url;
            for(Track track : heights.values()) r.gears.add(new String[]{track.height + "P",track.url});
        }catch(Exception e){
            r.err = "播放器响应格式错误 " + e.getClass().getSimpleName();
        }
    }

    public static String extractId(String url){ return YtInvidious.extractId(url); }
}
