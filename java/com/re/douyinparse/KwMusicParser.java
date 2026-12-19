package com.re.douyinparse;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷我音乐解析（残像 API，免登录）。
 *
 * 接口：GET https://api.cxzja.cn/api/kwmusic
 *   参数：token / msg（搜索歌手）/ id（歌曲 ID）/ br（音质）
 *   音质 br：flac / 320 / 128（实测 br=flac 返回 .flac 直链）
 *
 * 直取返回：{code:200, data:{song_id, play_url, lyrics}}
 * 搜索返回：{code:200, data:{artist, count, songs:[{song_id,name,singer,album,duration,cover}]}}
 */
public class KwMusicParser {

    static final String TAG = "DYP";
    static final String API = "https://api.cxzja.cn/api/kwmusic";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 音质档（br → 标签），按优到差 */
    static final String[][] BRS = {
        {"hires", "Hi-Res 母带"},   // 实测返回 4000kflac，比 flac(2000k) 更高
        {"flac",  "无损 FLAC"},     // 2000kflac
        {"320",   "320K"},
        {"128",   "128K"}
    };

    public static class Song {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
        public String durationText = "";
        public String lyric = "";

        public String playUrl = "";
        public String playBr = "";
        public String playLabel = "";

        /** 全部音质档：{标签, url, format} */
        public final List<String[]> tracks = new ArrayList<String[]>();

        public boolean ok = false;
        public String err = "";

        public boolean hasMedia(){ return playUrl != null && playUrl.length() > 8; }
    }

    // ---------------- URL 识别 ----------------

    public static boolean isKwMusicUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        return s.contains("kuwo.cn") || s.contains("kwmusic");
    }

    /** 是否酷我歌曲 ID（纯数字，5~9 位，如 228908） */
    public static boolean isKwSongId(String s){
        if(s == null) return false;
        return s.trim().matches("\\d{5,9}");
    }

    /** 输入是否被酷我解析器接管 */
    public static boolean canHandle(String input){
        if(input == null) return false;
        String s = input.trim();
        if(s.length() == 0) return false;
        if(isKwMusicUrl(s)) return true;
        return isKwSongId(s);
    }

    // ---------------- 主入口 ----------------

    /** 解析。绝不抛异常。 */
    public static Song resolve(Context ctx, String input){
        Song sg = new Song();
        if(input == null || input.trim().length() == 0){
            sg.err = "请输入酷我音乐链接或歌曲 ID";
            return sg;
        }
        try{
            String id = extractId(input.trim());
            if(id.length() == 0){
                sg.err = "无法识别酷我链接中的歌曲 ID\n请用酷我分享链接，或直接输入歌曲 ID";
                return sg;
            }
            Log.i(TAG, "KW_ID id=" + id);
            sg.id = id;
            // 元数据：酷我移动分享页 SSR（免费免签名，返回封面/歌名/歌手/专辑）
            fetchMeta(sg, id);
            // 音质档并行收集（flac/320/128）
            final String fId = id;
            final String[][] out = new String[BRS.length][];
            final String[] lyricHolder = new String[]{ "" };
            Thread[] ts = new Thread[BRS.length];
            for(int i = 0; i < BRS.length; i++){
                final int idx = i;
                ts[i] = new Thread(new Runnable(){ public void run(){
                    JSONObject d = fetchById(fId, BRS[idx][0]);
                    if(d == null) return;
                    String u = d.optString("play_url", "");
                    if(u.length() > 8){
                        String fmt = u.toLowerCase().contains(".flac") ? "flac" : "mp3";
                        out[idx] = new String[]{ BRS[idx][1], u, fmt };
                    }
                    // 歌词：任何一档成功都带上（synchronized 防并发写）
                    String ly = d.optString("lyrics", "");
                    if(ly.length() > 0){
                        synchronized(lyricHolder){ if(lyricHolder[0].length() == 0) lyricHolder[0] = ly; }
                    }
                }});
                ts[i].start();
            }
            for(int i = 0; i < ts.length; i++){
                try{ ts[i].join(16000); }catch(Throwable t){}
            }
            sg.lyric = lyricHolder[0];
            for(int i = 0; i < out.length; i++){
                if(out[i] == null) continue;
                sg.tracks.add(out[i]);
                if(sg.playUrl.length() == 0){
                    sg.playUrl = out[i][1];
                    sg.playBr = BRS[i][0];
                    sg.playLabel = out[i][0];
                }
            }
            // 元数据：搜索接口按 id 拿不到歌名时，用 msg 搜索太重；这里用「酷我 + id」兜底
            if(sg.name.length() == 0){
                sg.name = "酷我 " + id;
            }
            sg.ok = sg.hasMedia();
            if(!sg.ok){
                if(sg.name.length() > 0){
                    sg.err = "《" + sg.name + "》暂无可下载音源\n可能原因：该歌曲受版权保护或需要会员\n建议：换一首试试";
                } else {
                    sg.err = "酷我解析失败\n可能原因：网络不通或歌曲 ID 有误";
                }
            }
            Log.i(TAG, "KW_DONE n=" + sg.tracks.size() + " name=" + sg.name);
        }catch(Throwable t){
            sg.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "KW_EX " + t);
        }
        return sg;
    }

    /** 按 id + br 调接口，返回 data 对象；失败返回 null */
    static JSONObject fetchById(String id, String br){
        try{
            String full = API
                + "?token=" + URLEncoder.encode(CxzMusicSecret.key(), "UTF-8")
                + "&id=" + URLEncoder.encode(id, "UTF-8")
                + "&br=" + URLEncoder.encode(br, "UTF-8");
            String body = get(full);
            if(body == null || body.length() == 0) return null;
            JSONObject j = new JSONObject(body);
            if(j.optInt("code", -1) != 200) return null;
            Object dO = j.opt("data");
            if(dO instanceof JSONObject) return (JSONObject) dO;
            return null;
        }catch(Throwable t){
            return null;
        }
    }

    /** 酷我移动分享页 SSR 元数据（免费免签名）：封面/歌名/歌手/专辑 */
    static void fetchMeta(Song sg, String id){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            // 酷我的分享页链式 301：https /yinyue/ → https /h5app/single/ → http /newh5app/play_detail/
            // 末跳是 https→http 降级，HttpURLConnection 默认拒绝，必须手动跟随
            String full = "https://m.kuwo.cn/yinyue/" + id;
            for(int hop = 0; hop < 4; hop++){
                c = (HttpURLConnection) new URL(full).openConnection();
                c.setRequestMethod("GET");
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(8000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
                int code = c.getResponseCode();
                if(code == 301 || code == 302 || code == 307 || code == 308){
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    c = null;
                    if(loc == null || loc.length() == 0) break;
                    // 相对路径补全
                    if(loc.startsWith("/")){
                        loc = "https://m.kuwo.cn" + loc;
                    } else if(loc.startsWith("http://")){
                        // 末跳酷我给的是 http（降级），但同路径 https 可用，强制升 https 避免明文被拒
                        loc = "https://" + loc.substring(7);
                    } else if(!loc.startsWith("http")){
                        loc = full.substring(0, full.lastIndexOf('/') + 1) + loc;
                    }
                    full = loc;
                    continue;
                }
                if(code < 200 || code >= 300){
                    Log.i(TAG, "KW_META_HTTP " + code);
                    in = c.getErrorStream();
                    if(in == null) return;
                    ByteArrayOutputStream bo2 = new ByteArrayOutputStream();
                    byte[] b2 = new byte[8192];
                    int n2;
                    while((n2 = in.read(b2)) > 0) bo2.write(b2, 0, n2);
                    parseMetaHtml(sg, new String(bo2.toByteArray(), "UTF-8"));
                    return;
                }
                in = c.getInputStream();
                if(in == null) return;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                String html = new String(bo.toByteArray(), "UTF-8");
                parseMetaHtml(sg, html);
                Log.i(TAG, "KW_META name=" + sg.name + " artist=" + sg.artist
                    + " cover=" + (sg.cover.length() > 0) + " final=" + full);
                return;
            }
            Log.i(TAG, "KW_META_REDIR_LOOP");
        }catch(Throwable t){
            Log.i(TAG, "KW_META_ERR " + t.getClass().getSimpleName());
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    /** 从酷我分享页 HTML 提取元数据 */
    static void parseMetaHtml(Song sg, String html){
        if(html == null || html.length() < 100) return;
        // 封面：<meta itemprop="image" content="https://img2.kuwo.cn/...jpg">
        java.util.regex.Matcher mCover = java.util.regex.Pattern
            .compile("itemprop=\"image\" content=\"(https?://[^\"]+)\"").matcher(html);
        if(mCover.find()){
            sg.cover = mCover.group(1);
            // 500 尺寸封面换 800 高清
            sg.cover = sg.cover.replace("/500/", "/800/");
        }
        // 歌名：<title>晴天_周杰伦</title>
        java.util.regex.Matcher mTitle = java.util.regex.Pattern
            .compile("<title>([^<]+)</title>").matcher(html);
        if(mTitle.find()){
            String t = mTitle.group(1).trim();
            int sp = t.indexOf('_');
            if(sp > 0){
                sg.name = t.substring(0, sp).trim();
                if(sg.artist.length() == 0) sg.artist = t.substring(sp + 1).trim();
            } else if(sp == 0 && t.length() > 1){
                sg.name = t.substring(1).trim();
            } else {
                sg.name = t;
            }
        }
        // 歌手：<meta itemprop="name" content="周杰伦-晴天高音质在线试听">
        if(sg.artist.length() == 0){
            java.util.regex.Matcher mArtist = java.util.regex.Pattern
                .compile("itemprop=\"name\" content=\"([^\"]+)-[^\"]*高音质在线试听").matcher(html);
            if(mArtist.find()) sg.artist = mArtist.group(1).trim();
        }
        // 专辑：页面内嵌 name:"叶惠美"
        if(sg.album.length() == 0){
            java.util.regex.Matcher mAlbum = java.util.regex.Pattern
                .compile("name:\"([^\"]{1,60})\"").matcher(html);
            if(mAlbum.find()) sg.album = mAlbum.group(1);
        }
    }

    /** 从链接/文本提取歌曲 ID */
    static String extractId(String s){
        if(s == null) return "";
        String t = s.trim();
        if(isKwSongId(t)) return t;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(\\d{5,9})").matcher(t);
        if(m.find()) return m.group(1);
        return "";
    }

    // ---------------- 输出 ----------------

    public static String toText(Song sg){
        if(sg == null) return "酷我音乐解析失败";
        if(!sg.ok) return "解析失败：" + sg.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【平台】酷我音乐\n");
        if(sg.name.length() > 0) sb.append("【歌曲】").append(sg.name).append("\n");
        if(sg.artist.length() > 0) sb.append("【歌手】").append(sg.artist).append("\n");
        if(sg.album.length() > 0) sb.append("【专辑】").append(sg.album).append("\n");
        if(sg.durationText.length() > 0) sb.append("【时长】").append(sg.durationText).append("\n");
        if(sg.cover.length() > 0) sb.append("【封面】").append(sg.cover).append("\n");
        if(sg.lyric.length() > 0 && sg.lyric.length() < 2000){
            sb.append("【歌词】").append(sg.lyric).append("\n");
        }
        java.util.HashSet<String> seenU = new java.util.HashSet<String>();
        for(int i = 0; i < sg.tracks.size(); i++){
            String[] tk = sg.tracks.get(i);
            if(tk == null || tk.length < 2) continue;
            String tu = tk[1] == null ? "" : tk[1];
            if(tu.length() == 0 || !seenU.add(tu)) continue;
            String lb = (tk[0] == null || tk[0].length() == 0) ? ("第 " + (i + 1) + " 档") : tk[0];
            sb.append("【音质直链·").append(lb).append("】").append(tu).append("\n");
        }
        sb.append("【音频直链】").append(sg.playUrl);
        return sb.toString();
    }

    public static String[] toMedia(Song sg){
        if(sg == null || !sg.ok) return new String[]{"", "", ""};
        return new String[]{"", sg.playUrl, sg.cover};
    }

    // ---------------- HTTP ----------------

    static String get(String url){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            int code = c.getResponseCode();
            in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            if(in == null) return "";
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        }catch(Throwable t){
            return "";
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }
}