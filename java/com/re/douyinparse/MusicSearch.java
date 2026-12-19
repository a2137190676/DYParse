package com.re.douyinparse;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** 音乐搜索：复用源码音乐 API（cxzja），支持切换/自定义 API 地址。 */
public class MusicSearch {
    static final String SP = "dyp_pref";
    public static final String[] PLATS = {"QQ音乐", "酷狗音乐", "酷我音乐", "Apple Music", "网易云音乐"};
    static final String[] PATHS = {"/api/qqmusic", "/api/kgmusic", "/api/kwmusic", "/api/Apple", "/api/wymusic"};
    public static final String[] BRS = {"flac", "320", "128", "m4a"};
    public static final String[] BR_LABELS = {"无损 FLAC", "320K", "128K", "M4A"};

    /** 最近一次搜索失败原因（给 UI 显示，不含密钥/地址） */
    public static volatile String lastError = "";
    static volatile int lastHttp = 0;

    public static class Item {
        public String name = "", artist = "", album = "", cover = "", playUrl = "", id = "";
    }

    public static int plat(Context c) { return prefs(c).getInt("ms_plat", 0); }
    public static void setPlat(Context c, int i) { prefs(c).edit().putInt("ms_plat", i).apply(); }
    public static int br(Context c) { return prefs(c).getInt("ms_br", 0); }
    public static void setBr(Context c, int i) { prefs(c).edit().putInt("ms_br", i).apply(); }
    public static String apiBase(Context c) {
        String v = prefs(c).getString("ms_api_base", "");
        return (v == null || v.length() == 0) ? "https://api.cxzja.cn" : v;
    }
    public static String apiKey(Context c) {
        String v = prefs(c).getString("ms_api_key", "");
        return (v == null || v.length() == 0) ? CxzMusicSecret.key() : v;
    }
    public static void setApiKey(Context c, String v) {
        prefs(c).edit().putString("ms_api_key", v == null ? "" : v.trim()).apply();
    }
    public static boolean isBuiltin(Context c) {
        String v = prefs(c).getString("ms_api_base", "");
        return v == null || v.length() == 0;
    }
    public static void setApiBase(Context c, String v) {
        prefs(c).edit().putString("ms_api_base", v == null ? "" : v.trim()).apply();
    }
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static List<Item> search(Context ctx, String kw) {
        List<Item> out = new ArrayList<Item>();
        lastError = "";
        try {
            int p = plat(ctx);
            for (int n = 1; n <= 10; n++) {
                String full = apiBase(ctx) + PATHS[p]
                    + "?token=" + URLEncoder.encode(apiKey(ctx), "UTF-8")
                    + "&msg=" + URLEncoder.encode(kw, "UTF-8")
                    + "&n=" + n
                    + "&br=" + (p == 4 ? new String[]{"lossless","exhigh","standard","standard"}[br(ctx)] : BRS[br(ctx)]);
                String body = get(full);
                DypLog.i("MS_SEARCH plat=" + p + " n=" + n + " body="
                    + (body == null ? "null" : body.substring(0, Math.min(300, body.length()))));
                if (body == null) {
                    lastError = "接口请求失败" + (lastHttp > 0 ? "（HTTP " + lastHttp + "）" : "（网络不通）");
                    break;
                }
                JSONObject j = new JSONObject(body);
                if (j.optInt("code", -1) != 200) {
                    String m = j.optString("msg", "");
                    lastError = "接口返回 code=" + j.optInt("code", -1) + (m.length() > 0 ? "：" + m : "");
                    DypLog.i("MS_SEARCH_ERR plat=" + p + " " + lastError);
                    break;
                }
                Object d = j.opt("data");
                if (d instanceof JSONArray) {
                    JSONArray a = (JSONArray) d;
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject o = a.optJSONObject(i);
                        if (o != null) out.add(fromJson(o));
                    }
                    break;
                } else if (d instanceof JSONObject) {
                    Item it = fromJson((JSONObject) d);
                    if (it.name.length() == 0 && it.playUrl.length() == 0) break;
                    boolean dup = false;
                    for (Item e : out) if (e.name.equals(it.name) && e.artist.equals(it.artist)) dup = true;
                    if (!dup) out.add(it);
                } else break;
            }
        } catch (Throwable t) {
            if (lastError.length() == 0)
                lastError = lastHttp > 0 && lastHttp != 200 ? "接口请求失败（HTTP " + lastHttp + "）" : "接口返回格式异常";
            DypLog.i("MS_SEARCH_ERR " + lastError);
        }
        return out;
    }

    private static Item fromJson(JSONObject o) {
        Item it = new Item();
        it.name = o.optString("name", o.optString("song_name", o.optString("title", "")));
        it.artist = o.optString("artist", o.optString("singer", o.optString("author", "")));
        it.album = o.optString("album", "");
        it.cover = o.optString("cover", o.optString("pic", ""));
        it.playUrl = o.optString("play_url", o.optString("url", ""));
        it.id = o.optString("song_id", o.optString("id", ""));
        return it;
    }

    private static List<Item> search163(String kw) {
        List<Item> out = new ArrayList<Item>();
        try {
            String full = "https://music.163.com/api/search/get/web?s="
                + URLEncoder.encode(kw, "UTF-8") + "&type=1&limit=30";
            String body = get(full);
            if (body == null) return out;
            JSONObject j = new JSONObject(body);
            JSONArray songs = j.optJSONObject("result") == null ? null
                : j.optJSONObject("result").optJSONArray("songs");
            if (songs == null) return out;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject o = songs.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.name = o.optString("name", "");
                it.id = String.valueOf(o.optLong("id", 0));
                JSONArray ar = o.optJSONArray("artists");
                if (ar != null && ar.length() > 0)
                    it.artist = ar.optJSONObject(0).optString("name", "");
                JSONObject al = o.optJSONObject("album");
                if (al != null) {
                    it.album = al.optString("name", "");
                    it.cover = al.optString("picUrl", "");
                }
                out.add(it);
            }
        } catch (Throwable t) { }
        return out;
    }

    static String get(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36");
            c.setRequestProperty("Referer", "https://music.163.com/");
            lastHttp = c.getResponseCode();
            InputStream in = lastHttp >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return null;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return bos.toString("UTF-8");
        } catch (Throwable t) { return null; }
    }
}
