package com.re.douyinparse;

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
 * 网易云音乐解析（纯 API 方案，不做本地协议逆向）
 *
 * 设计原则（按用户要求）：
 *   · 走第三方公开 API，不逆向官方加密协议
 *   · API 挂了就明确告知用户「暂不可用」，不假装能用
 *   · 绝不抛异常，任何失败都返回带人话原因的 Item
 *
 * 数据源分工：
 *   元数据（歌名/歌手/封面/时长）：网易云官方公开接口 music.163.com/api/song/detail
 *                                   —— 免登录、免加密、长期稳定
 *   播放直链（mp3/flac）：          music-api.gdstudio.xyz
 *                                   —— 第三方公开实例，含版权限制，部分歌为空
 *   备用直链：                      api.injahow.cn/meting / api.i-meto.com/meting
 *                                   —— 仅当主源为空时兜底尝试
 *
 * 支持两种输入：
 *   · 歌曲链接：https://music.163.com/song?id=xxx  /  y.music.163.com/m/song?id=xxx
 *   · 纯数字ID：186016
 *   · 分享短链：https://163cn.tv/xxxxx（需跟随重定向）
 */
public class Music163Parser {

    static final String TAG = "DYP";

    /** 官方详情接口（免登录） */
    static final String API_DETAIL = "https://music.163.com/api/song/detail/";
    /** 官方搜索接口（免登录） */
    static final String API_SEARCH = "https://music.163.com/api/search/get/web";
    /** 第三方直链源（主） */
    static final String API_GDS = "https://music-api.gdstudio.xyz/api.php";
    /** 第三方直链源（备） */
    static final String API_METO = "https://api.i-meto.com/meting/api";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    // ---------------- 数据结构 ----------------

    public static class Song {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
        public long durationMs = 0;
        public String lyric = "";

        public String playUrl = "";
        public String playBr = "";       // 320 / 128 / 797(flac)
        public long playSize = 0;
        public String src = "";          // gdstudio / meto

        /** 全部音质档：{标签, url} —— 无损 FLAC / 320 / 192 / 128 按优到差 */
        public final List<String[]> tracks = new ArrayList<String[]>();

        public boolean ok = false;
        public String err = "";

        public boolean hasAudio(){ return playUrl != null && playUrl.length() > 8; }
        public String durationText(){
            if(durationMs <= 0) return "";
            long s = durationMs / 1000;
            return String.format("%d:%02d", s / 60, s % 60);
        }
    }

    /** 歌手主页 / 歌单 / 专辑里的单曲条目 */
    public static class ListTrack {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
        public long durationMs = 0;
        public String songUrl(){
            return "https://music.163.com/song?id=" + id;
        }
    }

    /** 歌手 / 歌单解析结果 */
    public static class ListResult {
        public int type = 0;                 // 0 歌单 / 1 歌手 / 2 专辑
        public String title = "";
        public String sub = "";              // 副标题（创建者 / 歌手名）
        public String cover = "";
        public int total = 0;                // 接口声明的总数
        public final List<ListTrack> tracks = new ArrayList<ListTrack>();
        public boolean ok = false;
        public String err = "";
        public String typeLabel(){
            switch(type){
                case 1: return "歌手";
                case 2: return "专辑";
                default: return "歌单";
            }
        }
    }

    // ---------------- URL 识别 ----------------

    /** 是否网易云相关链接 */
    public static boolean isMusic163Url(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        return s.contains("music.163.com")
            || s.contains("y.music.163.com")
            || s.contains("163cn.tv")
            || s.startsWith("music163:")
            || s.contains("music.163.com/song")
            || s.contains("music.163.com/#/song")
            || s.contains("music.163.com/program")     // 电台节目
            || s.contains("music.163.com/album");      // 专辑
    }

    /** 歌手主页 / 歌单 / 专辑（含 /m/ 与 # 路由的 mobile 版） */
    public static boolean isMusic163ListUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        boolean host = s.contains("music.163.com") || s.contains("y.music.163.com")
                || s.contains("163cn.tv");
        if(!host) return false;
        return s.contains("/artist") || s.contains("/#/artist")
            || s.contains("/playlist") || s.contains("/#/playlist")
            || s.contains("/album") || s.contains("/#/album")
            || s.contains("/program") || s.contains("/#/program")
            || s.contains("/djradio") || s.contains("/#/djradio");
    }

    /** 输入是否被网易云解析器接管（URL 或纯数字 ID） */
    public static boolean canHandle(String input){
        if(input == null) return false;
        String s = input.trim();
        if(s.length() == 0) return false;
        if(isMusic163Url(s)) return true;
        // 纯数字 ID（10~14 位）。网易云歌曲 ID 实际都是 10 位左右；
        // 5~9 位是酷我，9~11 位可能是 Apple，15 位以上是汽水/抖音，
        // 不能误吃，留给对应平台解析器。
        if(s.matches("\\d{10,14}")) return true;
        return false;
    }

    // ---------------- 主入口 ----------------

    /**
     * 解析。绝不抛异常。
     * @param input 歌曲链接 / 纯数字 ID / 分享文案
     */
    public static Song resolve(String input){
        Song sg = new Song();
        if(input == null || input.trim().length() == 0){
            sg.err = "请输入网易云歌曲链接或歌曲 ID";
            return sg;
        }
        try{
            String s = input.trim();
            String id = extractId(s);

            // 短链 163cn.tv：跟随重定向后再抠 ID
            if(id.length() == 0 && s.contains("163cn.tv")){
                String real = follow(s);
                Log.i(TAG, "M163_REDIR " + cut(real, 120));
                id = extractId(real);
            }

            // 只有文本没有 ID：用官方搜索兜底
            if(id.length() == 0){
                String kw = cleanText(s);
                if(kw.length() > 0){
                    Log.i(TAG, "M163_SEARCH kw=" + kw);
                    id = searchFirst(kw);
                }
            }

            if(id.length() == 0){
                sg.err = "无法从链接中识别歌曲 ID\n请用 App 分享 → 复制链接，或直接输入歌曲数字 ID";
                return sg;
            }

            Log.i(TAG, "M163_ID id=" + id);

            // 1) 官方元数据
            fillMeta(sg, id);
            Log.i(TAG, "M163_META name=" + sg.name + " artist=" + sg.artist
                + " dur=" + sg.durationMs + " cover=" + (sg.cover.length() > 0));

            // 2) 第三方直链
            fillAudio(sg, id);

            whyFail(sg);
        }catch(Throwable t){
            sg.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "M163_EX " + t);
        }
        return sg;
    }

    /** 失败时给出人话原因 */
    static void whyFail(Song sg){
        if(sg.hasAudio()){
            sg.ok = true;
            sg.err = "";
            return;
        }
        if(sg.name.length() == 0){
            sg.err = "网络请求失败\n可能原因：当前网络无法访问网易云接口\n建议：切换网络或用代理后重试";
        } else {
            // 有元数据但没直链 —— 最典型的情况
            sg.err = "《" + sg.name + "》暂无可下载音频\n"
                + "可能原因：\n"
                + "  · 该歌曲受版权保护，第三方接口未收录\n"
                + "  · 需要会员/付费才能播放\n"
                + "  · 第三方解析服务临时不可用\n"
                + "建议：换一首歌试试，或稍后再试";
        }
    }

    // ---------------- 歌手主页 / 歌单 / 专辑列表 ----------------

    static final String API_ARTIST_SONGS = "https://music.163.com/api/artist/top/song";
    static final String API_ARTIST_HEAD  = "https://music.163.com/api/artist/head/info/get";
    static final String API_PL_V3        = "https://music.163.com/api/v3/playlist/detail";

    /** 解析歌手主页 / 歌单 / 专辑链接，返回可列表的歌曲。绝不抛异常。 */
    public static ListResult resolveList(String input){
        ListResult r = new ListResult();
        try{
            String s = input == null ? "" : input.trim();
            if(s.length() == 0){
                r.err = "请输入网易云歌手主页或歌单链接";
                return r;
            }
            // 短链跟随重定向（歌手/歌单也可能被分享成 163cn.tv）
            if(s.contains("163cn.tv")){
                String real = follow(s);
                Log.i(TAG, "M163L_REDIR " + cut(real, 120));
                s = real;
            }
            String low = s.toLowerCase();
            String id = "";
            int p = s.indexOf("id=");
            if(p >= 0){
                int st = p + 3;
                StringBuilder sb = new StringBuilder();
                for(int k = st; k < s.length(); k++){
                    char c = s.charAt(k);
                    if(c >= '0' && c <= '9') sb.append(c);
                    else break;
                }
                id = sb.toString();
            }
            if(id.length() == 0){
                // /m/artist?id= 老链接与 # 路由都走 id=；兜底取最长数字串
                id = extractId(s);
            }
            if(id.length() == 0){
                r.err = "无法从链接中识别 ID\n请确认是歌手主页或歌单的分享链接";
                return r;
            }
            Log.i(TAG, "M163L_ID id=" + id + " url=" + cut(low, 80));

            if(low.contains("/artist") || low.contains("/#/artist")){
                resolveArtist(r, id);
            } else if(low.contains("/album") || low.contains("/#/album")){
                resolveAlbum(r, id);
            } else {
                resolvePlaylist(r, id);
            }
        }catch(Throwable t){
            r.err = "解析异常：" + t.getClass().getSimpleName();
            Log.i(TAG, "M163L_EX " + t);
        }
        return r;
    }

    /** 歌手主页：/api/artist/top/song 直接给 50 首热门（含完整字段） */
    static void resolveArtist(ListResult r, String id){
        String body = get(API_ARTIST_SONGS + "?id=" + id);
        if(body == null || body.length() < 20){
            r.err = "网络请求失败：歌手接口无响应\n可能原因：当前网络无法访问网易云接口";
            return;
        }
        try{
            JSONObject j = new JSONObject(body);
            JSONArray arr = j.optJSONArray("songs");
            if(arr == null || arr.length() == 0){
                r.err = "该歌手没有热门歌曲数据";
                return;
            }
            r.type = 1;
            for(int i = 0; i < arr.length(); i++){
                JSONObject t = arr.optJSONObject(i);
                if(t == null) continue;
                ListTrack tk = trackFromSongJson(t);
                if(tk.id.length() == 0) continue;
                r.tracks.add(tk);
                if(r.sub.length() == 0) r.sub = tk.artist;
            }
            if(r.title.length() == 0 && r.tracks.size() > 0){
                r.title = r.tracks.get(0).artist;
            }
            r.total = r.tracks.size();
            r.ok = r.tracks.size() > 0;
            if(!r.ok && r.err.length() == 0) r.err = "该歌手没有可列出的歌曲";
        }catch(Throwable t){
            r.err = "歌手数据解析失败";
            Log.i(TAG, "M163L_ARTIST_ERR " + t.getClass().getSimpleName());
        }
    }

    /** 歌单：v3 接口拿 trackIds 全量 + 前 10 首详情，再按 ID 批量补全 */
    static void resolvePlaylist(ListResult r, String id){
        String body = get(API_PL_V3 + "?id=" + id);
        if(body == null || body.length() < 20){
            r.err = "网络请求失败：歌单接口无响应\n可能原因：当前网络无法访问网易云接口";
            return;
        }
        try{
            JSONObject j = new JSONObject(body);
            JSONObject pl = j.optJSONObject("playlist");
            if(pl == null){
                r.err = "歌单不存在或已被删除";
                return;
            }
            r.type = 0;
            r.title = pl.optString("name", "");
            String cov = pl.optString("coverImgUrl", "");
            if(cov.length() == 0) cov = pl.optString("coverImgId_str", "");
            r.cover = cov;
            JSONObject creator = pl.optJSONObject("creator");
            if(creator != null){
                String nick = creator.optString("nickname", "");
                if(nick.length() > 0) r.sub = "创建者：" + nick;
            }
            JSONArray idsArr = pl.optJSONArray("trackIds");
            JSONArray tracks = pl.optJSONArray("tracks");
            r.total = idsArr != null ? idsArr.length() : (tracks != null ? tracks.length() : 0);
            // 前 10 首：接口直接带了完整详情
            if(tracks != null){
                for(int i = 0; i < tracks.length(); i++){
                    JSONObject t = tracks.optJSONObject(i);
                    if(t == null) continue;
                    ListTrack tk = trackFromSongJson(t);
                    if(tk.id.length() > 0) r.tracks.add(tk);
                }
            }
            // 剩下按 trackIds 批量补（一次最多约 1000 首的 ID，接口上限足够）
            if(idsArr != null && idsArr.length() > r.tracks.size()){
                List<String> ids = new ArrayList<String>();
                java.util.Set<String> have = new java.util.HashSet<String>();
                for(ListTrack tk : r.tracks) have.add(tk.id);
                for(int i = 0; i < idsArr.length(); i++){
                    JSONObject o = idsArr.optJSONObject(i);
                    if(o == null) continue;
                    String tid = String.valueOf(o.optLong("id", 0));
                    if(tid.length() > 0 && !have.contains(tid)) ids.add(tid);
                }
                if(ids.size() > 0){
                    List<ListTrack> more = fetchTracksByIds(ids);
                    r.tracks.addAll(more);
                }
            }
            r.ok = r.tracks.size() > 0;
            if(!r.ok && r.err.length() == 0) r.err = "歌单里没有歌曲";
            Log.i(TAG, "M163L_PL n=" + r.tracks.size() + " total=" + r.total);
        }catch(Throwable t){
            r.err = "歌单数据解析失败";
            Log.i(TAG, "M163L_PL_ERR " + t.getClass().getSimpleName());
        }
    }

    /** 专辑：album 页面复用歌单 v3 接口拿不到曲目时，走 song/detail 批量补 */
    static void resolveAlbum(ListResult r, String id){
        String body = get(API_PL_V3 + "?id=" + id);
        boolean fromPl = false;
        if(body != null && body.length() >= 20){
            try{
                JSONObject j = new JSONObject(body);
                JSONObject pl = j.optJSONObject("playlist");
                if(pl != null){
                    JSONArray tracks = pl.optJSONArray("tracks");
                    if(tracks != null && tracks.length() > 0){
                        r.type = 2;
                        r.title = pl.optString("name", "");
                        String cov = pl.optString("coverImgUrl", "");
                        r.cover = cov;
                        r.total = tracks.length();
                        for(int i = 0; i < tracks.length(); i++){
                            JSONObject t = tracks.optJSONObject(i);
                            if(t == null) continue;
                            ListTrack tk = trackFromSongJson(t);
                            if(tk.id.length() > 0){
                                r.tracks.add(tk);
                                if(r.sub.length() == 0) r.sub = tk.artist;
                            }
                        }
                        fromPl = r.tracks.size() > 0;
                    }
                }
            }catch(Throwable t){}
        }
        if(!fromPl){
            r.err = "该专辑暂无歌曲数据";
        }
        r.ok = r.tracks.size() > 0;
    }

    /** song/detail 按 ID 批量拿详情（一次请求一批） */
    static List<ListTrack> fetchTracksByIds(List<String> ids){
        List<ListTrack> out = new ArrayList<ListTrack>();
        if(ids == null || ids.size() == 0) return out;
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for(int i = 0; i < ids.size(); i++){
            if(i > 0) sb.append(',');
            sb.append(ids.get(i));
        }
        sb.append(']');
        try{
            String body = get(API_DETAIL + "?ids=" + URLEncoder.encode(sb.toString(), "UTF-8"));
            if(body == null || body.length() < 10) return out;
            JSONObject j = new JSONObject(body);
            JSONArray arr = j.optJSONArray("songs");
            if(arr == null) return out;
            for(int i = 0; i < arr.length(); i++){
                JSONObject t = arr.optJSONObject(i);
                if(t == null) continue;
                ListTrack tk = trackFromSongJson(t);
                if(tk.id.length() > 0) out.add(tk);
            }
        }catch(Throwable t){
            Log.i(TAG, "M163L_IDS_ERR " + t.getClass().getSimpleName());
        }
        return out;
    }

    /** 从歌曲 JSON（song/detail、artist/top、playlist tracks 通用结构）抽字段 */
    static ListTrack trackFromSongJson(JSONObject t){
        ListTrack tk = new ListTrack();
        if(t == null) return tk;
        tk.id = String.valueOf(t.optLong("id", 0));
        tk.name = t.optString("name", "");
        tk.durationMs = t.optLong("dt", 0);
        JSONArray ar = t.optJSONArray("ar");
        if(ar != null){
            List<String> names = new ArrayList<String>();
            for(int i = 0; i < ar.length(); i++){
                JSONObject a = ar.optJSONObject(i);
                if(a != null){
                    String n = a.optString("name", "");
                    if(n.length() > 0) names.add(n);
                }
            }
            tk.artist = join(names, " / ");
        }
        JSONObject al = t.optJSONObject("al");
        if(al != null){
            tk.album = al.optString("name", "");
            String pic = al.optString("picUrl", "");
            if(pic.length() == 0) pic = al.optString("blurPicUrl", "");
            tk.cover = pic;
        }
        // playlist 的 tracks 有 fee/copyright 字段，vip 曲目直链可能拿不到，
        // 但列表页不需要直链，留到单曲解析时再处理。
        return tk;
    }

    // ---------------- 元数据 ----------------

    static void fillMeta(Song sg, String id){
        try{
            String body = get(API_DETAIL + "?id=" + id + "&ids="
                + URLEncoder.encode("[" + id + "]", "UTF-8"));
            if(body == null || body.length() < 10) return;
            JSONObject j = new JSONObject(body);
            JSONArray arr = j.optJSONArray("songs");
            if(arr == null || arr.length() == 0) return;
            JSONObject s = arr.optJSONObject(0);
            if(s == null) return;

            sg.id = id;
            sg.name = s.optString("name", "");
            sg.durationMs = s.optLong("duration", 0);

            JSONArray artists = s.optJSONArray("artists");
            if(artists != null){
                List<String> names = new ArrayList<String>();
                for(int i = 0; i < artists.length(); i++){
                    JSONObject a = artists.optJSONObject(i);
                    if(a != null){
                        String n = a.optString("name", "");
                        if(n.length() > 0) names.add(n);
                    }
                }
                sg.artist = join(names, " / ");
            }

            JSONObject album = s.optJSONObject("album");
            if(album != null){
                sg.album = album.optString("name", "");
                String pic = album.optString("picUrl", "");
                if(pic.length() == 0) pic = album.optString("blurPicUrl", "");
                sg.cover = pic;
            }
        }catch(Throwable t){
            Log.i(TAG, "M163_META_ERR " + t.getClass().getSimpleName());
        }
    }

    // ---------------- 直链 ----------------
    // v2.1.9 换源：旧源 gdstudio（error 521 挂死）与 i-meto（只剩 128k）废弃，
    // 改走残像 API /api/wymusic（br 支持 master/lossless/hires/exhigh/standard）。
    static final String WY_API = "https://api.cxzja.cn/api/wymusic";
    /** 音质档（br → 标签），按优到差；实际可用档以接口返回为准 */
    static final String[][] WY_BRS = {
        {"jymaster",  "超清母带"},      // 臻音全景声/超清母带（实测独立可用）
        {"sky",       "臻音全景声"},    // 沉浸环绕声（实测独立可用）
        {"dolby",     "沉浸环绕声"},    // 杜比全景（实测独立可用）
        {"lossless",  "无损 FLAC"},
        {"hires",     "高解析度无损"},
        {"exhigh",    "极高 320K"},
        {"standard",  "标准 128K"}
    };

    static void fillAudio(Song sg, String id){
        // 逐档收集：每档成功都记进 tracks；默认（playUrl）固定留在第一档成功
        String firstUrl = "";
        String firstBr = "";
        for(int i = 0; i < WY_BRS.length; i++){
            String u = tryWymusic(id, WY_BRS[i][0]);
            if(u == null || u.length() < 8) continue;
            String fmt = u.toLowerCase().contains(".flac") ? "flac" : "mp3";
            boolean dup = false;
            for(String[] t : sg.tracks){
                if(u.equals(t[1])){ dup = true; break; }
            }
            if(!dup) sg.tracks.add(new String[]{ WY_BRS[i][1], u, fmt });
            if(firstUrl.length() == 0){
                firstUrl = u;
                firstBr = WY_BRS[i][0];
            }
        }
        if(firstUrl.length() > 0){
            sg.playUrl = firstUrl;
            sg.playBr = firstBr;
            sg.src = "wymusic";
            Log.i(TAG, "M163_WY_OK n=" + sg.tracks.size() + " br=" + firstBr);
            return;
        }
        Log.i(TAG, "M163_WY_EMPTY id=" + id);
        // 兜底旧源 i-meto（可能只剩 128k，聊胜于无）
        if(tryMeto(sg, id)){
            String label = brLabel(sg.playBr);
            sg.tracks.add(new String[]{ label, sg.playUrl, "mp3" });
            return;
        }
        Log.i(TAG, "M163_ALL_EMPTY id=" + id);
    }

    /** 残像 wymusic：id + br → 播放直链；失败返回空串 */
    static String tryWymusic(String id, String br){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            String full = WY_API
                + "?token=" + URLEncoder.encode(CxzMusicSecret.key(), "UTF-8")
                + "&id=" + URLEncoder.encode(id, "UTF-8")
                + "&br=" + URLEncoder.encode(br, "UTF-8");
            c = (HttpURLConnection) new URL(full).openConnection();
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
            String body = new String(bo.toByteArray(), "UTF-8");
            JSONObject j = new JSONObject(body);
            if(j.optInt("code", -1) != 200) return "";
            Object dO = j.opt("data");
            if(!(dO instanceof JSONObject)) return "";
            JSONObject d = (JSONObject) dO;
            return d.optString("url", "");
        }catch(Throwable t){
            return "";
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    /** 码率代号 → 音质标签 */
    static String brLabel(String br){
        if(br == null || br.length() == 0) return "未知音质";
        if("999".equals(br) || "797".equals(br)) return "无损 FLAC";
        if("320".equals(br)) return "320kbps MP3";
        if("192".equals(br)) return "192kbps MP3";
        if("128".equals(br)) return "128kbps MP3";
        return br + "kbps";
    }

    static boolean tryGds(Song sg, String id, String br){
        try{
            String body = get(API_GDS + "?types=url&source=netease&id=" + id + "&br=" + br);
            if(body == null || body.length() < 5) return false;
            JSONObject j = new JSONObject(body);
            String u = j.optString("url", "");
            if(u.length() < 10) return false;
            sg.playUrl = u;
            sg.playBr = String.valueOf(j.optInt("br", 0));
            sg.playSize = j.optLong("size", 0);
            sg.src = "gdstudio";
            Log.i(TAG, "M163_GDS_OK br=" + sg.playBr + " size=" + sg.playSize
                + " url=" + cut(u, 80));
            return true;
        }catch(Throwable t){
            return false;
        }
    }

    static boolean tryMeto(Song sg, String id){
        try{
            // 第一步：detail 里带 auth 签名的 url
            String body = get(API_METO + "?type=song&id=" + id + "&server=netease");
            if(body == null || body.length() < 10) return false;
            JSONArray arr = new JSONArray(body);
            if(arr.length() == 0) return false;
            JSONObject o = arr.optJSONObject(0);
            if(o == null) return false;
            String u = o.optString("url", "");
            if(u.length() < 10) return false;

            // 第二步：验证这个 url 真的能拉到音频（不是空 HTML）
            if(!probeAudio(u)) {
                Log.i(TAG, "M163_METO_PROBE_FAIL");
                return false;
            }
            sg.playUrl = u;
            sg.playBr = "128";
            sg.src = "meto";
            if(sg.name.length() == 0) sg.name = o.optString("title", "");
            if(sg.artist.length() == 0) sg.artist = o.optString("author", "");
            if(sg.cover.length() == 0) sg.cover = o.optString("pic", "");
            Log.i(TAG, "M163_METO_OK url=" + cut(u, 80));
            return true;
        }catch(Throwable t){
            return false;
        }
    }

    /** 探一次响应头，确认是音频不是空页面 */
    static boolean probeAudio(String u){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(8000);
            c.setReadTimeout(9000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://music.163.com/");
            int code = c.getResponseCode();
            if(code != 200) return false;
            String ct = c.getContentType();
            if(ct == null) ct = "";
            if(ct.toLowerCase().contains("audio")
                || ct.toLowerCase().contains("octet-stream")
                || ct.toLowerCase().contains("mpeg")) return true;
            // 拿一点内容看是不是 ID3 / FLAC 头
            in = c.getInputStream();
            byte[] head = new byte[4];
            int n = in.read(head);
            if(n >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') return true;
            if(n >= 4 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') return true;
            if(n >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0) return true; // mp3 帧头
            return false;
        }catch(Throwable t){
            return false;
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    // ---------------- ID 提取 ----------------

    /** 从链接里抠歌曲 ID */
    public static String extractId(String s){
        if(s == null) return "";
        String u = s.trim();

        // 1) 纯数字
        if(u.matches("\\d{6,}")) return u;

        // 2) 明确参数：?id=xxx / &id=xxx
        String[] keys = new String[]{"id=", "/song/", "/program/", "/album/"};
        for(int i = 0; i < keys.length; i++){
            int p = u.indexOf(keys[i]);
            if(p >= 0){
                int st = p + keys[i].length();
                StringBuilder sb = new StringBuilder();
                for(int k = st; k < u.length(); k++){
                    char c = u.charAt(k);
                    if(c >= '0' && c <= '9') sb.append(c);
                    else break;
                }
                if(sb.length() >= 6) return sb.toString();
            }
        }

        // 3) 兜底：全文找最长的数字串
        String best = "";
        StringBuilder cur = new StringBuilder();
        for(int k = 0; k <= u.length(); k++){
            char c = k < u.length() ? u.charAt(k) : ' ';
            if(c >= '0' && c <= '9') cur.append(c);
            else {
                if(cur.length() >= 6 && cur.length() > best.length()) best = cur.toString();
                cur.setLength(0);
            }
        }
        return best;
    }

    /** 纯数字 ID -> 标准链接 */
    public static String toUrl(String id){
        if(id == null || id.length() == 0) return "";
        return "https://music.163.com/song?id=" + id;
    }

    // ---------------- 搜索 ----------------

    /** 用官方搜索拿第一个歌曲 ID */
    static String searchFirst(String kw){
        try{
            String body = get(API_SEARCH + "?s=" + URLEncoder.encode(kw, "UTF-8")
                + "&type=1&limit=1&offset=0");
            if(body == null || body.length() < 20) return "";
            JSONObject j = new JSONObject(body);
            JSONObject r = j.optJSONObject("result");
            if(r == null) return "";
            JSONArray songs = r.optJSONArray("songs");
            if(songs == null || songs.length() == 0) return "";
            JSONObject s = songs.optJSONObject(0);
            if(s == null) return "";
            return String.valueOf(s.optLong("id", 0));
        }catch(Throwable t){
            return "";
        }
    }

    /** 把分享文案里的关键信息抽出来（去 emoji、去 URL） */
    static String cleanText(String s){
        if(s == null) return "";
        String t = s;
        // 去掉 URL
        t = t.replaceAll("https?://\\S+", " ");
        // 去掉常见分享话术
        t = t.replaceAll("分享单曲", " ").replaceAll("分享", " ");
        t = t.replaceAll("@网易云音乐", " ").replaceAll("网易云音乐", " ");
        t = t.replaceAll("\\(.*?\\)", " ");
        t = t.replaceAll("[\\[【].*?[\\]】]", " ");
        t = t.replaceAll("[\\p{So}\\p{Cn}]", " ");   // emoji / 私用区
        t = t.trim().replaceAll("\\s+", " ");
        return t.length() > 60 ? t.substring(0, 60) : t;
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
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://music.163.com/");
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

    // ---------------- 输出 ----------------

    /** 生成展示文本 */
    public static String toText(Song sg){
        if(sg == null) return "网易云解析失败";
        if(!sg.ok) return "解析失败：" + sg.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【").append(sg.name).append("】\n");
        if(sg.artist.length() > 0) sb.append("歌手：").append(sg.artist).append("\n");
        if(sg.album.length() > 0) sb.append("专辑：").append(sg.album).append("\n");
        if(sg.durationMs > 0) sb.append("时长：").append(sg.durationText()).append("\n");

        String q = sg.playBr;
        if(q != null && q.length() > 0){
            String ql = "";
            if("jymaster".equals(q)) ql = "超清母带";
            else if("sky".equals(q)) ql = "臻音全景声";
            else if("dolby".equals(q)) ql = "沉浸环绕声";
            else if("lossless".equals(q)) ql = "无损 FLAC";
            else if("hires".equals(q)) ql = "高解析度无损";
            else if("exhigh".equals(q)) ql = "极高 320K";
            else if("standard".equals(q)) ql = "标准 128K";
            else if("797".equals(q) || "999".equals(q)) ql = "无损 FLAC（若播放器不支持请用「转MP3」）";
            else ql = q + "kbps MP3";
            sb.append("音质：").append(ql);
            if(sg.playSize > 0){
                sb.append("（").append(String.format("%.1f MB", sg.playSize / 1048576.0)).append("）");
            }
            sb.append("\n");
        }
        java.util.HashSet<String> seenT = new java.util.HashSet<String>();
        for(int i = 0; i < sg.tracks.size(); i++){
            String[] tk = sg.tracks.get(i);
            if(tk == null || tk.length < 2) continue;
            String tu = tk[1] == null ? "" : tk[1];
            if(tu.length() == 0 || !seenT.add(tu)) continue;   // 同音质重复直链只留一条
            String ql = (tk[0] == null || tk[0].length() == 0) ? ("第 " + (i + 1) + " 档") : tk[0];
            String slb;
            if(ql.indexOf("无损") >= 0){
                slb = "无损";
            } else {
                // 「320kbps MP3」→「320K」，与卡片排序表对齐
                java.util.regex.Matcher mm = java.util.regex.Pattern
                        .compile("(\\d{2,4})").matcher(ql);
                slb = mm.find() ? mm.group(1) + "K" : ql.replace(" ", "");
            }
            sb.append("【音质直链·").append(slb).append("】").append(tu).append("\n");
        }
        sb.append("【音频直链】").append(sg.playUrl);
        return sb.toString();
    }

    /**
     * 生成媒体信息，顺序必须与 o2(text, imgs, play, cover) 对齐：
     *   [0] imgs    —— 图集（音乐没有图集，必须给空串）
     *   [1] play    —— 播放/下载地址
     *   [2] cover   —— 封面
     * 文件名单独通过 fileName() 取，不再塞进这个数组。
     */
    public static String[] toMedia(Song sg){
        if(sg == null || !sg.ok) return new String[]{"", "", ""};
        return new String[]{"", sg.playUrl, sg.cover};
    }

    /** 下载用的文件名（带扩展名） */
    public static String fileName(Song sg){
        if(sg == null || !sg.ok) return "music163.mp3";
        String ext = "mp3";
        String br = sg.playBr;
        if("jymaster".equals(br) || "lossless".equals(br) || "hires".equals(br)
                || "sky".equals(br) || "dolby".equals(br)
                || "797".equals(br) || "999".equals(br)) ext = "flac";
        else if(sg.playUrl != null && sg.playUrl.toLowerCase().contains(".flac")) ext = "flac";
        String safe = (sg.artist.length() > 0 ? sg.artist + " - " : "") + sg.name;
        safe = safe.replaceAll("[\\\\/:*?\"<>|]", "_");
        if(safe.length() > 80) safe = safe.substring(0, 80);
        return safe + "." + ext;
    }

    // ---------------- 小工具 ----------------

    static String join(List<String> arr, String sep){
        if(arr == null || arr.size() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < arr.size(); i++){
            if(i > 0) sb.append(sep);
            sb.append(arr.get(i));
        }
        return sb.toString();
    }

    static String cut(String s, int n){
        if(s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }
}