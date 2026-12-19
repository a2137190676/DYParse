package com.re.douyinparse;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷狗音乐歌手主页解析（移动端官方接口，免签名）。
 *
 * 实测：
 *   歌手歌曲：https://mobileservice.kugou.com/api/v3/singer/song?page=1&pagesize=30&singerid=3520&sorttype=2
 *     → {data:{total:1905, info:[{hash, filename, album_name, duration, audio_id...}]}}
 *   歌手信息：https://mobileservice.kugou.com/api/v3/singer/info?singerid=3520
 *     → {data:{singername:"周杰伦", songcount:1905...}}
 *
 * 分享链接 m.kugou.com/share/?share_type=singer&singerid=3520 是空壳，
 * 直接提取 singerid 后调接口。
 */
public class KgArtistParser {

    static final String TAG = "DYP";
    static final String UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    public static class Song {
        public String hash = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public int durationSec = 0;
    }

    public static class Result {
        public boolean ok = false;
        public String artistId = "";
        public String artistName = "";
        public String err = "";
        public final List<Song> songs = new ArrayList<Song>();
    }

    public static boolean isKgArtistUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(!s.contains("kugou.com")) return false;
        return s.contains("share_type=singer") || s.contains("singerid=") || s.contains("/singer/");
    }

    public static String extractArtistId(String u){
        if(u == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("singerid=(\\d+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(u);
        if(m.find()) return m.group(1);
        m = java.util.regex.Pattern.compile("/singer/(\\d+)").matcher(u);
        if(m.find()) return m.group(1);
        return "";
    }

    public static Result resolve(String url){
        Result r = new Result();
        r.artistId = extractArtistId(url);
        if(r.artistId.length() == 0){
            r.err = "无法识别歌手 ID";
            return r;
        }
        try{
            String infoUrl = "https://mobileservice.kugou.com/api/v3/singer/info?singerid=" + r.artistId;
            String infoBody = get(infoUrl);
            JSONObject info = new JSONObject(infoBody);
            JSONObject infoData = info.optJSONObject("data");
            if(infoData != null) r.artistName = infoData.optString("singername", "");

            String songUrl = "https://mobileservice.kugou.com/api/v3/singer/song?page=1&pagesize=60&singerid="
                    + r.artistId + "&sorttype=2";
            String body = get(songUrl);
            JSONObject j = new JSONObject(body);
            JSONObject data = j.optJSONObject("data");
            if(data == null){ r.err = "歌曲接口无数据"; return r; }
            JSONArray arr = data.optJSONArray("info");
            if(arr == null){ r.err = "歌曲列表为空"; return r; }
            for(int i=0;i<arr.length();i++){
                JSONObject o = arr.optJSONObject(i);
                if(o == null) continue;
                String hash = o.optString("hash", "");
                if(hash.length() < 32) continue;
                Song s = new Song();
                s.hash = hash;
                String fn = o.optString("filename", "");
                if(fn.length() > 0){
                    int sp = fn.indexOf(" - ");
                    if(sp > 0){
                        if(s.artist.length() == 0) s.artist = fn.substring(0, sp).trim();
                        s.name = fn.substring(sp+3).trim();
                    } else s.name = fn;
                }
                if(s.artist.length() == 0) s.artist = r.artistName;
                s.album = o.optString("album_name", "");
                s.durationSec = o.optInt("duration", 0);
                r.songs.add(s);
            }
            r.ok = r.songs.size() > 0;
            if(!r.ok) r.err = "未解析到歌曲";
            Log.i(TAG, "KGARTIST id=" + r.artistId + " name=" + r.artistName
                + " songs=" + r.songs.size());
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "KGARTIST_ERR " + t);
        }
        return r;
    }

    static String get(String url){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10000); c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", "https://m.kugou.com/");
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            int code = c.getResponseCode();
            in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            if(in == null) return "";
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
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