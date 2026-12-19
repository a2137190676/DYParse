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
 * 抖音 / 快手 主页作品列表解析（臻想 API，api.zhcnli.cn）。
 *
 * 抖音：GET https://api.zhcnli.cn/API/dyzy.php?apikey=KEY&url=<主页链接>
 *   返回 {code:200, message, data:[...]}（单条作品含无水印直链/标题/封面等）
 *
 * 快手：GET https://api.zhcnli.cn/API/ks_works.php?apikey=KEY&url=<主页链接>&pages=N
 *   可选：ck（登录 Cookie）、sleep、pcursor、ck64、pretty
 *   返回 {ok:true, data:[...]}；匿名时上游可能要求登录（result=109），需传 ck
 *
 * 说明：两站主页作品量大，接口按 pages 分页拉取（默认全量），
 *      App 侧统一转成 ProfileItem 列表进「列表」页。
 */
public class ZhcnHomeParser {

    static final String TAG = "DYP";
    static final String DY_API = "https://api.zhcnli.cn/API/dyzy.php";
    static final String KS_API = "https://api.zhcnli.cn/API/ks_works.php";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 单条作品（两站统一结构） */
    public static class HomeItem {
        public String id = "";
        public String title = "";
        public String playUrl = "";
        public String cover = "";
        public String author = "";
        public long durationSec = 0;
        public List<String> images = new ArrayList<String>();
    }

    /** 主页解析结果 */
    public static class HomeResult {
        public final List<HomeItem> items = new ArrayList<HomeItem>();
        public String author = "";
        public String err = "";
        public boolean ok = false;
        public int rawCount = 0;
    }

    // ---------------- 平台识别 ----------------

    /** 抖音主页链接（/user/MS4w... 或分享主页短链） */
    public static boolean isDyHomeUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        if(!(s.contains("douyin.com") || s.contains("iesdouyin.com"))) return false;
        return s.contains("/user/") || s.contains("share/user");
    }

    /** 快手主页链接（/profile/xxx 或 v.kuaishou.com 主页短链） */
    public static boolean isKsHomeUrl(String u){
        if(u == null) return false;
        String s = u.toLowerCase().trim();
        if(s.startsWith("magnet:") || s.contains(".torrent")) return false;
        if(!(s.contains("kuaishou.com") || s.contains("chenzhongtech.com")
                || s.contains("gifshow.com"))) return false;
        return s.contains("/profile/") || s.contains("/fw/user/")
            || s.contains("v.kuaishou.com");
    }

    // ---------------- 抖音主页 ----------------

    /** 抖音主页解析。绝不抛异常。 */
    public static HomeResult resolveDy(Context ctx, String url){
        HomeResult r = new HomeResult();
        try{
            // type=1：接口官方示例要求的参数（主页作品列表模式）
            String full = DY_API
                + "?apikey=" + URLEncoder.encode(ZhcnSecret.key(), "UTF-8")
                + "&url=" + URLEncoder.encode(url.trim(), "UTF-8")
                + "&type=1";
            // 官方示例：连接超时 5s、读取超时 15s（上游解析慢，别给太长也别太短）
            String body = get(full, 15000);
            if(body == null || body.length() == 0){ r.err = "空响应"; return r; }
            // 官方示例：HTTP >= 400 时响应体是 {"error":{"code":N,"message":"..."}}
            if(body.trim().startsWith("<")){
                r.err = "接口服务异常（返回 HTML 而非 JSON）\n"
                    + "说明：api.zhcnli.cn 后端当前故障（实测 dyzy.php 与 ks_works.php 同时 404/502）\n"
                    + "等接口恢复后本功能自动可用";
                Log.i(TAG, "DYHOME_HTML " + body.substring(0, Math.min(120, body.length())));
                return r;
            }
            JSONObject j = new JSONObject(body);
            // 网关层错误：{"error":{"code":N,"message":"..."}}
            JSONObject errObj = j.optJSONObject("error");
            if(errObj != null){
                r.err = "接口返回 " + errObj.optInt("code", 0) + " "
                    + errObj.optString("message", "");
                return r;
            }
            // 业务层：HTTP 200 也必须查 code（官方示例明确要求）
            String code = j.optString("code", "200");
            if(!"200".equals(code)){
                r.err = "业务失败 code=" + code + " msg="
                    + j.optString("msg", j.optString("message", ""));
                return r;
            }
            fillItems(r, j.opt("data"));
            r.ok = r.items.size() > 0;
            if(!r.ok) r.err = "未取到作品";
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "DYHOME_ERR " + t);
        }
        return r;
    }

    // ---------------- 快手主页 ----------------

    /** 快手主页解析。ck 可空（匿名尝试，失败提示需登录）。 */
    public static HomeResult resolveKs(Context ctx, String url, String ck, int pages){
        HomeResult r = new HomeResult();
        try{
            String full = KS_API
                + "?apikey=" + URLEncoder.encode(ZhcnSecret.key(), "UTF-8")
                + "&url=" + URLEncoder.encode(url.trim(), "UTF-8");
            if(pages > 0) full += "&pages=" + pages;
            if(ck != null && ck.trim().length() > 0){
                full += "&ck=" + URLEncoder.encode(ck.trim(), "UTF-8");
            }
            String body = get(full, 90000);
            if(body == null || body.length() == 0){ r.err = "空响应"; return r; }
            JSONObject j = new JSONObject(body);
            boolean ok = j.optBoolean("ok", false);
            if(!ok){
                String err = j.optString("error", "");
                if(err.contains("109") || err.contains("登录")){
                    r.err = "快手主页需要登录 Cookie\n上游要求登录（result=109）\n"
                        + "请在设置 → 快手 Cookie 里配置后重试";
                } else {
                    r.err = err.length() > 0 ? err : "快手主页解析失败";
                }
                return r;
            }
            fillItems(r, j.opt("data"));
            r.ok = r.items.size() > 0;
            if(!r.ok) r.err = "未取到作品";
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "KSHOME_ERR " + t);
        }
        return r;
    }

    // ---------------- 字段映射 ----------------

    /** 把两站 data 数组转成统一 HomeItem（字段名兼容多写法） */
    static void fillItems(HomeResult r, Object dataO){
        try{
            JSONArray arr = null;
            if(dataO instanceof JSONArray){
                arr = (JSONArray) dataO;
            } else if(dataO instanceof JSONObject){
                JSONObject d = (JSONObject) dataO;
                // 有些返回把列表放在 data.list / data.items / data.aweme_list
                arr = d.optJSONArray("list");
                if(arr == null) arr = d.optJSONArray("items");
                if(arr == null) arr = d.optJSONArray("aweme_list");
                if(arr == null) arr = d.optJSONArray("works");
                if(arr == null) arr = d.optJSONArray("photos");
                r.author = firstOf(d, "nickname", "author", "name", "user_name");
            }
            if(arr == null) return;
            r.rawCount = arr.length();
            for(int i = 0; i < arr.length(); i++){
                JSONObject o = arr.optJSONObject(i);
                if(o == null) continue;
                HomeItem it = new HomeItem();
                it.id = firstOf(o, "aweme_id", "id", "photo_id", "works_id");
                it.title = firstOf(o, "desc", "title", "caption", "content");
                it.cover = firstOf(o, "cover", "cover_url", "thumbnail", "poster");
                it.author = firstOf(o, "nickname", "author", "author_name", "user_name");
                it.playUrl = firstOf(o, "play", "play_url", "video_url", "url", "nwm_url", "download_url");
                it.durationSec = o.optLong("duration", o.optLong("duration_sec", 0));
                // 图集
                JSONArray imgs = o.optJSONArray("images");
                if(imgs == null) imgs = o.optJSONArray("image_list");
                if(imgs != null){
                    for(int k = 0; k < imgs.length(); k++){
                        Object io = imgs.opt(k);
                        String u = "";
                        if(io instanceof String) u = ((String) io).trim();
                        else if(io instanceof JSONObject){
                            u = firstOf((JSONObject) io, "url", "src", "download_url");
                        }
                        if(u.length() > 0) it.images.add(u);
                    }
                }
                if(it.id.length() == 0 && it.title.length() == 0 && it.playUrl.length() == 0) continue;
                r.items.add(it);
                if(r.author.length() == 0 && it.author.length() > 0) r.author = it.author;
            }
            Log.i(TAG, "HOMELIST raw=" + r.rawCount + " kept=" + r.items.size());
        }catch(Throwable t){
            Log.i(TAG, "HOMELIST_ERR " + t);
        }
    }

    static String firstOf(JSONObject o, String... keys){
        if(o == null) return "";
        for(String k : keys){
            String v = o.optString(k, "");
            if(v != null && v.length() > 0 && !"null".equals(v)) return v.trim();
        }
        return "";
    }

    // ---------------- HTTP ----------------

    static String get(String url, int readMs){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(12000);
            c.setReadTimeout(readMs);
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
            if(code < 200 || code >= 300){
                Log.i(TAG, "HOMELIST_HTTP " + code + " body="
                    + body.substring(0, Math.min(160, body.length())));
            }
            return body;
        }catch(Throwable t){
            Log.i(TAG, "HOMELIST_HTTP_ERR " + t.getClass().getSimpleName());
            return "";
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }
}