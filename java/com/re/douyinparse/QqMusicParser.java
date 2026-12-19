package com.re.douyinparse;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * QQ音乐解析（残像 API，免登录）。
 *
 * 接口：GET https://api.cxzja.cn/api/qqmusic
 *   参数：token / msg（搜索关键词）/ n（选序号）/ id（歌曲 mid）/ br（音质）
 *   音质 br：flac / 320 / 128 / m4a（默认 320）
 *
 * 直取返回：{code:200, data:{song_id,name,artist,album,duration,cover,
 *           play_url,lyrics,bitrate,quality_name}}
 *
 * 输入支持：y.qq.com 分享链接（含 mid）/ 纯 mid / 搜索词
 */
public class QqMusicParser {

    static final String TAG = "DYP";
    static final String API = "https://api.cxzja.cn/api/qqmusic";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 音质档（br → 标签），按优到差 */
    static final String[][] BRS = {
        {"flac", "无损 FLAC"},
        {"320",  "320K 高清"},
        {"128",  "128K"},
        {"m4a",  "M4A"}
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

    public static boolean isQqMusicUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        return s.contains("y.qq.com") || s.contains("i.y.qq.com")
            || s.contains("qqmusic.qq.com") || s.contains("c.y.qq.com");
    }

    /** 是否 QQ 音乐 mid（14 位字母数字，如 0039MnYb0qxYhV） */
    public static boolean isQqMid(String s){
        if(s == null) return false;
        return s.trim().matches("[0-9A-Za-z]{14}");
    }

    /** 输入是否被 QQ 音乐解析器接管 */
    public static boolean canHandle(String input){
        if(input == null) return false;
        String s = input.trim();
        if(s.length() == 0) return false;
        if(isQqMusicUrl(s)) return true;
        return isQqMid(s);
    }

    // ---------------- 主入口 ----------------

    /** 解析。绝不抛异常。 */
    public static Song resolve(Context ctx, String input){
        Song sg = new Song();
        if(input == null || input.trim().length() == 0){
            sg.err = "请输入 QQ 音乐链接或歌曲 ID";
            return sg;
        }
        try{
            // 短链（c6.y.qq.com/base/fcgi-bin/u?__=xxx）里没有 mid，必须先 302 展开
            String real = expandShort(input.trim());
            if(real != null && real.length() > 0) Log.i(TAG, "QQ_EXPAND " + real.substring(0, Math.min(120, real.length())));
            String mid = extractMid(real != null ? real : input.trim());
            if(mid.length() == 0){
                sg.err = "无法识别 QQ 音乐链接中的歌曲 ID\n请用 QQ 音乐分享链接，或直接输入 14 位歌曲 ID";
                return sg;
            }
            Log.i(TAG, "QQ_ID mid=" + mid);
            // 逐档收集音质（flac/320/128/m4a）
            for(int i = 0; i < BRS.length; i++){
                JSONObject d = fetchById(mid, BRS[i][0]);
                if(d == null) continue;
                if(sg.name.length() == 0){
                    sg.id = d.optString("song_id", mid);
                    sg.name = d.optString("name", "");
                    sg.artist = d.optString("artist", "");
                    sg.album = d.optString("album", "");
                    sg.durationText = d.optString("duration", "");
                    sg.cover = d.optString("cover", "");
                    sg.lyric = d.optString("lyrics", "");
                }
                String u = d.optString("play_url", "");
                if(u.length() > 8){
                    String fmt = u.toLowerCase().contains(".flac") ? "flac"
                               : (u.toLowerCase().contains(".m4a") ? "m4a" : "mp3");
                    sg.tracks.add(new String[]{ BRS[i][1], u, fmt });
                    if(sg.playUrl.length() == 0){
                        sg.playUrl = u;
                        sg.playBr = BRS[i][0];
                        sg.playLabel = BRS[i][1];
                    }
                }
            }
            sg.ok = sg.hasMedia();
            if(!sg.ok){
                if(sg.name.length() > 0){
                    sg.err = "《" + sg.name + "》暂无可下载音源\n可能原因：该歌曲受版权保护或需要会员\n建议：换一首试试";
                } else {
                    sg.err = "QQ 音乐解析失败\n可能原因：网络不通或歌曲 ID 有误";
                }
            }
        }catch(Throwable t){
            sg.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "QQ_EX " + t);
        }
        return sg;
    }

    /** 按 mid + br 调接口，返回 data 对象；失败返回 null */
    static JSONObject fetchById(String mid, String br){
        try{
            String full = API
                + "?token=" + URLEncoder.encode(CxzMusicSecret.key(), "UTF-8")
                + "&id=" + URLEncoder.encode(mid, "UTF-8")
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

    /** 从链接/文本提取 mid（优先精确参数，避免误取 hosteuin 等 14 位值） */
    static String extractMid(String s){
        if(s == null) return "";
        String t = s.trim();
        if(isQqMid(t)) return t;
        // 1) 精确参数 songmid= / mid= / songMid=
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(?:songmid|songMid|mid)=([0-9A-Za-z]{14})").matcher(t);
        if(m.find()) return m.group(1);
        // 2) 路径 /songDetail/<mid> /v8/playsong.html?...songmid=<mid>
        m = java.util.regex.Pattern
            .compile("/(?:songDetail|song)/([0-9A-Za-z]{14})").matcher(t);
        if(m.find()) return m.group(1);
        // 3) 兜底：扫所有 14 位，跳过明显非 mid 的（含 hosteuin 常见前缀）
        m = java.util.regex.Pattern.compile("([0-9A-Za-z]{14})").matcher(t);
        while(m.find()){
            String cand = m.group(1);
            // mid 常以 00 或 0 开头；hosteuin 是随机字母，排除纯小写字母为主的值
            int digit = 0;
            for(int i=0;i<cand.length();i++) if(Character.isDigit(cand.charAt(i))) digit++;
            if(cand.startsWith("00") || digit >= 2) return cand;
        }
        return "";
    }

    /** 通用短链展开（跟随 302），失败返回 null。QQ 短链 c6.y.qq.com 必须走这里 */
    static String expandShort(String url){
        String cur = url;
        for(int i=0;i<6;i++){
            HttpURLConnection c = null;
            try{
                c = (HttpURLConnection) new URL(cur).openConnection();
                c.setRequestMethod("GET");
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000); c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent", UA);
                int code = c.getResponseCode();
                if(code >= 300 && code < 400){
                    String loc = c.getHeaderField("Location");
                    if(loc == null || loc.length() == 0) return cur;
                    if(loc.startsWith("/")){
                        URL b = new URL(cur);
                        loc = b.getProtocol() + "://" + b.getHost() + loc;
                    }
                    cur = loc;
                    continue;
                }
                return cur;
            }catch(Throwable t){
                Log.i(TAG, "QQ_EXPAND_ERR " + t.getClass().getSimpleName());
                return cur;
            }finally{
                try{ if(c != null) c.disconnect(); }catch(Throwable t){}
            }
        }
        return cur;
    }

    // ---------------- 输出 ----------------

    public static String toText(Song sg){
        if(sg == null) return "QQ 音乐解析失败";
        if(!sg.ok) return "解析失败：" + sg.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【平台】QQ音乐\n");
        sb.append("【歌曲】").append(sg.name).append("\n");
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