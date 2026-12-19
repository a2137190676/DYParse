package com.re.douyinparse;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷我音乐歌手主页解析（SSR 内嵌 JSON，免签名）。
 *
 * 实测：http://m.kuwo.cn/newh5/artist/artistDetail?id=336
 *   → 302 到 http://m.kuwo.cn/newh5app/singers/336
 *   → Nuxt SSR 页 87KB，window.__NUXT__ 里有 music.list，
 *     首屏 9 首歌：id:228908,name:"晴天",album_name:"叶惠美"...
 *
 * 只用正则抽取 id/name/album_name/artist_name，不依赖 Nuxt 压缩变量映射。
 */
public class KwArtistParser {

    static final String TAG = "DYP";
    static final String UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    public static class Song {
        public String id = "";
        public String name = "";
        public String artist = "";
        public String album = "";
        public String cover = "";
    }

    public static class Result {
        public boolean ok = false;
        public String artistId = "";
        public String artistName = "";
        public String err = "";
        public final List<Song> songs = new ArrayList<Song>();
    }

    /** 是否酷我歌手主页链接（含 artistDetail / singers / artistid） */
    public static boolean isKwArtistUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(!s.contains("kuwo.cn")) return false;
        return s.contains("artistdetail") || s.contains("/singers/") || s.contains("artistid=");
    }

    /** 从歌手主页链接提取 artist id */
    public static String extractArtistId(String u){
        if(u == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("(?:[?&]id=|/singers/|artistid=)(\\d{1,8})", java.util.regex.Pattern.CASE_INSENSITIVE)
            .matcher(u);
        if(m.find()) return m.group(1);
        return "";
    }

    /** 解析歌手主页，返回歌曲列表 */
    public static Result resolve(String url){
        Result r = new Result();
        r.artistId = extractArtistId(url);
        if(r.artistId.length() == 0){
            r.err = "无法识别歌手 ID";
            return r;
        }
        try{
            String full = "http://m.kuwo.cn/newh5/artist/artistDetail?id=" + r.artistId;
            String html = fetch(full);
            if(html == null || html.length() < 100){
                r.err = "歌手页请求失败";
                return r;
            }
            // 歌手名：<title>周杰伦 - 歌手 - 酷我音乐</title> 或 meta keywords
            java.util.regex.Matcher mn = java.util.regex.Pattern
                .compile("<title>([^<]+)</title>").matcher(html);
            if(mn.find()){
                String t = mn.group(1).trim();
                // 形如「周杰伦单曲_在线试听_酷我音乐」或「周杰伦 - 歌手 - 酷我音乐」
                int sp = t.indexOf(" - ");
                if(sp > 0) r.artistName = t.substring(0, sp).trim();
                else {
                    int us = t.indexOf('_');
                    r.artistName = us > 0 ? t.substring(0, us).trim() : t;
                    if(r.artistName.endsWith("单曲"))
                        r.artistName = r.artistName.substring(0, r.artistName.length() - 2);
                }
            }
            // 歌曲：id:228908,name:"晴天",album_name:"叶惠美",artist_name:"周杰伦"
            java.util.regex.Matcher ms = java.util.regex.Pattern
                .compile("id:(\\d{4,9}),name:\"([^\"]{1,120})\"")
                .matcher(html);
            java.util.HashSet<String> seen = new java.util.HashSet<String>();
            while(ms.find() && r.songs.size() < 60){
                String id = ms.group(1);
                if(!seen.add(id)) continue;
                Song s = new Song();
                s.id = id;
                s.name = unescapeJs(ms.group(2));
                // 往后截取 300 字符找专辑/歌手
                int end = Math.min(html.length(), ms.end() + 300);
                String seg = html.substring(ms.end(), end);
                java.util.regex.Matcher ma = java.util.regex.Pattern
                    .compile("album_name:\"([^\"]{1,120})\"").matcher(seg);
                if(ma.find()) s.album = unescapeJs(ma.group(1));
                java.util.regex.Matcher mar = java.util.regex.Pattern
                    .compile("artist_name:([a-z]),").matcher(seg);
                // artist_name 常是压缩变量引用，兜底用歌手名
                s.artist = r.artistName;
                r.songs.add(s);
            }
            r.ok = r.songs.size() > 0;
            if(!r.ok) r.err = "歌手页未解析到歌曲（页面结构可能变化）";
            Log.i(TAG, "KWARTIST id=" + r.artistId + " name=" + r.artistName
                + " songs=" + r.songs.size());
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "KWARTIST_ERR " + t);
        }
        return r;
    }

    static String unescapeJs(String s){
        if(s == null) return "";
        return s.replace("\\u002F", "/").replace("\\\"", "\"")
                .replace("\\n", " ").replace("\\t", " ").trim();
    }

    /** 跟随 302 抓 HTML（含 http→https 降级处理） */
    static String fetch(String url){
        String cur = url;
        for(int hop = 0; hop < 5; hop++){
            HttpURLConnection c = null;
            InputStream in = null;
            try{
                c = (HttpURLConnection) new URL(cur).openConnection();
                c.setRequestMethod("GET");
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept", "text/html,application/xhtml+xml");
                int code = c.getResponseCode();
                if(code == 301 || code == 302 || code == 307 || code == 308){
                    String loc = c.getHeaderField("Location");
                    c.disconnect(); c = null;
                    if(loc == null || loc.length() == 0) break;
                    if(loc.startsWith("/")) loc = "http://m.kuwo.cn" + loc;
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
            }catch(Throwable t){
                return "";
            }finally{
                try{ if(in != null) in.close(); }catch(Throwable t){}
                try{ if(c != null) c.disconnect(); }catch(Throwable t){}
            }
        }
        return "";
    }
}
