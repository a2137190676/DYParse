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
 * Apple Music 解析（残像 API，免登录）。
 *
 * 接口：GET https://api.cxzja.cn/api/Apple
 *   参数：token / msg（搜索）/ n（选序号）/ id（曲目 id）/ page / limit
 *
 * 注意（实测）：搜索与元数据可用；音频直链上游（music.gdstudio.org）
 * 拒绝签名返回 401，接口整体 code=404「NOT_FOUND」。
 * 这是上游问题，App 端做成：元数据正常出；音频失败给明确提示。
 * 上游恢复后本类无需改动即可自动拿到 play_url。
 */
public class AppleMusicParser {

    static final String TAG = "DYP";
    static final String API = "https://api.cxzja.cn/api/Apple";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    public static class Song {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
        public String durationText = "";

        public String playUrl = "";

        /** 全部音质档：{标签, url, format}（上游正常时多档） */
        public final List<String[]> tracks = new ArrayList<String[]>();

        public boolean ok = false;
        public String err = "";

        public boolean hasMedia(){ return playUrl != null && playUrl.length() > 8; }
    }

    // ---------------- URL 识别 ----------------

    public static boolean isAppleMusicUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        return s.contains("music.apple.com") || s.contains("itunes.apple.com");
    }

    /** 是否 Apple 曲目 id（9~11 位数字，如 1721464906） */
    public static boolean isAppleSongId(String s){
        if(s == null) return false;
        return s.trim().matches("\\d{9,11}");
    }

    /** 输入是否被 Apple Music 解析器接管 */
    public static boolean canHandle(String input){
        if(input == null) return false;
        String s = input.trim();
        if(s.length() == 0) return false;
        if(isAppleMusicUrl(s)) return true;
        return isAppleSongId(s);
    }

    // ---------------- 主入口 ----------------

    /** 解析。绝不抛异常。 */
    public static Song resolve(Context ctx, String input){
        Song sg = new Song();
        if(input == null || input.trim().length() == 0){
            sg.err = "请输入 Apple Music 链接或曲目 ID";
            return sg;
        }
        try{
            String id = extractId(input.trim());
            if(id.length() == 0){
                sg.err = "无法识别 Apple Music 链接中的曲目 ID\n请用 Apple Music 分享链接，或直接输入 9~11 位曲目 ID";
                return sg;
            }
            Log.i(TAG, "AM_ID id=" + id);
            sg.id = id;
            // 按 id 取：上游正常时返回 play_url + 元数据
            JSONObject d = fetchById(id);
            if(d != null){
                sg.name = d.optString("title", d.optString("name", ""));
                sg.artist = d.optString("artist", "");
                sg.album = d.optString("album", "");
                sg.cover = d.optString("artwork", d.optString("cover", ""));
                long durMs = d.optLong("duration_ms", 0);
                if(durMs > 0) sg.durationText = String.format("%d:%02d", durMs / 60000, (durMs / 1000) % 60);
                String u = d.optString("play_url", d.optString("url", ""));
                if(u.length() > 8){
                    sg.playUrl = u;
                    String fmt = u.toLowerCase().contains(".flac") ? "flac"
                               : (u.toLowerCase().contains(".m4a") ? "m4a" : "mp3");
                    sg.tracks.add(new String[]{ "默认音质", u, fmt });
                }
                String detail = d.optString("detail", "");
                if(sg.name.length() == 0 && detail.length() > 0){
                    // 上游 401 拒签时 data 里只有 detail 说明；此时搜索兜底拿元数据
                    Log.i(TAG, "AM_AUDIO_UPSTREAM " + detail.substring(0, Math.min(120, detail.length())));
                }
            }
            // 元数据兜底：搜索接口拿 title/artist/album/artwork
            if(sg.name.length() == 0){
                fetchMetaBySearch(sg, id);
            }
            sg.ok = sg.hasMedia();
            if(!sg.ok){
                if(sg.name.length() > 0){
                    sg.err = "《" + sg.name + "》音频直链暂不可用\n"
                        + "原因：残像 Apple 音频上游（music.gdstudio.org）签名被拒（401），"
                        + "属上游故障，恢复后即可正常解析下载。\n"
                        + "当前可查看元数据（歌名/歌手/专辑/封面/时长）。";
                } else {
                    sg.err = "Apple Music 解析失败\n可能原因：网络不通、曲目 ID 有误或上游音频源故障";
                }
            }
            Log.i(TAG, "AM_DONE ok=" + sg.ok + " name=" + sg.name + " v=" + sg.hasMedia());
        }catch(Throwable t){
            sg.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "AM_EX " + t);
        }
        return sg;
    }

    /** 按 id 取，返回 data 对象（可能只有 detail 说明）；失败返回 null */
    static JSONObject fetchById(String id){
        try{
            String full = API
                + "?token=" + URLEncoder.encode(CxzMusicSecret.key(), "UTF-8")
                + "&id=" + URLEncoder.encode(id, "UTF-8");
            String body = get(full);
            if(body == null || body.length() == 0) return null;
            JSONObject j = new JSONObject(body);
            int code = j.optInt("code", -1);
            if(code != 200){
                // 404 时 data.detail 有上游拒签说明，仍返回 data 供上层提取
                Object dO = j.opt("data");
                if(dO instanceof JSONObject) return (JSONObject) dO;
                return null;
            }
            Object dO = j.opt("data");
            if(dO instanceof JSONObject) return (JSONObject) dO;
            return null;
        }catch(Throwable t){
            return null;
        }
    }

    /** 搜索兜底元数据：用 id 搜不到时按 id 数字无意义，改为不做二次搜索（避免空耗） */
    static void fetchMetaBySearch(Song sg, String id){
        // Apple 搜索按 id 无法命中，元数据必须靠 id 直取接口。
        // 直取失败时（上游故障）保持空元数据，界面用「Apple 曲目 <id>」占位。
        sg.name = "Apple 曲目 " + id;
    }

    /** 从链接/文本提取曲目 ID */
    static String extractId(String s){
        if(s == null) return "";
        String t = s.trim();
        if(isAppleSongId(t)) return t;
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(\\d{9,11})").matcher(t);
        if(m.find()) return m.group(1);
        return "";
    }

    // ---------------- 输出 ----------------

    public static String toText(Song sg){
        if(sg == null) return "Apple Music 解析失败";
        if(!sg.ok){
            // 有元数据但没音频：展示元数据 + 说明（不算完全失败）
            if(sg.name.length() > 0){
                StringBuilder sb = new StringBuilder();
                sb.append("【平台】Apple Music\n");
                sb.append("【歌曲】").append(sg.name).append("\n");
                if(sg.artist.length() > 0) sb.append("【歌手】").append(sg.artist).append("\n");
                if(sg.album.length() > 0) sb.append("【专辑】").append(sg.album).append("\n");
                if(sg.durationText.length() > 0) sb.append("【时长】").append(sg.durationText).append("\n");
                if(sg.cover.length() > 0) sb.append("【封面】").append(sg.cover).append("\n");
                sb.append("\n【说明】").append(sg.err).append("\n");
                return sb.toString();
            }
            return "解析失败：" + sg.err;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【平台】Apple Music\n");
        sb.append("【歌曲】").append(sg.name).append("\n");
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