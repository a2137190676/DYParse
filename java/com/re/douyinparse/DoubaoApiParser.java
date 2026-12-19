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
 * 豆包解析（BugPk-Api 统一接口，免 Cookie）。
 *
 * 接口：GET https://api-new.ifphp.com/api/doubao?key=KEY&url=<分享链接>
 * 返回：{code:200, msg:"...", data:{...}}（统一 JSON 3.0 媒体对象）
 *
 * 字段：
 *   type video/image/live；title/desc；author{name,id,avatar}；cover
 *   url=主视频直链；quality；duration；size/size_label
 *   images[]；video_backup[]（备选画质档）；music{}；extra{}
 *
 * 说明：豆包视频 CDN 是 365yg.com（与汽水音频同域），
 *      但内容差异靠 mime_type 区分（视频=video_mp4，音频=audio_*）。
 *      本类只处理豆包分享链接，不误伤汽水。
 */
public class DoubaoApiParser {

    static final String TAG = "DYP";

    /** BugPk-Api 豆包解析端点（密钥走 DoubaoSecret，不进开源仓库） */
    static final String API = "https://api-new.ifphp.com/api/doubao";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    // ---------------- 数据结构 ----------------

    public static class Item {
        public String id = "";
        public String title = "";
        public String desc = "";
        public String author = "";
        public String cover = "";
        public String playUrl = "";
        public String quality = "";
        public long durationSec = 0;
        public long size = 0;
        public String sizeLabel = "";
        public String type = "video";     // video / image / live
        public List<String> images = new ArrayList<String>();
        public List<String[]> gears = new ArrayList<String[]>();
        public String musicUrl = "";
        public String musicTitle = "";

        public boolean ok = false;
        public String err = "";

        public boolean hasVideo(){ return playUrl != null && playUrl.length() > 0; }
        public boolean hasImages(){ return images != null && images.size() > 0; }
        public boolean hasMusic(){ return musicUrl != null && musicUrl.length() > 0; }
    }

    // ---------------- 主入口 ----------------

    /** 解析豆包分享链接。绝不抛异常。 */
    public static Item resolve(Context ctx, String url){
        Item it = new Item();
        if(url == null || url.trim().length() == 0){
            it.err = "请输入豆包分享链接";
            return it;
        }
        try{
            String full = API
                + "?key=" + URLEncoder.encode(DoubaoSecret.key(), "UTF-8")
                + "&url=" + URLEncoder.encode(url.trim(), "UTF-8");
            String body = get(full);
            if(body == null || body.length() == 0){ it.err = "空响应"; return it; }
            JSONObject j = new JSONObject(body);
            int code = j.optInt("code", -1);
            if(code != 200){
                it.err = "code=" + code + " " + j.optString("msg", "");
                return it;
            }
            Object dO = j.opt("data");
            if(dO == null || dO instanceof JSONArray){ it.err = "data 为空"; return it; }
            JSONObject d = (JSONObject) dO;
            fill(it, d);
            it.ok = it.hasVideo() || it.hasImages() || it.hasMusic();
            if(!it.ok) it.err = "未取到豆包内容";
        }catch(Throwable t){
            it.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "DB_API_ERR " + t);
        }
        return it;
    }

    static void fill(Item it, JSONObject d){
        it.type = d.optString("type", "video");
        it.title = d.optString("title", "");
        it.desc = d.optString("desc", "");
        JSONObject author = d.optJSONObject("author");
        if(author != null) it.author = author.optString("name", "");
        it.cover = d.optString("cover", "");
        it.playUrl = d.optString("url", "");
        it.quality = d.optString("quality", "");
        it.durationSec = d.optLong("duration", 0);
        it.size = d.optLong("size", 0);
        it.sizeLabel = d.optString("size_label", "");
        it.id = d.optString("video_id", d.optString("id", ""));

        // 备选画质档
        JSONArray vb = d.optJSONArray("video_backup");
        if(vb != null){
            for(int i = 0; i < vb.length(); i++){
                JSONObject g = vb.optJSONObject(i);
                if(g == null) continue;
                String u = g.optString("url", "");
                if(u.length() == 0) continue;
                String lb = g.optString("quality", "");
                if(lb.length() == 0) lb = g.optString("label", "");
                if(lb.length() == 0) lb = g.optString("gear_name", "");
                if(lb.length() == 0) lb = "备选" + (i + 1);
                it.gears.add(new String[]{ lb, u, "0", "0" });
            }
        }
        // 主视频也进档位表
        if(it.playUrl.length() > 0 && it.gears.isEmpty()){
            String lb = it.quality.length() > 0 ? it.quality : "默认";
            it.gears.add(new String[]{ lb, it.playUrl, "0", "0" });
        }

        // 图集
        JSONArray im = d.optJSONArray("images");
        if(im != null){
            for(int i = 0; i < im.length(); i++){
                Object o = im.opt(i);
                String v = o instanceof String ? ((String) o).trim() : "";
                if(v.length() > 0) it.images.add(v);
            }
        }

        // 音乐
        JSONObject mu = d.optJSONObject("music");
        if(mu != null){
            it.musicUrl = mu.optString("url", "");
            it.musicTitle = mu.optString("title", "");
        }
    }

    // ---------------- 输出 ----------------

    public static String toText(Item it){
        if(it == null) return "豆包解析失败";
        if(!it.ok) return "解析失败：" + it.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【平台】豆包\n");
        if(it.id.length() > 0) sb.append("【作品ID】").append(it.id).append("\n");
        if(it.title.length() > 0) sb.append("【标题】").append(it.title).append("\n");
        if(it.author.length() > 0) sb.append("【作者】").append(it.author).append("\n");
        if(it.desc.length() > 0 && !it.desc.equals(it.title)) sb.append("【描述】").append(it.desc).append("\n");
        if(it.cover.length() > 0) sb.append("【封面】").append(it.cover).append("\n");
        if(it.durationSec > 0) sb.append("【时长】").append((long)it.durationSec).append("s\n");
        if(it.sizeLabel.length() > 0) sb.append("【大小】").append(it.sizeLabel).append("\n");
        if(it.hasVideo()) sb.append("【视频直链】").append(it.playUrl).append("\n");
        if(it.hasMusic()){
            sb.append("【背景音乐直链】").append(it.musicUrl).append("\n");
            if(it.musicTitle.length() > 0) sb.append("【背景音乐标题】").append(it.musicTitle).append("\n");
        }
        if(it.hasImages()){
            sb.append("【图集】").append(it.images.size()).append(" 张\n");
            for(int i = 0; i < it.images.size(); i++){
                sb.append("【图").append(i + 1).append("】").append(it.images.get(i)).append("\n");
            }
        }
        return sb.toString();
    }

    /** 生成媒体信息 [imgs, play, cover]，与 o2(text, imgs, play, cover) 对齐 */
    public static String[] toMedia(Item it){
        if(it == null || !it.ok) return new String[]{"", "", ""};
        StringBuilder im = new StringBuilder();
        for(int i = 0; i < it.images.size(); i++){
            if(im.length() > 0) im.append("|");
            im.append(it.images.get(i));
        }
        return new String[]{ im.toString(), it.playUrl, it.cover };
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