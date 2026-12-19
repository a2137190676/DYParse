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
 * 酷狗音乐解析（残像 API，免登录）。
 *
 * 接口：GET https://api.cxzja.cn/api/kgmusic
 *   参数：token / msg（搜索）/ n（选序号）/ id（歌曲 hash 直取）/ br（音质）
 *   音质 br：128k / 320k / flac / flac24bit / hires / atmos / master
 *
 * 直取返回：{code:200, data:{url, quality, rid}}
 * 选歌返回：{code:200, data:{index,name,artist,album,cover,duration,url,quality,rid}}
 *
 * 输入支持：kugou 分享链接（含 hash）/ 纯 hash（32 位）/ 搜索词选第 1 首
 */
public class KgMusicParser {

    static final String TAG = "DYP";
    static final String API = "https://api.cxzja.cn/api/kgmusic";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 音质档（br → 标签），按优到差 */
    static final String[][] BRS = {
        {"master",    "母带"},
        {"atmos",     "杜比全景"},
        {"hires",     "Hi-Res"},
        {"flac24bit", "FLAC 24bit"},
        {"flac",      "无损 FLAC"},
        {"320k",      "320K"},
        {"128k",      "128K"}
    };

    public static class Song {
        public String id = "";        // song_hash
        public String name = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
        public String durationText = "";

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

    public static boolean isKgMusicUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        return s.contains("kugou.com") || s.contains("kugou.urlshare");
    }

    /** 是否酷狗 hash（32 位 hex，如 1f7e7659b9fff4fb6f71562a61bbc25f） */
    public static boolean isKgHash(String s){
        if(s == null) return false;
        return s.trim().matches("[0-9a-fA-F]{32}");
    }

    /** 输入是否被酷狗解析器接管 */
    public static boolean canHandle(String input){
        if(input == null) return false;
        String s = input.trim();
        if(s.length() == 0) return false;
        if(isKgMusicUrl(s)) return true;
        return isKgHash(s);
    }

    // ---------------- 主入口 ----------------

    /** 解析。绝不抛异常。 */
    public static Song resolve(Context ctx, String input){
        Song sg = new Song();
        if(input == null || input.trim().length() == 0){
            sg.err = "请输入酷狗音乐链接或歌曲 hash";
            return sg;
        }
        try{
            String hash = extractHash(input.trim());
            // 酷狗分享链 m.kugou.com/share/song.html?chain=xxx 里 URL 没有 hash，
            // hash 在页面内嵌 JSON 里（实测 chain=1Gu7FffG8V3 → B3A52A7A958BF0AED0EBFBA2E9A818B7）
            if(hash.length() == 0 && input.trim().toLowerCase().contains("kugou.com/share")){
                String html = httpGet(input.trim(), "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
                Log.i(TAG, "KG_PAGE len=" + (html == null ? 0 : html.length()));
                if(html != null && html.length() > 0){
                    hash = extractHash(html);
                    if(hash.length() > 0) Log.i(TAG, "KG_HASH_FROM_PAGE " + hash);
                }
            }
            if(hash.length() == 0){
                sg.err = "无法识别酷狗链接中的歌曲 hash\n请用酷狗分享链接，或直接输入 32 位 hash";
                return sg;
            }
            Log.i(TAG, "KG_ID hash=" + hash);
            sg.id = hash;
            // 元数据：酷狗官方移动接口（免费，返回歌名/歌手/专辑/封面）
            fetchMeta(sg, hash);
            // 音质档：并行收集（残像接口单档 2~15 秒，串行 7 档要 40+ 秒，
            // 并行后总耗时 = 最慢那一档）
            final String fHash = hash;
            final String[][] out = new String[BRS.length][];
            Thread[] ts = new Thread[BRS.length];
            for(int i = 0; i < BRS.length; i++){
                final int idx = i;
                ts[i] = new Thread(new Runnable(){ public void run(){
                    JSONObject d = fetchById(fHash, BRS[idx][0]);
                    if(d == null) return;
                    String u = d.optString("url", "");
                    if(u.length() > 8){
                        String fmt = u.toLowerCase().contains(".flac") ? "flac" : "mp3";
                        out[idx] = new String[]{ BRS[idx][1], u, fmt };
                    }
                }});
                ts[i].start();
            }
            for(int i = 0; i < ts.length; i++){
                try{ ts[i].join(16000); }catch(Throwable t){}
            }
            for(int i = 0; i < out.length; i++){
                if(out[i] == null) continue;
                sg.tracks.add(out[i]);
                if(sg.playUrl.length() == 0){
                    sg.playUrl = out[i][1];
                    sg.playBr = BRS[i][0];
                    sg.playLabel = out[i][0];
                }
            }
            // 元数据兜底
            if(sg.name.length() == 0 && sg.tracks.size() > 0){
                sg.name = "酷狗 " + hash.substring(0, 8);
            }
            sg.ok = sg.hasMedia();
            if(!sg.ok){
                if(sg.name.length() > 0){
                    sg.err = "《" + sg.name + "》暂无可下载音源\n可能原因：该歌曲受版权保护或需要会员\n建议：换一首试试";
                } else {
                    sg.err = "酷狗解析失败\n可能原因：网络不通或歌曲 hash 有误";
                }
            }
            Log.i(TAG, "KG_DONE n=" + sg.tracks.size() + " name=" + sg.name);
        }catch(Throwable t){
            sg.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "KG_EX " + t);
        }
        return sg;
    }

    /** 酷狗官方移动接口拿歌名/歌手/专辑/封面（免费、快、稳定） */
    static void fetchMeta(Song sg, String hash){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            String full = "https://m.kugou.com/app/i/getSongInfo.php"
                + "?cmd=playInfo&hash=" + URLEncoder.encode(hash, "UTF-8");
            c = (HttpURLConnection) new URL(full).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            // 酷狗移动接口要 Android UA + 站内 Referer，桌面 UA 会被拒
            c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            c.setRequestProperty("Referer", "https://m.kugou.com/");
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            int code = c.getResponseCode();
            in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            if(in == null) return;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            String body = new String(bo.toByteArray(), "UTF-8");
            JSONObject j = new JSONObject(body);
            if(j.optInt("errcode", -1) != 0) return;
            sg.name = j.optString("songName", "");
            sg.artist = j.optString("author_name", "");
            sg.cover = j.optString("imgUrl", "");
            // 封面 URL 里 {size} 占位符换成实际尺寸，否则图片加载失败
            if(sg.cover.length() > 0) sg.cover = sg.cover.replace("{size}", "400");
            String fileName = j.optString("fileName", "");
            if(sg.name.length() == 0 && fileName.length() > 0){
                // fileName 形如「周杰伦 - 发如雪」：拆出歌名兜底
                int sp = fileName.indexOf(" - ");
                if(sp > 0){
                    if(sg.artist.length() == 0) sg.artist = fileName.substring(0, sp).trim();
                    sg.name = fileName.substring(sp + 3).trim();
                } else {
                    sg.name = fileName;
                }
            }
            int secs = j.optInt("timeLength", 0);
            if(secs > 0) sg.durationText = String.format("%d:%02d", secs / 60, secs % 60);
            Log.i(TAG, "KG_META name=" + sg.name + " artist=" + sg.artist
                + " cover=" + (sg.cover.length() > 0));
        }catch(Throwable t){
            Log.i(TAG, "KG_META_ERR " + t.getClass().getSimpleName());
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    /** 按 hash + br 调接口，返回 data 对象；失败返回 null */
    static JSONObject fetchById(String hash, String br){
        try{
            String full = API
                + "?token=" + URLEncoder.encode(CxzMusicSecret.key(), "UTF-8")
                + "&id=" + URLEncoder.encode(hash, "UTF-8")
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

    /** 从链接/文本提取 hash */
    static String extractHash(String s){
        if(s == null) return "";
        String t = s.trim();
        if(isKgHash(t)) return t;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("([0-9a-fA-F]{32})").matcher(t);
        if(m.find()) return m.group(1);
        return "";
    }

    // ---------------- 输出 ----------------

    public static String toText(Song sg){
        if(sg == null) return "酷狗音乐解析失败";
        if(!sg.ok) return "解析失败：" + sg.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【平台】酷狗音乐\n");
        if(sg.name.length() > 0) sb.append("【歌曲】").append(sg.name).append("\n");
        if(sg.artist.length() > 0) sb.append("【歌手】").append(sg.artist).append("\n");
        if(sg.album.length() > 0) sb.append("【专辑】").append(sg.album).append("\n");
        if(sg.durationText.length() > 0) sb.append("【时长】").append(sg.durationText).append("\n");
        if(sg.cover.length() > 0) sb.append("【封面】").append(sg.cover).append("\n");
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

    /** 抓页面 HTML（酷狗分享链 hash 在页面里，不在 URL；手动跟随 302） */
    static String httpGet(String url, String ua){
        String cur = url;
        for(int hop=0; hop<5; hop++){
            HttpURLConnection c = null;
            InputStream in = null;
            try{
                c = (HttpURLConnection) new URL(cur).openConnection();
                c.setRequestMethod("GET");
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", ua == null ? UA : ua);
                c.setRequestProperty("Referer", "https://m.kugou.com/");
                int code = c.getResponseCode();
                if(code >= 300 && code < 400){
                    String loc = c.getHeaderField("Location");
                    c.disconnect(); c = null;
                    if(loc == null || loc.length() == 0) break;
                    if(loc.startsWith("/")) loc = "https://m.kugou.com" + loc;
                    else if(loc.startsWith("http://")) loc = "https://" + loc.substring(7);
                    cur = loc;
                    continue;
                }
                in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
                if(in == null) return "";
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return new String(bo.toByteArray(), "UTF-8");
            }catch(Throwable t){ return ""; }
            finally{
                try{ if(in != null) in.close(); }catch(Throwable t){}
                try{ if(c != null) c.disconnect(); }catch(Throwable t){}
            }
        }
        return "";
    }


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