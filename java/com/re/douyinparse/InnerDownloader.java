package com.re.douyinparse;

import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 应用内下载器：不走系统 DownloadManager，边下边写盘，带进度回调。
 */
public class InnerDownloader {

    static final String TAG = "DYP";
    private static String logAddress(String url){
        return YtParser.isDirectMedia(url) ? "[YouTube CDN]" : url;
    }
    // UA 需与 TtParser.MUA 保持一致，否则 TikTok CDN 会 403。
        static final String MUA = "Mozilla/5.0 (Linux; Android 12; Pixel 5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    /** 进度回调 */
    public interface Cb {
        void onStart(long totalBytes);
        void onProgress(long doneBytes, long totalBytes);
        void onDone(boolean ok, File out, String msg);
    }

    /**
     * 同步下载 url 到 target 文件。
     * @return 成功返回 true
     */
    /** 正在下载的 URL -> 取消标记。用户点「删除」时置位，读循环立刻退出。 */
    static final java.util.Set<String> CANCELED =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /** 取消某个 URL 的下载（不区分任务，同一 URL 只会在一条任务里） */
    public static void cancel(String url){
        if(url != null) CANCELED.add(url);
    }

    /** 清理取消标记（新任务开始时调，避免同 URL 又被误取消） */
    public static void clearCancel(String url){
        if(url != null) CANCELED.remove(url);
    }

    public static boolean fetch(String url, File target, Cb cb){
        return fetch(url, target, cb, null, null);
    }

    /**
     * 带 TikTok 会话的下载。
     * ttSession 非空且 URL 属于 TikTok 时，走 cookie 会话 + 直连/代理分流；
     * 否则按普通下载处理（Referer 自适应）。
     */
    public static boolean fetch(String url, File target, Cb cb, Object ttSessionObj){
        return fetch(url, target, cb, ttSessionObj, null);
    }

    public static boolean fetch(String url, File target, Cb cb, Object ttSessionObj, android.content.Context ctx){
        if(YtParser.isRelay(url)){
            if(cb != null) cb.onDone(false, null, "旧版 YouTube 中转已停用，请重新解析原链接");
            return false;
        }
        // 保留 .part 文件，重连时带 Range 从断点继续。
        // 2026-10 加强：后台被杀/网络抖动导致断流的场景，原来只 3 次且无退避，
        // 现改为最多 6 次 + 递增等待（1/2/3/5/8 秒），配合 .part 能接着下。
        File part = new File(target.getAbsolutePath() + ".part");
        // 分片残留：分片会预分配整块文件，中断后 .part 长度=总长，
        // 单线程续传会误判成「已下完」，见到标记就整体重下
        File segMark = new File(target.getAbsolutePath() + ".segpart");
        if(segMark.exists()){
            Log.i(TAG, "IDL_SEG_STALE 检测到分片残留，清理重下");
            try{ if(part.exists()) part.delete(); }catch(Throwable t){}
            try{ segMark.delete(); }catch(Throwable t){}
        }
        // 先试分片并发（多线程 Range 下载）：只有支持 Range + 文件够大 + 无断点时才用
        // YouTube 临时地址用单连接续传，避免并发分片遇到限流后再次请求。
        final boolean[] ytStop = YtParser.isDirectMedia(url) ? new boolean[1] : null;
        if(ytStop == null && (!part.exists() || part.length() == 0)){
            boolean seg = trySegmented(url, target, part, cb, ttSessionObj, ctx);
            if(seg) return true;
        }
        int maxAttempt = 6;
        for(int attempt = 1; attempt <= maxAttempt; attempt++){
            // 用户点了「暂停/删除」：立刻放弃，不要重试。
            // 否则 fetchOnce 返回 false 会被当成网络失败，又重试 6 次。
            if(CANCELED.contains(url)){
                Log.i(TAG, "IDL_ABORT_CANCELED attempt=" + attempt);
                if(cb != null) cb.onDone(false, null, "已暂停");
                return false;
            }
            boolean done = fetchOnce(url, target, part, cb, ttSessionObj, ctx, ytStop);
            if(done) return true;
            if(ytStop != null && (ytStop[0] || CANCELED.contains(url) || Thread.currentThread().isInterrupted())) return false;
            long kept = part.exists() ? part.length() : 0;
            Log.i(TAG, "IDL_RETRY attempt=" + attempt + "/" + maxAttempt + " keep=" + kept);
            if(cb != null && attempt < maxAttempt){
                try{ cb.onProgress(kept, -1); }catch(Throwable t){}
            }
            // 退避等待：网络刚断时立刻重连大概率还是失败
            if(attempt < maxAttempt){
                long wait = attempt <= 2 ? attempt * 1000L
                          : (attempt == 3 ? 3000L : (attempt == 4 ? 5000L : 8000L));
                try{ Thread.sleep(wait); }catch(InterruptedException t){ Thread.currentThread().interrupt(); return false; }
            }
        }
        // 服务器到期降级：B 站 / IG 中转下载失败 → 解 src/code 参数回退源站直连
        String fallback = ytStop == null ? extractFallbackDirect(url) : null;
        if(fallback != null && !fallback.equals(url)){
            Log.i(TAG, "IDL_FALLBACK_DIRECT " + fallback.substring(0, Math.min(80, fallback.length())));
            try{ if(part.exists()) part.delete(); }catch(Throwable t){}
            boolean done = fetchOnce(fallback, target, part, cb, ttSessionObj, ctx, null);
            if(done) return true;
        }
        // 注意：这里【不删】.part，留给「继续下载」用（下次同一个 URL 会接着下）
        Log.i(TAG, "IDL_GIVEUP keep.part=" + (part.exists() ? part.length() : 0));
        return false;
    }

    /** 分片数：默认 8，可在设置里改（KEY_SEG；0=自动，上限 64，设置弹窗档位对齐）。
     *  注意 prefs 文件名必须与 MainActivity.SP（"dyp_pref"）一致，否则设置写入永远读不到。 */
    public static int segCount(android.content.Context ctx){
        int n = 8;
        try{
            if(ctx != null){
                n = ctx.getSharedPreferences("dyp_pref", android.content.Context.MODE_PRIVATE)
                        .getInt("dl_segments", 8);
            }
        }catch(Throwable t){}
        if(n < 0) n = 0;   // 0=自动（按文件大小自适应）
        if(n > 64) n = 64;
        return n;
    }

    /**
     * 单文件分片多线程下载（Range: bytes=a-b）。
     * 成功返回 true 并已把 .part 改名成 target；不支持 Range / 太小 / 出错返回 false，
     * 由上层回退到原来的单线程续传逻辑。
     */
    /** 分片连接的 Referer（按平台给，未知回抖音） */
    private static String segReferer(String url){
        if(url == null) return "https://www.douyin.com/";
        if(url.indexOf("tiktok") >= 0 || url.indexOf("tiktokcdn") >= 0) return "https://www.tiktok.com/";
        if(KsParser.isKsUrl(url)) return "https://www.kuaishou.com/";
        if(MainActivity.isXDomain(url)) return "https://x.com/";
        if(url.indexOf("googlevideo.com") >= 0) return "https://www.youtube.com/";
        if(url.indexOf("bilibili.com") >= 0 || url.indexOf("bilivideo.com") >= 0) return "https://www.bilibili.com/";
        if(url.indexOf("instagram.com") >= 0 || url.indexOf("cdninstagram.com") >= 0) return "https://www.instagram.com/";
        if(url.indexOf("xiaohongshu.com") >= 0 || url.indexOf("xhscdn.com") >= 0
                || url.indexOf("xhslink") >= 0) return "https://www.xiaohongshu.com/";
        if(url.indexOf("mmbiz") >= 0 || url.indexOf("qpic.cn") >= 0 || url.indexOf("weixin") >= 0
                || url.indexOf("wx.qq.com") >= 0) return "https://mp.weixin.qq.com/";
        if(url.indexOf("weibo") >= 0) return "https://weibo.com/";
        if(url.indexOf("v.qq.com") >= 0 || url.indexOf("tc.qq.com") >= 0) return "https://v.qq.com/";
        if(url.indexOf("weishi") >= 0) return "https://weishi.qq.com/";
        if(url.indexOf("toutiao.com") >= 0 || url.indexOf("ixigua.com") >= 0) return "https://www.toutiao.com/";
        if(url.indexOf("haokan") >= 0 || url.indexOf("bdstatic.com") >= 0) return "https://haokan.baidu.com/";
        return "https://www.douyin.com/";
    }
    static boolean trySegmented(String url, File target, File part, Cb cb,
                                Object ttSessionObj, android.content.Context ctx){
        if(url == null) return false;
        final boolean isTt = ttSessionObj instanceof TtParser.Session && TtParser.isTtUrl(url);
        final boolean isBili = url.indexOf("bilivideo.com") >= 0 || url.indexOf("bilibili.com") >= 0;
        final boolean isApi = url.indexOf("/api/") >= 0;
        // 已经点了暂停/删除，不要再起分片
        if(CANCELED.contains(url)){
            Log.i(TAG, "IDL_SEG_SKIP_CANCELED");
            return false;
        }
        long total = -1;
        // 用 Range 探测总长（0-0 拿 Content-Range）
        HttpURLConnection probe = null;
        try{
            if(isTt){
                // TikTok：走带 Cookie/Referer 的专用连接（不带会话头 CDN 一律 403）
                probe = TtParser.openRange(ctx, url, (TtParser.Session) ttSessionObj, 0, 0);
            }else{
                probe = (HttpURLConnection) new URL(url).openConnection();
                probe.setRequestProperty("User-Agent", isBili ? BiliParser.UA_DESKTOP : MUA);
                probe.setRequestProperty("Referer", segReferer(url));
                if(isBili){
                    String ck = BiliParser.biliCookie();
                    if(ck.length() > 0) probe.setRequestProperty("Cookie", ck);
                }
                probe.setRequestProperty("Range", "bytes=0-0");
            }
            probe.setConnectTimeout(15000);
            probe.setReadTimeout(20000);
            int code = probe.getResponseCode();
            if(code != 206){
                Log.i(TAG, "IDL_SEG_NORANGE code=" + code);
                return false;
            }
            String cr = probe.getHeaderField("Content-Range");
            if(cr != null && cr.contains("/")){
                total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
            }
        }catch(Throwable t){
            Log.i(TAG, "IDL_SEG_PROBE_ERR " + t.getClass().getSimpleName());
            return false;
        }finally{
            try{ if(probe != null) probe.disconnect(); }catch(Throwable t){}
        }
        // 小于 4MB 不值得分片
        if(total <= 4L * 1024 * 1024){
            Log.i(TAG, "IDL_SEG_SKIP small total=" + total);
            return false;
        }
        // 分片数：设置 0=自动，按文件大小自适应（约 1MB 一段，封顶 256 段）
        int segs = segCount(ctx);
        if(segs == 0){
            segs = (int)(total / (1024L * 1024L));
            if(segs < 1) segs = 1;
            if(segs > 256) segs = 256;
            Log.i(TAG, "IDL_SEG_AUTO total=" + total + " segs=" + segs);
        }
        if(segs <= 1) return false;
        final long fTotal = total;
        final long segSize = (fTotal + segs - 1) / segs;
        Log.i(TAG, "IDL_SEG_START segs=" + segs + " total=" + fTotal + " segSize=" + segSize);

        // 预分配文件（避免各线程 seek 写越界）
        try{
            java.io.File segMark = new java.io.File(target.getAbsolutePath() + ".segpart");
            java.io.FileWriter fw = new java.io.FileWriter(segMark);
            fw.write("seg" + segs + " " + fTotal);
            fw.close();
        }catch(Throwable t){}
        try{
            java.io.RandomAccessFile raf = new java.io.RandomAccessFile(part, "rw");
            raf.setLength(fTotal);
            raf.close();
        }catch(Throwable t){
            Log.i(TAG, "IDL_SEG_PREALLOC_ERR " + t);
            return false;
        }

        final java.util.concurrent.atomic.AtomicLong downloaded =
                new java.util.concurrent.atomic.AtomicLong(0);
        final java.util.concurrent.atomic.AtomicBoolean failed =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final long[] lastTm = new long[]{ System.currentTimeMillis() };
        final long[] lastDone = new long[]{ 0 };

        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors.newFixedThreadPool(segs);
        java.util.List<java.util.concurrent.Future<Boolean>> futs =
                new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
        for(int i = 0; i < segs; i++){
            final long from = (long) i * segSize;
            long toEx = Math.min(fTotal, from + segSize);
            if(from >= toEx) continue;
            final long fFrom = from, fTo = toEx - 1;
            futs.add(pool.submit(new java.util.concurrent.Callable<Boolean>(){
                public Boolean call(){
                    java.io.RandomAccessFile raf = null;
                    HttpURLConnection c = null;
                    java.io.InputStream in = null;
                    try{
                        final boolean isTt2 = isTt;
                        final boolean isBili2 = isBili;
                        final boolean isApi2 = isApi;
                        final Object ttSes2 = ttSessionObj;
                        final android.content.Context ctx2 = ctx;
                        if(isTt2){
                            // TikTok 分段：专用连接带 Cookie/Referer（不带会话头 CDN 一律 403）
                            c = TtParser.openRange(ctx2, url, (TtParser.Session) ttSes2, fFrom, fTo);
                        }else{
                            c = (HttpURLConnection) new URL(url).openConnection();
                            c.setRequestProperty("User-Agent", isBili2 ? BiliParser.UA_DESKTOP : MUA);
                            c.setRequestProperty("Range", "bytes=" + fFrom + "-" + fTo);
                            c.setConnectTimeout(20000);
                            c.setReadTimeout(120000);
                            c.setRequestProperty("Referer", segReferer(url));
if(isBili2){
                                 String ck = BiliParser.biliCookie();
                                 if(ck.length() > 0) c.setRequestProperty("Cookie", ck);
                             }
                             if(isApi2){
                             }
                        }
                        int code = c.getResponseCode();
                        if(code != 206 && code != 200){
                            Log.i(TAG, "IDL_SEG_HTTP " + code + " [" + fFrom + "-" + fTo + "]");
                            failed.set(true);
                            return false;
                        }
                        in = c.getInputStream();
                        raf = new java.io.RandomAccessFile(part, "rw");
                        raf.seek(fFrom);
                        byte[] buf = new byte[64 * 1024];
                        long left = fTo - fFrom + 1;
                        int r;
                        while(left > 0 && (r = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0){
                            // 用户点了暂停/删除：全线停止写入
                            if(CANCELED.contains(url)){
                                Log.i(TAG, "IDL_SEG_CANCELED [" + fFrom + "-" + fTo + "]");
                                failed.set(true);
                                return false;
                            }
                            raf.write(buf, 0, r);
                            left -= r;
                            downloaded.addAndGet(r);
                            if(cb != null){
                                long d0 = downloaded.get();
                                long now = System.currentTimeMillis();
                                if(now - lastTm[0] >= 500){
                                    lastTm[0] = now;
                                    lastDone[0] = d0;
                                }
                                try{ cb.onProgress(d0, fTotal); }catch(Throwable t){}
                            }
                            if(failed.get()) break;
                        }
                        return true;
                    }catch(Throwable t){
                        Log.i(TAG, "IDL_SEG_PART_ERR [" + fFrom + "-" + fTo + "] " + t.getClass().getSimpleName());
                        failed.set(true);
                        return false;
                    }finally{
                        try{ if(in != null) in.close(); }catch(Throwable t){}
                        try{ if(raf != null) raf.close(); }catch(Throwable t){}
                        try{ if(c != null) c.disconnect(); }catch(Throwable t){}
                    }
                }
            }));
        }
        boolean allOk = true;
        for(java.util.concurrent.Future<Boolean> f : futs){
            try{
                if(!f.get()) allOk = false;
            }catch(Throwable t){ allOk = false; }
        }
        pool.shutdownNow();
        if(!allOk || failed.get()){
            Log.i(TAG, "IDL_SEG_FAIL keep=" + (part.exists() ? part.length() : 0));
            // 失败：分片布局不完整，直接整体删掉让上层单线程重下
            try{ part.delete(); }catch(Throwable t){}
            try{ new java.io.File(target.getAbsolutePath() + ".segpart").delete(); }catch(Throwable t){}
            return false;
        }
        // 成功：.part -> target
        try{
            if(target.exists()) target.delete();
            if(!part.renameTo(target)){
                // rename 失败就流式复制
                java.io.FileInputStream fi = new java.io.FileInputStream(part);
                java.io.FileOutputStream fo = new java.io.FileOutputStream(target);
                byte[] b = new byte[64 * 1024];
                int r;
                while((r = fi.read(b)) > 0) fo.write(b, 0, r);
                fi.close(); fo.close();
                part.delete();
            }
            try{ new java.io.File(target.getAbsolutePath() + ".segpart").delete(); }catch(Throwable t){}
            Log.i(TAG, "IDL_SEG_OK " + target.getName() + " size=" + target.length());
            if(cb != null) cb.onDone(true, target, "分片下载完成");
            return true;
        }catch(Throwable t){
            Log.i(TAG, "IDL_SEG_RENAME_ERR " + t);
            return false;
        }
    }

    /** 旧版中转 URL → 源站直链（兼容旧下载任务）（/api/bili/dl?src=xxx → 解 xxx；/api/ins/dl → IG /media/ 端点） */
    static String extractFallbackDirect(String url){
        try{
            if(url == null) return null;
            if(url.indexOf("/api/bili/dl") >= 0 && url.indexOf("src=") > 0){
                int i = url.indexOf("src=") + 4;
                int j = url.indexOf('&', i);
                String enc = j > 0 ? url.substring(i, j) : url.substring(i);
                return java.net.URLDecoder.decode(enc, "UTF-8");
            }
            // IG：/api/ins/dl?code=xxx&kind=p&size=l → https://www.instagram.com/p/xxx/media/?size=l
            if(url.indexOf("/api/ins/dl") >= 0 && url.indexOf("code=") > 0){
                int i = url.indexOf("code=") + 5;
                int j = url.indexOf('&', i);
                String code = j > 0 ? url.substring(i, j) : url.substring(i);
                String size = "l";
                int si = url.indexOf("size=");
                if(si > 0){
                    int sj = url.indexOf('&', si);
                    size = (sj > 0 ? url.substring(si + 5, sj) : url.substring(si + 5));
                }
                return "https://www.instagram.com/p/" + code + "/media/?size=" + size;
            }
        }catch(Throwable t){}
        return null;
    }

    private static boolean fetchOnce(String url, File target, File part, Cb cb,
                                     Object ttSessionObj, android.content.Context ctx, boolean[] ytStop){
        // 抖音 playwm（带水印接口）已大量废弃，直接 403。
        // 换成 play 接口再试；真正的无水印直链应该在解析阶段就取 play_addr.url_list[0]。
        if(ytStop == null && url != null && url.indexOf("/aweme/v1/playwm/") > 0){
            String fixed = url.replace("/aweme/v1/playwm/", "/aweme/v1/play/");
            Log.i(TAG, "IDL_FIX_PLAYXM -> " + fixed.substring(0, Math.min(90, fixed.length())));
            url = fixed;
        }
        // 注意：这里【绝对不能】CANCELED.remove(url)。
        //
        // fetch() 是 6 次重试循环，每次都调 fetchOnce。如果这里清标记，
        // 用户点「暂停」写的取消标记会在下一次重试时被抹掉，
        // 表现就是「点了暂停没反应，照样下完」。
        // 清标记只在真正重新入队时做（MainActivity.enqueueDownload 里 clearCancel）。
        HttpURLConnection c = null;
        InputStream in = null;
        BufferedOutputStream out = null;
        boolean ok = false;
        String msg = "";
        long resumeFrom = 0;
        if(part.exists()) resumeFrom = part.length();
        try{
            if(target.getParentFile() != null && !target.getParentFile().exists()){
                target.getParentFile().mkdirs();
            }

            boolean tt = ttSessionObj instanceof TtParser.Session
                      && TtParser.isTtUrl(url);
            if(ytStop != null){
                c = MainActivity.openConn(ctx, url);
                YtMediaCheck.configure(c);
                c.setConnectTimeout(20000);
                c.setReadTimeout(90000);
                if(resumeFrom > 0) c.setRequestProperty("Range", "bytes=" + resumeFrom + "-");
            }else if(tt){
                // TikTok：交给 TtParser 做分流（内部已处理 cookie 和代理切换）
                c = TtParser.openDownload(ctx, url, (TtParser.Session) ttSessionObj);
                if(c == null){
                    msg = "TikTok CDN 拒绝（代理/直连都不通）";
                    Log.i(TAG, "IDL_TT_FAIL " + url);
                    if(cb != null) cb.onDone(false, null, msg);
                    return false;
                }
            } else {
                // 普通下载：直连（用户自己的代理/TUN 由系统接管）
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                boolean isBili = url.indexOf("bilivideo.com") >= 0 || url.indexOf("bilibili.com") >= 0;
                c.setRequestProperty("User-Agent", isBili ? BiliParser.UA_DESKTOP : MUA);
                String ref = "https://www.douyin.com/";
                if(url.indexOf("tiktok") >= 0 || url.indexOf("tiktokcdn") >= 0) ref = "https://www.tiktok.com/";
                else if(KsParser.isKsUrl(url)) ref = "https://www.kuaishou.com/";
                else if(MainActivity.isXDomain(url)) ref = "https://x.com/";
                else if(url.indexOf("googlevideo.com") >= 0) ref = "https://www.youtube.com/";
                else if(isBili) ref = "https://www.bilibili.com/";
                else if(url.indexOf("instagram") >= 0) ref = "https://www.instagram.com/";
                else if(url.indexOf("xiaohongshu.com") >= 0 || url.indexOf("xhscdn.com") >= 0
                        || url.indexOf("xhslink") >= 0) ref = "https://www.xiaohongshu.com/";
                else if(url.indexOf("mmbiz") >= 0 || url.indexOf("qpic.cn") >= 0 || url.indexOf("weixin") >= 0
                        || url.indexOf("wx.qq.com") >= 0) ref = "https://mp.weixin.qq.com/";
                c.setRequestProperty("Referer", ref);
                if(isBili){
                    String ck = BiliParser.biliCookie();
                    if(ck.length() > 0) c.setRequestProperty("Cookie", ck);
                }
                if(resumeFrom > 0) c.setRequestProperty("Range", "bytes=" + resumeFrom + "-");
                c.setConnectTimeout(20000);
                c.setReadTimeout(90000);
                c.connect();
            }

            int code = c.getResponseCode();
            // 206 = 续传成功；200 = 服务器忽略 Range，从头下
            if(code != 200 && code != 206){
                Log.i(TAG, "IDL_HTTP " + code + " " + logAddress(url));
                msg = "HTTP " + code;
                if(ytStop != null && code >= 300 && code < 500){
                    ytStop[0] = true;
                    if(cb != null) cb.onDone(false,null,msg + (code==429 ? "，请稍后重试" : "，请重新解析视频"));
                    return false;
                }
                String why;
                if(code == 403) why = "直链被 CDN 拒绝（通常是直链过期或需要代理）";
                else if(code == 404) why = "文件不存在（直链已过期，需要重新解析）";
                else if(code >= 500) why = "对方服务器出错";
                else why = "服务器返回了非预期的状态码";
                DiagLog.e(DiagLog.M_DOWNLOAD, "下载失败 | HTTP " + code + " | " + why
                    + "\n  目标地址: " + logAddress(url)
                    + "\n  保存路径: " + target.getAbsolutePath()
                    + "\n  续传起点: " + resumeFrom
                    + "\n  建议: 重新解析一次再试；若反复出现请把这段日志发给我们",
                    new java.io.IOException("HTTP " + code));
                if(cb != null) cb.onDone(false, null, msg);
                return false;
            }
            if(code == 200 && resumeFrom > 0){
                // 服务器不支持续传，从头来
                resumeFrom = 0;
                try{ if(part.exists()) part.delete(); }catch(Throwable t){}
            }

            // 兜底：服务端回 HTML 说明这是反爬验证页，不是媒体文件。
            // 不拦的话会把网页存成 .mp4，相册显示 00:00（批量下载踩过这个坑）。
            String ctype = "";
            try{ ctype = c.getContentType(); }catch(Throwable t){}
            if(ctype != null){
                String lc = ctype.toLowerCase();
                // 音频也算「不是媒体」——这里要的是视频。
                // 抖音部分作品的 play_addr 会指向 music 轨，
                // 存成 .mp4 后相册能播但只有声音（用户实测 4 条里 3 条）。
                boolean isAudio = lc.indexOf("audio/") >= 0
                        || lc.indexOf("application/ogg") >= 0
                        || lc.indexOf("mpeg") >= 0 && lc.indexOf("audio") >= 0;
                // 但如果目标文件本身就是音频（BGM / 转 MP3 / 快手 m4a 音轨），
                // 音频才是对的，不能拦 —— 否则 BGM 按钮点了永远下不下来。
                String tname = target == null ? "" : target.getName().toLowerCase();
                boolean wantAudio = tname.endsWith(".mp3") || tname.endsWith(".m4a")
                        || tname.endsWith(".aac") || tname.endsWith(".ogg")
                        || tname.endsWith(".opus") || tname.endsWith(".flac")
                        || tname.endsWith(".wav") || tname.endsWith(".audio")
                        || (ytStop!=null && tname.endsWith(".webm"));
                if(isAudio && !wantAudio){
                    Log.i(TAG, "IDL_AUDIO_NOT_VIDEO ctype=" + ctype + " url=" + logAddress(url));
                    try{ c.disconnect(); }catch(Throwable t){}
                    try{ if(part.exists()) part.delete(); }catch(Throwable t){}
                    return false;
                }
                if(lc.indexOf("text/html") >= 0 || lc.indexOf("application/json") >= 0){
                    Log.i(TAG, "IDL_NOT_MEDIA ctype=" + ctype + " url=" + logAddress(url));
                    try{ if(part.exists()) part.delete(); }catch(Throwable t){}
                    msg = "对方返回的是网页/JSON，不是媒体文件（直链可能已失效）";
                    if(cb != null) cb.onDone(false, null, msg);
                    return false;
                }
            }
            long total = -1;
            try{ total = c.getContentLength(); }catch(Throwable t){}
            if(total <= 0){
                String cr = c.getHeaderField("Content-Range");
                if(cr != null && cr.contains("/")){
                    try{ total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }catch(Throwable t){}
                }
            }

            if(ytStop != null){
                total = YtMediaCheck.downloadSize(code,resumeFrom,c.getHeaderField("Content-Range"),c.getHeaderField("Content-Length"));
                if(total == -2){
                    ytStop[0] = true;
                    if(cb != null) cb.onDone(false,null,"下载区间或长度不匹配，请重新解析");
                    return false;
                }
            }
            in = c.getInputStream();
            // 写 .part：有断点就追加，否则覆盖
            try{
                out = new BufferedOutputStream(new FileOutputStream(part, resumeFrom > 0), 64 * 1024);
            }catch(Throwable fe){
                String reason = String.valueOf(fe);
                String hint;
                if(reason.indexOf("EACCES") >= 0 || reason.indexOf("Permission denied") >= 0){
                    hint = "没有存储权限。请到 系统设置 → 应用 → DY解析器 → 权限 → 存储 里打开";
                }else if(reason.indexOf("ENOSPC") >= 0 || reason.indexOf("No space") >= 0){
                    hint = "手机存储空间不足，清理后再试";
                }else if(reason.indexOf("EROFS") >= 0 || reason.indexOf("Read-only") >= 0){
                    hint = "目标目录是只读的，换一个下载目录试试";
                }else{
                    hint = "目录创建失败或系统拒绝写入";
                }
                DiagLog.e(DiagLog.M_DOWNLOAD, "下载失败 | 无法创建文件 | " + hint
                    + "\n  保存路径: " + part.getAbsolutePath()
                    + "\n  上级目录: " + (part.getParentFile() != null ? part.getParentFile().getAbsolutePath() : "?")
                    + "\n  目录是否存在: " + (part.getParentFile() != null && part.getParentFile().exists())
                    + "\n  目录可写: " + (part.getParentFile() != null && part.getParentFile().canWrite()), fe);
                msg = "无法写入文件：" + hint;
                if(cb != null) cb.onDone(false, null, msg);
                return false;
            }

            if(cb != null) cb.onStart(total > 0 ? total : -1);

            byte[] buf = new byte[64 * 1024];
            int n; long got = resumeFrom; long last = resumeFrom;
            while((n = in.read(buf)) > 0){
                // 用户点了删除：立刻停止，不再写盘
                if(CANCELED.contains(url)){
                    Log.i(TAG, "IDL_CANCELED at " + got);
                    msg = "已取消";
                    ok = false;
                    try{ part.delete(); }catch(Throwable t){}
                    if(cb != null) cb.onDone(false, null, msg);
                    return false;
                }
                out.write(buf, 0, n);
                got += n;
                if(cb != null && (got - last > 128 * 1024)){
                    last = got;
                    cb.onProgress(got, total > 0 ? total : -1);
                }
            }
            out.flush();
            out.close(); out = null;
            in.close(); in = null;

            if(ytStop != null){
                if(got <= resumeFrom || (total > 0 && total != got) || part.length() != got){
                    if(cb != null) cb.onDone(false,null,"媒体文件未下载完整");
                    return false;
                }
                if(CANCELED.contains(url) || target.exists() || !part.renameTo(target) || target.length() != got){
                    ytStop[0] = true;
                    if(cb != null) cb.onDone(false,null,"未能保存媒体文件");
                    return false;
                }
                if(cb != null){ cb.onProgress(got,got); cb.onDone(true,target,"媒体接收完成"); }
                return true;
            }
            ok = got > 0;
            if(cb != null) cb.onProgress(got, total > 0 ? total : got);
            Log.i(TAG, "IDL ok " + got + "/" + total + " -> " + target.getName());
            // 完成：.part 改名成正式文件
            try{
                if(target.exists()) target.delete();
                if(part.renameTo(target)){ part.delete(); }
            }catch(Throwable t){
                Log.i(TAG, "IDL_RENAME_ERR " + t);
            }

        }catch(Throwable t){
            if(YtParser.isDirectMedia(url)){
                Log.i(TAG, "IDL_YT_ERR " + t.getClass().getSimpleName());
                if(cb != null) cb.onDone(false, null, "视频读取失败，请重新解析");
                return false;
            }
            Log.i(TAG, "IDL_ERR " + t);
            msg = "" + t;
            String reason = String.valueOf(t);
            String hint;
            if(reason.indexOf("EACCES") >= 0 || reason.indexOf("Permission denied") >= 0){
                hint = "没有存储权限 → 系统设置 → 应用 → DY解析器 → 权限 → 存储 打开";
            }else if(reason.indexOf("ENOSPC") >= 0){
                hint = "存储空间不足";
            }else if(reason.indexOf("UnknownHost") >= 0 || reason.indexOf("Unable to resolve") >= 0){
                hint = "域名解析失败（网络不通或需要代理）";
            }else if(reason.indexOf("SocketTimeout") >= 0 || reason.indexOf("timeout") >= 0){
                hint = "连接超时（网络慢或服务器无响应）";
            }else if(reason.indexOf("SSL") >= 0 || reason.indexOf("Cert") >= 0){
                hint = "TLS/证书校验失败";
            }else if(reason.indexOf("closed") >= 0 || reason.indexOf("reset") >= 0){
                hint = "连接被中途断开";
            }else{
                hint = "未归类的异常，请看下方堆栈";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("下载失败 | ").append(hint)
              .append("\n  保存路径: ").append(target.getAbsolutePath())
              .append("\n  目标地址: ").append(logAddress(url))
              .append("\n  已下载字节: ").append(resumeFrom);
            DiagLog.e(DiagLog.M_DOWNLOAD, sb.toString(), t);
            // 保留 .part：下次重试带 Range 续传，不再从头下
            ok = false;
        }finally{
            try{ if(out != null) out.close(); }catch(Throwable t){}
            try{ if(in != null) in.close(); }catch(Throwable t){}
            try{ if(c != null) c.disconnect(); }catch(Throwable t){}
        }

        if(cb != null) cb.onDone(ok, ok ? target : null, msg);
        return ok;
    }

    /** 探测 URL 是否可下载（HEAD 或 Range 请求，只看状态码，不拉全量）。
     *  用于更新镜像优选：镜像站很多，逐个 HEAD 一下挑可用的。 */
    public static boolean headOk(String url){
        java.net.HttpURLConnection uc = null;
        try{
            uc = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            uc.setRequestMethod("HEAD");
            uc.setInstanceFollowRedirects(true);
            uc.setConnectTimeout(6000);
            uc.setReadTimeout(8000);
            uc.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) DYParse");
            int code = uc.getResponseCode();
            // getContentLengthLong 是 API 24+，低版本用 getContentLength
            long len;
            if(android.os.Build.VERSION.SDK_INT >= 24){
                len = uc.getContentLengthLong();
            }else{
                len = uc.getContentLength();
            }
            return code >= 200 && code < 400 && (len <= 0 || len > 100000);
        }catch(Throwable t){
            return false;
        }finally{
            try{ if(uc != null) uc.disconnect(); }catch(Throwable t){}
        }
    }

    /** 探测远端文件总字节数（HEAD + Range 兜底）。失败返回 -1。
     *  用途：4K 原片体积可达 1~2GB，下载前先让用户知道有多大再决定画质。 */
    public static long probeSize(String url){
        long n = probeSizeOnce(url, "HEAD");
        if(n > 0) return n;
        return probeSizeOnce(url, "GET");
    }

    static long probeSizeOnce(String url, String method){
        java.net.HttpURLConnection uc = null;
        try{
            uc = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            uc.setRequestMethod(method);
            uc.setInstanceFollowRedirects(true);
            uc.setConnectTimeout(8000);
            uc.setReadTimeout(12000);
            uc.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
            uc.setRequestProperty("Referer", "https://www.douyin.com/");
            // GET 探测时只要头几个字节，别把整个文件拉下来
            if(!"HEAD".equals(method)) uc.setRequestProperty("Range", "bytes=0-1");
            int code = uc.getResponseCode();
            if(code < 200 || code >= 400) return -1;
            long len;
            if(android.os.Build.VERSION.SDK_INT >= 24){
                len = uc.getContentLengthLong();
            }else{
                len = uc.getContentLength();
            }
            // 206 时 Content-Length 是分段长度，真实总长在 Content-Range 里
            String cr = uc.getHeaderField("Content-Range");
            if(cr != null){
                int slash = cr.lastIndexOf('/');
                if(slash > 0){
                    try{
                        long total = Long.parseLong(cr.substring(slash + 1).trim());
                        if(total > 0) return total;
                    }catch(Throwable t){}
                }
            }
            return len > 0 ? len : -1;
        }catch(Throwable t){
            return -1;
        }finally{
            try{ if(uc != null) uc.disconnect(); }catch(Throwable t){}
        }
    }

    /**
     * 原画地址探测专用：GET + Range: bytes=0-0 读 Content-Range。
     * 抖音的 /aweme/v1/play/ 先回 302，跟随跳转后 CDN 才给 206 + Content-Range，
     * 用 HEAD 走这条路很多 CDN 节点不回 Content-Range（只给 Content-Length，且是分段长度）。
     * 参考 JoeanAmier/TikTokDownloader 的 __request_video_size，它就是 GET + Range。
     */
    public static long probeSizeRange(String url){
        java.net.HttpURLConnection uc = null;
        try{
            uc = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            uc.setRequestMethod("GET");
            uc.setInstanceFollowRedirects(true);
            uc.setConnectTimeout(8000);
            uc.setReadTimeout(12000);
            uc.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36");
            uc.setRequestProperty("Referer", "https://www.douyin.com/");
            uc.setRequestProperty("Range", "bytes=0-0");
            int code = uc.getResponseCode();
            Log.i("DYP", "PROBE_RANGE code=" + code);
            if(code < 200 || code >= 400) return -1;
            String cr = uc.getHeaderField("Content-Range");
            Log.i("DYP", "PROBE_RANGE cr=" + cr);
            if(cr != null){
                int slash = cr.lastIndexOf('/');
                if(slash > 0){
                    try{
                        long total = Long.parseLong(cr.substring(slash + 1).trim());
                        if(total > 0) return total;
                    }catch(Throwable t){}
                }
            }
            long len;
            if(android.os.Build.VERSION.SDK_INT >= 24) len = uc.getContentLengthLong();
            else len = uc.getContentLength();
            return len > 0 ? len : -1;
        }catch(Throwable t){
            Log.i("DYP", "PROBE_RANGE_ERR " + (YtParser.isDirectMedia(url) ? t.getClass().getSimpleName() : t));
            return -1;
        }finally{
            try{ if(uc != null) uc.disconnect(); }catch(Throwable t){}
        }
    }

    /** 断点文件用：只取长度，用于显示 */
    public static String sizeText(long b){
        if(b < 1024) return b + "B";
        if(b < 1024L * 1024) return String.format(java.util.Locale.US, "%.0fKB", b / 1024.0);
        return String.format(java.util.Locale.US, "%.1fMB", b / 1048576.0);
    }

    /** 清理残留 .part 文件（下载队列结束或 App 启动时调用） */
    public static void cleanPartFiles(File dir){
        if(dir == null || !dir.isDirectory()) return;
        try{
            File[] fs = dir.listFiles();
            if(fs == null) return;
            for(File f : fs){
                if(f.isDirectory()) cleanPartFiles(f);
                else if(f.getName().endsWith(".part")) f.delete();
            }
        }catch(Throwable t){}
    }
}