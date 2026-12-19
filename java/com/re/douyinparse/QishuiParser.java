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
 * 汽水音乐解析（BugPk-Api 统一接口，免 Cookie）。
 *
 * 接口：GET https://api-new.ifphp.com/api/qishui?key=KEY&...
 *   参数：url（分享链接）/ id（track_id 或 MV vid）/ keywords（搜索）
 *         type=music/search；level=期望音质/画质；limit/offset 搜索分页
 *   返回：{code:200, msg:"...", data:{...}}
 *
 * 字段（统一 JSON 3.0 风格）：
 *   type: music=mv；name/singer/album/cover；duration_ms/full_duration_ms
 *   url=主播放地址；qualities[]=全部档位（label/level/br/size/format/codec）
 *   lyric/tlyric=歌词；preview=是否试听；extra.locked_qualities=无权限档位
 *
 * 设计原则（同 Music163Parser）：
 *   · 走第三方公开 API，不做官方加密协议逆向
 *   · 失败给明确人话原因，不假装能用
 *   · 绝不抛异常，任何失败返回带 err 的 Item
 */
public class QishuiParser {

    static final String TAG = "DYP";

    /** BugPk-Api 汽水音乐解析端点（密钥走 QishuiSecret，不进开源仓库） */
    static final String API = "https://api-new.ifphp.com/api/qishui";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    // ---------------- 数据结构 ----------------

    public static class Song {
        public String id = "";
        public String name = "";
        public String singer = "";
        public String album = "";
        public String cover = "";
        public long durationMs = 0;
        public String lyric = "";

        public String playUrl = "";
        public String playLevel = "";   // 主档 level
        public String playLabel = "";   // 主档中文标签
        public long playSize = 0;
        public String format = "";      // m4a/flac/wav/mp4
        public boolean preview = false; // 是否试听片段

        /** 全部音质/画质档：{标签, url}，按 quality_type 降序（最优在前） */
        public final List<String[]> tracks = new ArrayList<String[]>();

        public boolean isMv = false;    // true=MV 视频，false=音频曲目

        public boolean ok = false;
        public String err = "";

        public boolean hasMedia(){ return playUrl != null && playUrl.length() > 8; }
        public String durationText(){
            if(durationMs <= 0) return "";
            long s = durationMs / 1000;
            return String.format("%d:%02d", s / 60, s % 60);
        }
    }

    /** 搜索结果条目 */
    public static class SearchItem {
        public String id = "";
        public String name = "";
        public String singer = "";
        public String cover = "";
        public long durationMs = 0;
        public boolean vipOnly = false;
        public String songUrl(){ return "https://qishui.douyin.com/s/" + id + "/"; }
    }

    public static class SearchResult {
        public final List<SearchItem> songs = new ArrayList<SearchItem>();
        public int total = 0;
        public boolean ok = false;
        public String err = "";
    }

    // ---------------- URL 识别 ----------------

    /** 是否汽水音乐链接 */
    public static boolean isQishuiUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        return s.contains("qishui.douyin.com")
            || s.contains("qishui.iesdouyin.com")
            || s.contains("qishui.com");
    }

    /** 是否汽水音乐纯 ID（track_id / vid，19 位左右） */
    public static boolean isQishuiId(String s){
        if(s == null) return false;
        String t = s.trim();
        // 汽水 track_id 是 19 位雪花 ID；MV vid 形如 v10ad6g5...
        if(t.matches("\\d{15,25}")) return true;
        if(t.matches("v[0-9a-zA-Z]{20,40}")) return true;
        return false;
    }

    /** 输入是否被汽水解析器接管 */
    public static boolean canHandle(String input){
        if(input == null) return false;
        String s = input.trim();
        if(s.length() == 0) return false;
        if(isQishuiUrl(s)) return true;
        return isQishuiId(s);
    }

    // ---------------- 主入口 ----------------

    /**
     * 解析。绝不抛异常。
     * @param input 分享链接 / track_id / vid
     */
    public static Song resolve(Context ctx, String input){
        Song sg = new Song();
        if(input == null || input.trim().length() == 0){
            sg.err = "请输入汽水音乐链接或歌曲 ID";
            return sg;
        }
        try{
            String s = input.trim();
            String id = extractId(s);
            // 分享短链 /s/xxx/ 里没有数字 ID，需跟随重定向拿真实 track_id
            if(id.length() == 0 && isQishuiUrl(s)){
                String real = follow(s);
                Log.i(TAG, "QS_REDIR " + cut(real, 120));
                id = extractId(real);
            }
            if(id.length() == 0){
                sg.err = "无法从链接中识别汽水音乐 ID\n请用分享 → 复制链接，或直接输入 track_id / vid";
                return sg;
            }
            Log.i(TAG, "QS_ID id=" + id);
            fillByApi(ctx, sg, id);
            if(!sg.ok) whyFail(sg);
        }catch(Throwable t){
            sg.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "QS_EX " + t);
        }
        return sg;
    }

    static void whyFail(Song sg){
        if(sg.hasMedia()){ sg.ok = true; sg.err = ""; return; }
        if(sg.name.length() == 0){
            sg.err = "网络请求失败\n可能原因：当前网络无法访问汽水音乐解析接口\n建议：切换网络或用代理后重试";
        } else {
            sg.err = "《" + sg.name + "》暂无可下载音源\n"
                + "可能原因：\n"
                + "  · 该曲目需要 VIP/付费（spatial 全景声等 DRM 档位平台不开放）\n"
                + "  · 上游解析服务临时不可用\n"
                + "建议：换一首试试，或稍后再试";
        }
    }

    /** 调 BugPk-Api type=music 解析 */
    static void fillByApi(Context ctx, Song sg, String id){
        try{
            String full = API
                + "?key=" + URLEncoder.encode(QishuiSecret.key(), "UTF-8")
                + "&type=music&id=" + URLEncoder.encode(id, "UTF-8");
            String body = get(full);
            if(body == null || body.length() == 0){ sg.err = "空响应"; return; }
            JSONObject j = new JSONObject(body);
            int code = j.optInt("code", -1);
            if(code != 200){
                sg.err = "code=" + code + " " + j.optString("msg", "");
                return;
            }
            Object dO = j.opt("data");
            if(dO == null || dO instanceof JSONArray){ sg.err = "data 为空"; return; }
            JSONObject d = (JSONObject) dO;
            fillSong(sg, d);
        }catch(Throwable t){
            sg.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "QS_API_ERR " + t);
        }
    }

    static void fillSong(Song sg, JSONObject d){
        sg.id = d.optString("id", "");
        sg.name = d.optString("name", "");
        sg.singer = d.optString("singer", "");
        sg.album = d.optString("album", "");
        sg.cover = d.optString("cover", "");
        sg.durationMs = d.optLong("full_duration_ms", d.optLong("duration_ms", 0));
        sg.lyric = d.optString("lyric", "");
        sg.preview = d.optBoolean("preview", false);
        String type = d.optString("type", "music");
        sg.isMv = "mv".equals(type);
        sg.playUrl = d.optString("url", "");
        sg.playLevel = d.optString("level", "");
        sg.playLabel = d.optString("label", "");
        sg.playSize = d.optLong("size", 0);
        sg.format = d.optString("format", "");

        // 多档位：qualities 数组，每项 {label, level, br, size, format, codec, width, height}
        JSONArray qs = d.optJSONArray("qualities");
        if(qs != null){
            for(int i = 0; i < qs.length(); i++){
                JSONObject q = qs.optJSONObject(i);
                if(q == null) continue;
                String u = q.optString("url", "");
                // qualities 项可能没有 url（平台给的是引用），此时用主 url
                if(u.length() == 0 && i == 0 && sg.playUrl.length() > 0) u = sg.playUrl;
                if(u.length() == 0) continue;
                String lb = q.optString("label", "");
                if(lb.length() == 0) lb = q.optString("level", "");
                if(lb.length() == 0) lb = "第 " + (i + 1) + " 档";
                // [2] = format（flac/wav/m4a），下载扩展名按它定，URL 里的 mime_type 不可靠
                String fmt = q.optString("format", "");
                sg.tracks.add(new String[]{ lb, u, fmt });
            }
        }
        // 主 url 也进档位表（无 qualities 时至少一档）
        if(sg.playUrl.length() > 0 && sg.tracks.isEmpty()){
            String lb = sg.playLabel.length() > 0 ? sg.playLabel : (sg.isMv ? "默认画质" : "默认音质");
            sg.tracks.add(new String[]{ lb, sg.playUrl, sg.format });
        }
    }

    // ---------------- 搜索 ----------------

    /** 关键词搜索，返回曲目列表。绝不抛异常。 */
    public static SearchResult search(Context ctx, String kw, int limit){
        SearchResult r = new SearchResult();
        if(kw == null || kw.trim().length() == 0){
            r.err = "请输入搜索关键词";
            return r;
        }
        try{
            int lm = limit > 0 ? limit : 20;
            if(lm > 100) lm = 100;
            String full = API
                + "?key=" + URLEncoder.encode(QishuiSecret.key(), "UTF-8")
                + "&type=search&keywords=" + URLEncoder.encode(kw, "UTF-8")
                + "&limit=" + lm;
            String body = get(full);
            if(body == null || body.length() == 0){ r.err = "空响应"; return r; }
            JSONObject j = new JSONObject(body);
            int code = j.optInt("code", -1);
            if(code != 200){
                r.err = "code=" + code + " " + j.optString("msg", "");
                return r;
            }
            Object dO = j.opt("data");
            if(dO == null || dO instanceof JSONArray){ r.err = "data 为空"; return r; }
            JSONObject d = (JSONObject) dO;
            r.total = d.optInt("total", 0);
            JSONArray songs = d.optJSONArray("songs");
            if(songs != null){
                for(int i = 0; i < songs.length(); i++){
                    JSONObject s = songs.optJSONObject(i);
                    if(s == null) continue;
                    SearchItem it = new SearchItem();
                    it.id = s.optString("id", "");
                    it.name = s.optString("name", "");
                    it.singer = s.optString("singer", "");
                    it.cover = s.optString("cover", "");
                    it.durationMs = s.optLong("full_duration_ms", s.optLong("duration_ms", 0));
                    JSONObject extra = s.optJSONObject("extra");
                    if(extra != null) it.vipOnly = extra.optBoolean("qishui_vip_only", false);
                    if(it.id.length() > 0) r.songs.add(it);
                }
            }
            r.ok = r.songs.size() > 0;
            if(!r.ok && r.err.length() == 0) r.err = "没有搜到相关曲目";
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "QS_SEARCH_ERR " + t);
        }
        return r;
    }

    // ---------------- 输出 ----------------

    public static String toText(Song sg){
        if(sg == null) return "汽水音乐解析失败";
        if(!sg.ok) return "解析失败：" + sg.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【").append(sg.name).append("】\n");
        if(sg.singer.length() > 0) sb.append("歌手：").append(sg.singer).append("\n");
        if(sg.album.length() > 0) sb.append("专辑：").append(sg.album).append("\n");
        if(sg.durationMs > 0) sb.append("时长：").append(sg.durationText()).append("\n");
        if(sg.preview) sb.append("【注意】该曲目为试听片段（VIP 曲目）\n");
        if(sg.playLabel.length() > 0){
            sb.append(sg.isMv ? "画质：" : "音质：").append(sg.playLabel);
            if(sg.playSize > 0) sb.append("（").append(String.format("%.1f MB", sg.playSize / 1048576.0)).append("）");
            sb.append("\n");
        }
        java.util.HashSet<String> seenT = new java.util.HashSet<String>();
        for(int i = 0; i < sg.tracks.size(); i++){
            String[] tk = sg.tracks.get(i);
            if(tk == null || tk.length < 2) continue;
            String tu = tk[1] == null ? "" : tk[1];
            if(tu.length() == 0 || !seenT.add(tu)) continue;
            String ql = (tk[0] == null || tk[0].length() == 0) ? ("第 " + (i + 1) + " 档") : tk[0];
            sb.append(sg.isMv ? "【画质直链·" : "【音质直链·").append(ql).append("】").append(tu).append("\n");
        }
        sb.append(sg.isMv ? "【视频直链】" : "【音频直链】").append(sg.playUrl);
        return sb.toString();
    }

    /** 生成媒体信息 [imgs, play, cover]，与 o2(text, imgs, play, cover) 对齐 */
    public static String[] toMedia(Song sg){
        if(sg == null || !sg.ok) return new String[]{"", "", ""};
        return new String[]{"", sg.playUrl, sg.cover};
    }

    /** 下载文件名（带扩展名） */
    public static String fileName(Song sg){
        if(sg == null || !sg.ok) return "qishui.mp3";
        String ext = "mp3";
        if(sg.format != null && sg.format.length() > 0){
            ext = sg.format.toLowerCase();
            if("pcm_s24le".equals(ext) || "wav".equals(ext)) ext = "wav";
            else if("flac".equals(ext)) ext = "flac";
            else if("m4a".equals(ext)) ext = "m4a";
            else if(sg.isMv) ext = "mp4";
        } else if(sg.isMv) ext = "mp4";
        String safe = (sg.singer.length() > 0 ? sg.singer + " - " : "") + sg.name;
        safe = safe.replaceAll("[\\\\/:*?\"<>|]", "_");
        if(safe.length() > 80) safe = safe.substring(0, 80);
        return safe + "." + ext;
    }

    // ---------------- ID 提取 ----------------

    static String extractId(String s){
        if(s == null) return "";
        String u = s.trim();
        // 纯数字 track_id
        if(u.matches("\\d{15,25}")) return u;
        // vid：v10ad6g5...（视频号 MV）
        java.util.regex.Matcher vm = java.util.regex.Pattern
            .compile("(v[0-9a-zA-Z]{20,40})").matcher(u);
        if(vm.find()) return vm.group(1);
        // 分享链接里的 track_id：/s/xxx/ 需跟随重定向；直接数字取最长 19 位
        java.util.regex.Matcher dm = java.util.regex.Pattern
            .compile("(\\d{15,25})").matcher(u);
        if(dm.find()) return dm.group(1);
        return "";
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

    static String follow(String url){
        HttpURLConnection c = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(9000);
            c.setReadTimeout(11000);
            c.setRequestProperty("User-Agent", UA);
            c.getResponseCode();
            return c.getURL() == null ? url : c.getURL().toString();
        }catch(Throwable t){
            return url;
        }finally{
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    static String cut(String s, int n){
        if(s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }
}