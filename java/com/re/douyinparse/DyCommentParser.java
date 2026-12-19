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
 * 抖音评论解析（臻想 API）。
 *
 * 端点：GET https://api.zhcnli.cn/API/comment.php
 * 权威参数（来自接口市场 #/market/30 详情页）：
 *   apikey   必填  密钥
 *   url      二选一 作品链接或 ID
 *   aweme_id 二选一 作品 ID
 *   cursor   可选  翻页游标
 *   count    可选  每页条数 1~50
 *   expand   可选  每条主评论自动展开子回复条数（0=关闭）
 *   cid      可选  传了就只拉该评论的子回复（配合 cursor 翻页）
 *
 * 返回：{"code":"200","msg":"ok","data":{
 *          aweme_id,total,count,has_more,next_cursor,comments:[...]}}
 * 失败：{"code":"400/502","msg":"...","data":[]}
 * 网关：HTTP>=400 → {"error":{"code":N,"message":"..."}}
 *
 * 实测备注：服务面板 24h 成功率 91.3%，偶发 502「cookie 可能失效」为服务端
 * 抖音 Cookie 过期窗口，非参数问题；恢复后本类无需改动。
 */
public class DyCommentParser {

    static final String TAG = "DYP";
    static final String API = "https://api.zhcnli.cn/API/comment.php";

    static final String UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 单条评论 */
    public static class Comment {
        public String cid = "";
        public String text = "";
        public String nickname = "";
        public String avatar = "";
        public String uid = "";
        /** IP 属地（接口 ip_label，如「广东」） */
        public String ipLabel = "";
        public long diggCount = 0;
        public long replyTotal = 0;
        public long createTime = 0;
        /** 评论内图集 / 视频（接口 images[] / videos[]） */
        public final List<String> images = new ArrayList<String>();
        public final List<String> videos = new ArrayList<String>();
        /** 预览回复（reply_preview[]） */
        public final List<Comment> replyPreview = new ArrayList<Comment>();
        /** 完整子回复（expand>0 时有 replies[]） */
        public final List<Comment> replies = new ArrayList<Comment>();
        public boolean repliesHasMore = false;
        /** 表情名 → 图片 URL（本地直连通道的 text_extra.emoji_list 才有） */
        public final java.util.LinkedHashMap<String, String> emojiMap =
                new java.util.LinkedHashMap<String, String>();
        /** 用户发的表情包图（sticker.animate_url/static_url，动图优先） */
        public String stickerUrl = "";
        public int stickerW = 0;
        public int stickerH = 0;
    }

    /** 回复首页缓存：cid -> 首页结果（预取通道回填，点开秒显共用） */
    static final java.util.LinkedHashMap<String, ReplyResult> sReplyCache =
            new java.util.LinkedHashMap<String, ReplyResult>();
    static final int REPLY_CACHE_MAX = 64;
    /** 正在预取的作品 ID（防同一作品重复起预取线程） */
    static volatile String sWarmingAid = "";

    /** 取缓存的回复首页；无缓存返回 null */
    public static ReplyResult getCachedReplies(String cid){
        if(cid == null || cid.length() == 0) return null;
        synchronized(sReplyCache){ return sReplyCache.get(cid.trim()); }
    }

    static void putReplyCache(String cid, ReplyResult rr){
        if(cid == null || cid.length() == 0 || rr == null || !rr.ok) return;
        synchronized(sReplyCache){
            sReplyCache.remove(cid);
            sReplyCache.put(cid, rr);
            while(sReplyCache.size() > REPLY_CACHE_MAX){
                String first = sReplyCache.keySet().iterator().next();
                sReplyCache.remove(first);
            }
        }
    }

    /**
     * 预取：评论页打开后，后台串行拉前几条带回复评论的回复首页。
     * 用户点「查看回复」时 fetchReplies 命中缓存直接返回，秒显。
     */
    public static void warmReplies(final Context ctx, final String awemeId,
                                   final List<Comment> comments){
        if(ctx == null || comments == null || comments.size() == 0) return;
        final String aid = awemeId == null ? "" : awemeId.trim();
        if(aid.length() == 0) return;
        synchronized(DyCommentParser.class){
            if(sWarmingAid != null && sWarmingAid.equals(aid)) return;
            sWarmingAid = aid;
        }
        new Thread(new Runnable(){ public void run(){
            try{ Thread.sleep(1500); }catch(Throwable t){}   // 让主列表先渲染完
            int warmed = 0;
            for(Comment c : comments){
                if(warmed >= 8) break;
                if(c == null || c.replyTotal <= 0) continue;
                if(c.replies.size() > 0 || c.replyPreview.size() > 0) continue;
                String key = c.cid == null ? "" : c.cid.trim();
                if(key.length() == 0) continue;
                if(getCachedReplies(key) != null) continue;
                fetchReplies(ctx, aid, key, 20, "");
                warmed++;
                try{ Thread.sleep(300); }catch(Throwable t){}
            }
            Log.i(TAG, "DYRPL_WARM done warmed=" + warmed + "/" + comments.size());
        }}, "dy-reply-warm").start();
    }

    /** 解析结果 */
    public static class Result {
        public String awemeId = "";
        public long total = 0;
        public int count = 0;
        public boolean hasMore = false;
        public String nextCursor = "";
        public final List<Comment> comments = new ArrayList<Comment>();
        public boolean ok = false;
        public String err = "";
        /** 评论来源：local=本地直连（抖音官方接口）/ thirdparty=臻想 API */
        public String src = "";
    }

    // ---------------- 主入口 ----------------

    /**
     * 拉评论。绝不抛异常。
     * 双通道：本地直连（WebView 实时 Cookie + a_bogus 签名，无数量限制、无额度）
     *        → 失败自动回落第三方 API（臻想，受 Cookie 失效/评论量限制）。
     * @param urlOrId 作品链接（v.douyin.com/... 或 www.douyin.com/video/...）或纯 aweme_id
     * @param count   每页条数，1~50（越界自动夹紧）
     * @param expand  展开子回复条数，0=关闭
     * @param cursor  翻页游标（首页传空）
     * @param cid     只看该评论的子回复（传空则拉主评论）
     */
    public static Result resolve(Context ctx, String urlOrId, int count, int expand,
                                 String cursor, String cid){
        Result r = new Result();
        if(urlOrId == null || urlOrId.trim().length() == 0){
            r.err = "请输入抖音作品链接或 aweme_id";
            return r;
        }
        try{
            String s = urlOrId.trim();
            String awemeId = "";
            if(s.matches("\\d{15,25}")){
                awemeId = s;
            } else {
                // 先从 URL 直抠；短链（v.douyin.com/xxx）要跟 302
                awemeId = DyDetail.extractAwemeId(s);
                if(awemeId.length() == 0 && s.contains("v.douyin.com")){
                    String real = followShort(s);
                    Log.i(TAG, "DYCMT_REDIR " + (real == null ? "null" : real.substring(0, Math.min(120, real.length()))));
                    if(real != null) awemeId = DyDetail.extractAwemeId(real);
                }
            }
            if(awemeId.length() == 0){
                r.err = "无法识别作品 ID\n请用抖音分享链接，或直接输入 aweme_id";
                return r;
            }
            r.awemeId = awemeId;
            // count 夹紧到 1~50
            int c = count <= 0 ? 20 : (count > 50 ? 50 : count);

            // ===== 通道 A：本地直连（WebView 实时 Cookie + a_bogus 签名）=====
            try{
                // ctx 实际是 MainActivity，取 WebView 实时 Cookie（msToken/ttwid 自动刷新）
                String cookie = ctx instanceof MainActivity
                    ? ((MainActivity) ctx).dyEffectiveCookie() : "";
                Log.i(TAG, "DYCMT_LOCAL id=" + awemeId + " ckLen="
                    + (cookie == null ? 0 : cookie.length()));
                long cur = 0;
                try{ cur = Long.parseLong(cursor == null || cursor.trim().length() == 0 ? "0" : cursor.trim()); }
                catch(Throwable t){ cur = 0; }
                String raw = DyDetail.fetchCommentList(awemeId, cur, c, 0, cookie, 3);
                // DEBUG：原始响应落盘，用于核对 image_list / text_extra.emoji_list 字段结构（验证后移除）
                try{
                    java.io.FileOutputStream fo = new java.io.FileOutputStream("/sdcard/dycmt_debug.json");
                    fo.write(raw.getBytes("UTF-8"));
                    fo.close();
                    Log.i(TAG, "DYCMT_DEBUG_DUMP bytes=" + raw.length());
                }catch(Throwable t){
                    Log.i(TAG, "DYCMT_DEBUG_DUMP_ERR " + t);
                }
                JSONObject j = new JSONObject(raw);
                int sc = j.optInt("status_code", -2);
                JSONArray larr = j.optJSONArray("comments");
                if(sc == 0 && larr != null){
                    r.total = j.optLong("total", 0);
                    r.count = larr.length();
                    r.hasMore = j.optInt("has_more", 0) == 1;
                    r.nextCursor = String.valueOf(j.optLong("cursor", cur + c));
                    for(int i = 0; i < larr.length(); i++){
                        JSONObject o = larr.optJSONObject(i);
                        if(o != null) r.comments.add(parseLocalComment(o));
                    }
                    r.ok = true;
                    r.src = "local";
                    // 统计表情/图片命中数（调试 emojiMap 是否有值）
                    int emojiHit = 0, imgHit = 0, stkHit = 0;
                    for(DyCommentParser.Comment cm : r.comments){
                        emojiHit += cm.emojiMap.size();
                        imgHit += cm.images.size();
                        if(cm.stickerUrl.length() > 0) stkHit++;
                    }
                    Log.i(TAG, "DYCMT_LOCAL_OK n=" + r.comments.size()
                        + " total=" + r.total + " more=" + r.hasMore
                        + " emojiUrls=" + emojiHit + " imgs=" + imgHit
                        + " stickers=" + stkHit);
                    return r;
                }
                Log.i(TAG, "DYCMT_LOCAL_FAIL sc=" + sc
                    + " err=" + j.optString("local_err", "").substring(0,
                        Math.min(120, j.optString("local_err", "").length())));
            }catch(Throwable t){
                Log.i(TAG, "DYCMT_LOCAL_ERR " + t);
            }

            // ===== 通道 B：第三方 API（臻想）=====
            Result b = viaThirdParty(ctx, awemeId, urlOrId, c, expand, cursor, cid);
            return b;
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "DYCMT_ERR " + t);
        }
        return r;
    }

    /** 子回复拉取结果 */
    public static class ReplyResult {
        /** 本页子回复 */
        public final List<Comment> replies = new ArrayList<Comment>();
        public boolean hasMore = false;
        public String nextCursor = "";
        public boolean ok = false;
        public String err = "";
        /** 来源：local=本地直连 / thirdparty=臻想 API */
        public String src = "";
    }

    /**
     * 拉某条主评论的全部子回复。绝不抛异常。
     * 双通道：本地直连（comment/list/reply + a_bogus 签名）→ 失败回落第三方 API（cid 参数）。
     * @param awemeId 作品 ID
     * @param cid     主评论 cid
     * @param count   每页条数 1~50
     * @param cursor  翻页游标（首页传空）
     */
    public static ReplyResult fetchReplies(Context ctx, String awemeId, String cid,
                                           int count, String cursor){
        ReplyResult r = new ReplyResult();
        if(awemeId == null || awemeId.trim().length() == 0
                || cid == null || cid.trim().length() == 0){
            r.err = "缺少作品 ID 或评论 ID";
            return r;
        }
        int c = count <= 0 ? 20 : (count > 50 ? 50 : count);
        long cur = 0;
        try{ cur = Long.parseLong(cursor == null || cursor.trim().length() == 0
                ? "0" : cursor.trim()); }
        catch(Throwable t){ cur = 0; }
        // 首页请求先查预取缓存（warmReplies 回填），命中直接秒回
        if(cur == 0){
            ReplyResult cached = getCachedReplies(cid);
            if(cached != null){
                Log.i(TAG, "DYRPL_CACHE_HIT cid=" + cid.trim()
                    + " n=" + cached.replies.size());
                return cached;
            }
        }
        // ===== 通道 A：蜘蛛 UA 直连（2026-12-14 实测：reply 端点唯一 200+JSON 通道）=====
        // 普通 Chrome UA 被 tarpit 12s；蜘蛛 UA 免签名免 Cookie 直拿全量回复。
        // 注意：蜘蛛通道响应无 ip_label 字段（服务端对蜘蛛通道降级），属地显示留空。
        try{
            String raw = DyDetail.fetchReplyList(awemeId.trim(), cid.trim(), cur, c, "", 4);
            JSONObject j = new JSONObject(raw);
            int sc = j.optInt("status_code", -2);
            JSONArray larr = j.optJSONArray("comments");
            if(sc == 0 && larr != null){
                r.hasMore = j.optInt("has_more", 0) == 1;
                r.nextCursor = String.valueOf(j.optLong("cursor", cur + c));
                for(int i = 0; i < larr.length(); i++){
                    JSONObject o = larr.optJSONObject(i);
                    if(o != null) r.replies.add(parseLocalComment(o));
                }
                        r.ok = true;
                        r.src = "local";
                        putReplyCache(cid, r);
                        Log.i(TAG, "DYRPL_LOCAL_OK cid=" + cid.trim() + " n=" + r.replies.size()
                            + " more=" + r.hasMore);
                        return r;
            }
            Log.i(TAG, "DYRPL_LOCAL_FAIL sc=" + sc);
            // 真实原因在 local_err（fetchReplyList 的 lastErr），透传给 UI
            String lerr = j.optString("local_err", "");
            r.err = lerr.length() > 0 ? lerr : ("本地通道 sc=" + sc);
        }catch(Throwable t){
            Log.i(TAG, "DYRPL_LOCAL_ERR " + t);
            r.err = "EX " + t.getClass().getSimpleName();
        }
        // ===== 通道 A2：离屏真浏览器（WebView + 页面原生 frontierSign 签名 + 页面内 fetch）=====
        // v2/v3 证明 reply 端点对 HttpURLConnection 形态返回 200 空响应，
        // 换真浏览器环境（Cookie/TLS/header 全原生）绕过响应层软屏蔽
        if(!r.ok){
            final java.util.concurrent.atomic.AtomicReference<String> wvBody =
                    new java.util.concurrent.atomic.AtomicReference<String>(null);
            final java.util.concurrent.atomic.AtomicReference<String> wvErr =
                    new java.util.concurrent.atomic.AtomicReference<String>("");
            final java.util.concurrent.CountDownLatch latch =
                    new java.util.concurrent.CountDownLatch(1);
            DyReplyWebView.fetch(ctx, awemeId.trim(), cid.trim(), cur, c, 45000,
                new DyReplyWebView.ReplyCb(){
                    public void onDone(String json, String err){
                        wvBody.set(json);
                        wvErr.set(err == null ? "" : err);
                        latch.countDown();
                    }
                });
            try{ latch.await(50, java.util.concurrent.TimeUnit.SECONDS); }
            catch(Throwable t){}
            String wj = wvBody.get();
            if(wj != null){
                try{
                    JSONObject j2 = new JSONObject(wj);
                    int sc2 = j2.optInt("status_code", -2);
                    JSONArray l2 = j2.optJSONArray("comments");
                    if(sc2 == 0 && l2 != null){
                        r.hasMore = j2.optInt("has_more", 0) == 1;
                        r.nextCursor = String.valueOf(j2.optLong("cursor", cur + c));
                        for(int i = 0; i < l2.length(); i++){
                            JSONObject o2 = l2.optJSONObject(i);
                            if(o2 != null) r.replies.add(parseLocalComment(o2));
                        }
                        r.ok = true;
                        r.src = "webview";
                        putReplyCache(cid, r);
                        Log.i(TAG, "DYRPL_WV_OK cid=" + cid.trim()
                            + " n=" + r.replies.size() + " more=" + r.hasMore);
                        return r;
                    }
                    Log.i(TAG, "DYRPL_WV_BADSC sc=" + sc2);
                    r.err = "浏览器通道 sc=" + sc2;
                }catch(Throwable t){
                    Log.i(TAG, "DYRPL_WV_PARSE " + t);
                    r.err = "浏览器通道解析失败";
                }
            } else {
                Log.i(TAG, "DYRPL_WV_FAIL " + wvErr.get());
                r.err = wvErr.get().length() > 0 ? wvErr.get() : DyReplyWebView.lastErr();
            }
        }

        // ===== 通道 B：第三方 API（臻想，cid 参数拉子回复）=====
        String localErr = r.err;
        try{
            Result b = viaThirdParty(ctx, awemeId.trim(), awemeId.trim(), c, 0,
                    cursor == null ? "" : cursor, cid.trim());
            if(b.ok){
                r.replies.addAll(b.comments);
                r.hasMore = b.hasMore;
                r.nextCursor = b.nextCursor;
                r.ok = true;
                r.src = "thirdparty";
                Log.i(TAG, "DYRPL_TP_OK cid=" + cid.trim() + " n=" + r.replies.size());
            } else {
                // 错误聚合：本地原因 + 第三方原因都给，方便定位
                r.err = (localErr.length() > 0 ? localErr + "；" : "") + b.err;
                Log.i(TAG, "DYRPL_TP_FAIL " + b.err.replace("\n", " | "));
            }
        }catch(Throwable t){
            r.err = (localErr.length() > 0 ? localErr + "；" : "") + "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "DYRPL_TP_ERR " + t);
        }
        return r;
    }

    /** 短链跟随 302（v.douyin.com → iesdouyin/share/video/<id>） */
    static String followShort(String url){
        HttpURLConnection c = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "text/html");
            c.getResponseCode();
            String real = c.getURL() == null ? url : c.getURL().toString();
            return real;
        }catch(Throwable t){
            return url;
        }finally{
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }

    /** 第三方 API 兜底通道（原逻辑） */
    static Result viaThirdParty(Context ctx, String awemeId, String urlOrId,
                                int count, int expand, String cursor, String cid){
        Result r = new Result();
        r.awemeId = awemeId;
        try{
            String q = urlOrId.trim();
            if(q.matches("\\d{15,25}")) q = awemeId;
            StringBuilder qb = new StringBuilder(API);
            qb.append("?apikey=").append(URLEncoder.encode(ZhcnSecret.key(), "UTF-8"));
            qb.append("&aweme_id=").append(awemeId);
            qb.append("&count=").append(count);
            if(expand > 0) qb.append("&expand=").append(expand);
            if(cursor != null && cursor.trim().length() > 0){
                qb.append("&cursor=").append(URLEncoder.encode(cursor.trim(), "UTF-8"));
            }
            if(cid != null && cid.trim().length() > 0){
                qb.append("&cid=").append(URLEncoder.encode(cid.trim(), "UTF-8"));
            }
            String body = get(qb.toString(), 20000);
            if(body == null || body.length() == 0){ r.err = "空响应"; return r; }
            if(body.trim().startsWith("<")){
                r.err = "接口服务异常（返回 HTML）\n请稍后重试";
                Log.i(TAG, "DYCMT_HTML " + body.substring(0, Math.min(120, body.length())));
                return r;
            }
            JSONObject j = new JSONObject(body);
            JSONObject errObj = j.optJSONObject("error");
            if(errObj != null){
                r.err = "接口返回 " + errObj.optInt("code", 0) + " "
                    + errObj.optString("message", "");
                return r;
            }
            String code = j.optString("code", "200");
            if(!"200".equals(code)){
                String msg = j.optString("msg", "");
                if("502".equals(code)){
                    r.err = "该作品评论未能获取（接口 502）\n"
                        + "常见原因：评论数过多导致上游抓取超时，或作品已删除/设为私密/评论已关闭。\n"
                        + "换个评论量小一些的作品试试；接口本身正常。";
                } else if(code.equals("400")){
                    r.err = "参数或链接无效：" + msg;
                } else {
                    r.err = "接口返回 " + code + "：" + msg;
                }
                return r;
            }
            Object dO = j.opt("data");
            if(!(dO instanceof JSONObject)){
                r.err = "无评论数据";
                return r;
            }
            JSONObject d = (JSONObject) dO;
            r.awemeId = d.optString("aweme_id", awemeId);
            r.total = d.optLong("total", 0);
            r.count = d.optInt("count", 0);
            r.hasMore = d.optBoolean("has_more", false);
            r.nextCursor = d.optString("next_cursor", "");
            JSONArray arr = d.optJSONArray("comments");
            if(arr != null){
                for(int i = 0; i < arr.length(); i++){
                    JSONObject o = arr.optJSONObject(i);
                    if(o == null) continue;
                    r.comments.add(parseComment(o));
                }
            }
            r.ok = true;
            r.src = "thirdparty";
            Log.i(TAG, "DYCMT_TP_OK n=" + r.comments.size() + " total=" + r.total);
        }catch(Throwable t){
            r.err = "EX " + t.getClass().getSimpleName();
            Log.i(TAG, "DYCMT_TP_ERR " + t);
        }
        return r;
    }

    static Comment parseComment(JSONObject o){
        Comment c = new Comment();
        c.cid = firstOf(o, "cid", "comment_id");
        c.text = firstOf(o, "text", "content");
        c.diggCount = o.optLong("digg_count", o.optLong("digg", 0));
        // 实测字段是 reply_total（不是 reply_comment_total）
        c.replyTotal = o.optLong("reply_total", o.optLong("reply_comment_total", 0));
        c.createTime = o.optLong("create_time", 0);
        // IP 属地（实测新增字段）
        c.ipLabel = firstOf(o, "ip_label", "ip_location");
        // 用户：实测是 user{nickname,uid,avatar}，avatar 是直链字符串
        JSONObject u = o.optJSONObject("user");
        if(u != null){
            c.nickname = firstOf(u, "nickname", "name", "unique_id");
            c.uid = firstOf(u, "uid", "id", "sec_uid");
            c.avatar = firstOf(u, "avatar", "avatar_url", "avatar_thumb");
            if(c.avatar.length() == 0){
                // 兜底：老结构 avatar_thumb.url_list[0]
                JSONObject av = u.optJSONObject("avatar_thumb");
                if(av != null){
                    JSONArray ul = av.optJSONArray("url_list");
                    if(ul != null && ul.length() > 0) c.avatar = ul.optString(0, "");
                }
            }
        }
        if(c.nickname.length() == 0) c.nickname = firstOf(o, "nickname", "user_name");
        // 评论内媒体：images[] / videos[]
        collectMedia(o.optJSONArray("images"), c.images);
        collectMedia(o.optJSONArray("videos"), c.videos);
        // 子回复：reply_preview（预览）+ replies（完整）
        fillReplies(o.optJSONArray("reply_preview"), c.replyPreview);
        fillReplies(o.optJSONArray("replies"), c.replies);
        c.repliesHasMore = o.optBoolean("replies_has_more", false);
        return c;
    }

    /** 收集评论内媒体地址（元素可能是字符串或 {url/url_list}） */
    static void collectMedia(JSONArray arr, List<String> out){
        if(arr == null) return;
        for(int i = 0; i < arr.length(); i++){
            Object e = arr.opt(i);
            String u = "";
            if(e instanceof String){
                u = ((String) e).trim();
            } else if(e instanceof JSONObject){
                JSONObject o = (JSONObject) e;
                u = firstOf(o, "url", "download_url", "src");
                if(u.length() == 0){
                    JSONArray ul = o.optJSONArray("url_list");
                    if(ul != null && ul.length() > 0) u = ul.optString(0, "");
                }
            }
            if(u.length() > 0) out.add(u);
        }
    }

    /** 填充回复数组（保留纯表情包/纯图回复：text 为空但有媒体也算有效回复） */
    static void fillReplies(JSONArray arr, List<Comment> out){
        if(arr == null) return;
        for(int i = 0; i < arr.length(); i++){
            JSONObject ro = arr.optJSONObject(i);
            if(ro == null) continue;
            Comment rc = parseComment(ro);
            if(rc.text.length() > 0 || rc.stickerUrl.length() > 0
                    || rc.images.size() > 0 || rc.emojiMap.size() > 0) out.add(rc);
        }
    }

    /**
     * 解析抖音官方 comment/list 接口的评论（字段结构与第三方不同）：
     *   cid / text / digg_count / reply_comment_total / create_time
     *   user{nickname, avatar_thumb{url_list[]}, uid, sec_uid}
     *   image_list[{url_list[]}]/ image_origin_list
     *   reply_comment_total / sub_comments（本地通道用 expand 参数拉不到，主要靠 reply_comment_total）
     *   text_extra[{emoji_list[{emoji_url}]}] —— 表情图（本地直连才有，这是自建通道的核心优势）
     */
    static Comment parseLocalComment(JSONObject o){
        Comment c = new Comment();
        c.cid = firstOf(o, "cid", "comment_id");
        c.text = firstOf(o, "text");
        c.diggCount = o.optLong("digg_count", 0);
        c.replyTotal = o.optLong("reply_comment_total", 0);
        c.createTime = o.optLong("create_time", 0);
        c.ipLabel = firstOf(o, "ip_label", "ip_location");
        // 用户：官方结构 user{nickname, avatar_thumb{url_list[]}, uid, sec_uid}
        JSONObject u = o.optJSONObject("user");
        if(u != null){
            c.nickname = firstOf(u, "nickname");
            c.uid = firstOf(u, "uid", "sec_uid");
            JSONObject av = u.optJSONObject("avatar_thumb");
            if(av != null){
                JSONArray ul = av.optJSONArray("url_list");
                if(ul != null && ul.length() > 0) c.avatar = ul.optString(0, "");
            }
            if(c.avatar.length() == 0) c.avatar = firstOf(u, "avatar", "avatar_url");
        }
        // ===== 用户发的表情包（sticker：static_url 静态图 / animate_url 动图）=====
        JSONObject st = o.optJSONObject("sticker");
        if(st == null){
            // 有些响应 sticker 在数组里（sticker_list）
            JSONArray sl = o.optJSONArray("sticker_list");
            if(sl != null && sl.length() > 0) st = sl.optJSONObject(0);
        }
        if(st != null){
            // animate_url 是动图（GIF/WebP），优先；static_url 是静帧
            JSONObject au = st.optJSONObject("animate_url");
            JSONObject su = au != null ? au : st.optJSONObject("static_url");
            if(su != null){
                JSONArray ul = su.optJSONArray("url_list");
                if(ul != null && ul.length() > 0){
                    // 取中间项：URL 列表通常按清晰度排列，末项可能带 HEIF 后缀
                    int idx = ul.length() > 1 ? 1 : 0;
                    c.stickerUrl = ul.optString(idx, ul.optString(0, ""));
                    c.stickerW = st.optInt("width", 0);
                    c.stickerH = st.optInt("height", 0);
                }
            }
        }
        // ===== 评论配图：image_list[{url_list[]}] =====
        JSONArray il = o.optJSONArray("image_list");
        if(il != null){
            for(int i = 0; i < il.length(); i++){
                JSONObject io = il.optJSONObject(i);
                if(io == null) continue;
                JSONArray ul = io.optJSONArray("url_list");
                if(ul != null && ul.length() > 0){
                    c.images.add(ul.optString(0, ""));
                }
            }
        }
        // ===== 评论内视频列表：video_list[] =====
        JSONArray vl2 = o.optJSONArray("video_list");
        if(vl2 != null){
            for(int i = 0; i < vl2.length(); i++){
                JSONObject vio = vl2.optJSONObject(i);
                if(vio == null) continue;
                JSONArray ul = vio.optJSONArray("url_list");
                if(ul != null && ul.length() > 0) c.videos.add(ul.optString(0, ""));
            }
        }
        // ===== 表情图（本地直连核心优势）=====
        // text_extra[{emoji_list[{emoji_url, shortname}]}] / text_emergency[...]
        JSONArray te = o.optJSONArray("text_extra");
        if(te != null){
            for(int i = 0; i < te.length(); i++){
                JSONObject t = te.optJSONObject(i);
                if(t == null) continue;
                JSONArray el = t.optJSONArray("emoji_list");
                if(el == null) continue;
                for(int k = 0; k < el.length(); k++){
                    JSONObject e = el.optJSONObject(k);
                    if(e == null) continue;
                    String eurl = firstOf(e, "emoji_url", "url");
                    String sname = firstOf(e, "shortname", "name");
                    if(eurl.length() > 0){
                        // 记下「名称 → URL」，渲染时替换 [名称]
                        c.emojiMap.put("[" + sname + "]", eurl);
                    }
                }
            }
        }
        // 子回复：reply_comment[]（本地接口响应里直接带时）
        JSONArray rp = o.optJSONArray("reply_comment");
        if(rp != null){
            for(int i = 0; i < rp.length(); i++){
                JSONObject ro = rp.optJSONObject(i);
                if(ro == null) continue;
                Comment rc = parseLocalComment(ro);
                if(rc.text.length() > 0 || rc.stickerUrl.length() > 0
                        || rc.images.size() > 0 || rc.emojiMap.size() > 0) c.replies.add(rc);
            }
        }
        return c;
    }

    static String firstOf(JSONObject o, String... keys){
        if(o == null) return "";
        for(String k : keys){
            String v = o.optString(k, "");
            if(v != null && v.length() > 0 && !"null".equals(v)) return v.trim();
        }
        return "";
    }

    // ---------------- 输出 ----------------

    /** 生成结果文本（【标签】值 形式，供 renderCards 切卡） */
    public static String toText(Result r, String headTitle){
        if(r == null) return "评论获取失败";
        if(!r.ok) return "评论获取失败：" + r.err;

        StringBuilder sb = new StringBuilder();
        sb.append("【平台】抖音评论\n");
        if(headTitle != null && headTitle.length() > 0){
            sb.append("【作品】").append(headTitle).append("\n");
        }
        if(r.awemeId.length() > 0) sb.append("【作品ID】").append(r.awemeId).append("\n");
        sb.append("【评论总数】").append(r.total).append("\n");
        sb.append("【本页条数】").append(r.comments.size()).append("\n");
        if(r.hasMore){
            sb.append("【下一页游标】").append(r.nextCursor).append("\n");
        }
        sb.append("\n");
        for(int i = 0; i < r.comments.size(); i++){
            Comment c = r.comments.get(i);
            sb.append("【").append(i + 1).append(".").append(c.nickname).append("】")
              .append(c.text).append("\n");
            // 赞 / 回复 / IP 属地
            StringBuilder meta = new StringBuilder();
            if(c.diggCount > 0) meta.append("赞 ").append(c.diggCount);
            if(c.replyTotal > 0){
                if(meta.length() > 0) meta.append(" · ");
                meta.append("回复 ").append(c.replyTotal);
            }
            if(c.ipLabel.length() > 0){
                if(meta.length() > 0) meta.append(" · ");
                meta.append(c.ipLabel);
            }
            if(meta.length() > 0) sb.append("　").append(meta).append("\n");
            // 评论内媒体
            for(int k = 0; k < c.images.size(); k++){
                sb.append("　【评论图").append(k + 1).append("】")
                  .append(c.images.get(k)).append("\n");
            }
            for(int k = 0; k < c.videos.size(); k++){
                sb.append("　【评论视频").append(k + 1).append("】")
                  .append(c.videos.get(k)).append("\n");
            }
            // 子回复（完整 replies 优先，其次 reply_preview）
            List<Comment> sub = c.replies.size() > 0 ? c.replies : c.replyPreview;
            for(int k = 0; k < sub.size() && k < 8; k++){
                Comment rc = sub.get(k);
                if(rc == null || rc.text.length() == 0) continue;
                sb.append("　↳ ").append(rc.nickname).append("：").append(rc.text).append("\n");
            }
            if(c.repliesHasMore) sb.append("　（还有更多回复）\n");
        }
        if(r.comments.size() == 0) sb.append("（该作品暂无评论）\n");
        return sb.toString();
    }

    // ---------------- HTTP ----------------

    static String get(String url, int readMs){
        HttpURLConnection c = null;
        InputStream in = null;
        try{
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod("GET");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(5000);      // 官方示例：连接超时 5s
            c.setReadTimeout(readMs);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
            if(in == null) return "";
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            String body = new String(bo.toByteArray(), "UTF-8");
            if(code < 200 || code >= 300){
                Log.i(TAG, "DYCMT_HTTP " + code + " body="
                    + body.substring(0, Math.min(160, body.length())));
            }
            return body;
        }catch(Throwable t){
            Log.i(TAG, "DYCMT_HTTP_ERR " + t.getClass().getSimpleName());
            return "";
        }finally{
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }
    }
}