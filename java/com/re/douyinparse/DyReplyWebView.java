package com.re.douyinparse;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 抖音评论子回复 · 离屏真浏览器通道（v10）。
 *
 * v9 实测两处新证据：
 *   1) 「诊断未回（JS 桥可能单向）」——找到真 bug：sResults 是 HashMap，
 *      PING/DIAG/M/R 四路回调共用同一 reqId，后到覆盖先到，DIAG/M 丢失。
 *      v10 改为 List 队列（takeFirst 全收，不覆盖）。
 *   2) HttpCanary 未 root 抓不到 HTTPS——v10 在 WebViewClient.shouldInterceptRequest
 *      里做网络层观察：抓页面自己发出的请求 URL（真实浏览器请求的完整形态，
 *      含真实 msToken/参数），存入 sSeenUrls 供诊断拼装，并对我们的目标请求
 *      捕获响应码/长度，实现「网络层真相」与「JS 层回调」双重观测。
 *
 * 其余机制同 v9：Java 侧 CookieManager 提取 httpOnly msToken/ttwid 注入 JS、
 * attach 主窗口（1x1 屏外）、frontierSign(完整URL) 双模式、FETCH_SEQ 串行。
 */
public class DyReplyWebView {

    public interface ReplyCb {
        /** json=原始响应体（成功）；失败 json=null、err=原因 */
        void onDone(String json, String err);
    }

    /** 具名 public 桥类：JS 侧 window.dypBridge.onResult(...) */
    public static class JsBridge {
        @JavascriptInterface
        public void onResult(String reqId, String status, String body) {
            if(reqId == null) return;
            synchronized(LOCK){
                sEvents.add(new String[]{ reqId,
                    status == null ? "ERR" : status,
                    body == null ? "" : body});
                LOCK.notifyAll();
            }
        }
    }

    private static final Object LOCK = new Object();
    /** fetch 全局串行锁：预取线程与用户点击线程并发时排队执行 */
    private static final Object FETCH_SEQ = new Object();
    private static WebView sWv;
    /** 主线程 Handler：所有 WebView 方法经它调度 */
    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static volatile boolean sInited = false;
    private static volatile boolean sWvReady = false;
    private static volatile boolean sLoaded = false;
    private static volatile String sLoadedAid = null;
    /** v10：事件队列（不再覆盖），元素 [reqId, tag, body] */
    private static final java.util.ArrayList<String[]> sEvents =
            new java.util.ArrayList<String[]>();
    /** v10：网络层观察——页面发出的请求 URL 尾段（最近 40 条） */
    static final java.util.ArrayList<String> sSeenUrls =
            new java.util.ArrayList<String>();
    /** v10：网络层观察——目标 reply 请求的响应码/长度（页面 hook 发出的那笔也能看到） */
    static volatile String sNetReplyNote = "";
    private static volatile String sLastErr = "";

    // ==================== 对外入口 ====================

    public static void fetch(Context ctx, String awemeId, String cid, long cursor,
                             int count, long timeoutMs, final ReplyCb cb){
        final String aid = awemeId == null ? "" : awemeId.trim();
        final String ccid = cid == null ? "" : cid.trim();
        if(aid.length() == 0 || ccid.length() == 0){
            postMain(cb, null, "缺少作品 ID 或评论 ID");
            return;
        }
        final long cur = Math.max(0, cursor);
        final int cnt = count <= 0 ? 20 : (count > 50 ? 50 : count);
        final String reqId = "r" + System.nanoTime();
        final long deadline = System.currentTimeMillis() + timeoutMs;
        final long t0 = System.currentTimeMillis();
        final Context app = ctx.getApplicationContext();

        new Thread(new Runnable(){ public void run(){
            String body = null;
            try{
                synchronized(FETCH_SEQ){
                    body = doFetch(app, aid, ccid, cur, cnt, reqId, deadline, t0);
                }
                final String fb = body;
                postMain(cb, fb, fb == null
                    ? (sLastErr.length() > 0 ? sLastErr : "通道失败")
                    : null);
            }catch(Throwable t){
                android.util.Log.i("DYP", "DYRPL_WV_ERR " + t);
                postMain(cb, null, "通道异常 " + t.getClass().getSimpleName());
            }
        }}, "dy-reply-fetch").start();
    }

    // ==================== 实际执行 ====================

    static String doFetch(Context app, String aid, String ccid, long cur, int cnt,
                          String reqId, long deadline, long t0){
        sLastErr = "";
        synchronized(LOCK){ sEvents.clear(); sNetReplyNote = ""; }
        try{
            ensureWebView(app);
            synchronized(LOCK){
                if(!sWvReady || sWv == null){
                    sLastErr = "WebView 创建失败";
                    return null;
                }
                if(!sLoaded || !aid.equals(sLoadedAid)){
                    sLoaded = false;
                    sLoadedAid = aid;
                    final String fAid = aid;
                    sMain.post(new Runnable(){ public void run(){
                        try{ sWv.loadUrl("https://www.douyin.com/video/" + fAid); }
                        catch(Throwable t){}
                    }});
                    while(!sLoaded && System.currentTimeMillis() < deadline){
                        LOCK.wait(500);
                    }
                    if(!sLoaded){
                        android.util.Log.i("DYP", "DYRPL_WV page load timeout "
                            + (System.currentTimeMillis() - t0) + "ms");
                        sLastErr = "页面加载超时";
                        return null;
                    }
                }
            }
            android.util.Log.i("DYP", "DYRPL_WV page ready "
                + (System.currentTimeMillis() - t0) + "ms");

            // httpOnly cookie 由 Java 提取（document.cookie 读不到）
            String ckAll = "";
            try{
                ckAll = android.webkit.CookieManager.getInstance()
                        .getCookie("https://www.douyin.com/");
            }catch(Throwable t){}
            if(ckAll == null) ckAll = "";
            final String msToken = extractCk(ckAll, "msToken");
            final String ttwid = extractCk(ckAll, "ttwid");
            android.util.Log.i("DYP", "DYRPL_WV ck msTokenLen=" + msToken.length()
                + " ttwidLen=" + ttwid.length());

            final String js = buildJs(aid, ccid, cur, cnt, reqId, msToken, ttwid);
            sMain.post(new Runnable(){ public void run(){
                try{ sWv.evaluateJavascript(js, null); }catch(Throwable t){}
            }});

            // ---- 消费事件队列（PING/DIAG/M/R 全收不覆盖）----
            String diag = "", mNote = "", rNote = "";
            boolean ping = false;
            synchronized(LOCK){
                while(System.currentTimeMillis() < deadline){
                    // 取出本请求的所有事件
                    while(!sEvents.isEmpty()){
                        String[] ev = sEvents.remove(0);
                        if(ev == null || !reqId.equals(ev[0])) continue;
                        String tag = ev[1], val = ev[2];
                        if("PING".equals(tag)){ ping = true; continue; }
                        if("DIAG".equals(tag)){ diag = val; continue; }
                        boolean looksData = val.indexOf("status_code") >= 0
                            || val.indexOf("\"comments\"") >= 0;
                        if(looksData){
                            android.util.Log.i("DYP", "DYRPL_WV done tag=" + tag
                                + " " + (System.currentTimeMillis() - t0) + "ms len="
                                + val.length());
                            return val;
                        }
                        if("M".equals(tag) && mNote.length() == 0) mNote = clip(val);
                        else if("R".equals(tag) && rNote.length() == 0) rNote = clip(val);
                    }
                    // 网络层看到页面 hook 发出的 reply 且有响应 → 说明 JS 层断了，直接判
                    if(sNetReplyNote.length() > 0){
                        sLastErr = "网络层观测到 reply 响应 " + sNetReplyNote
                            + "，但 JS 回调未达（fetch 被 hook 后 text() 断裂）";
                        return null;
                    }
                    try{ LOCK.wait(400); }catch(Throwable t){}
                }
            }
            // 超时：拼诊断报告
            StringBuilder sb = new StringBuilder();
            sb.append("fetch 45s 未回");
            if(!ping) sb.append("｜桥单向(PING未回)");
            if(diag.length() > 0) sb.append("｜诊断:").append(diag);
            else sb.append("｜诊断未回");
            if(mNote.length() > 0) sb.append("｜M=").append(mNote);
            if(rNote.length() > 0) sb.append("｜R=").append(rNote);
            // 网络层对照：页面自己发出的真实请求 URL（脱敏：只留参数名）
            synchronized(LOCK){
                if(!sSeenUrls.isEmpty()){
                    StringBuilder ub = new StringBuilder();
                    for(int i = 0; i < sSeenUrls.size() && i < 8; i++){
                        if(i > 0) ub.append(" || ");
                        ub.append(sSeenUrls.get(i));
                    }
                    sb.append("｜页面原生请求:").append(ub);
                }
            }
            sLastErr = sb.toString();
            android.util.Log.i("DYP", "DYRPL_WV timeout diag=" + sLastErr);
            return null;
        }catch(Throwable t){
            sLastErr = "通道异常 " + t.getClass().getSimpleName();
            return null;
        }
    }

    static String clip(String s){
        s = s == null ? "" : s;
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    /** 最近一次 doFetch 的失败原因 */
    public static String lastErr(){ return sLastErr; }

    // ==================== WebView 构建（全部在主线程） ====================

    static void ensureWebView(final Context app){
        synchronized(LOCK){
            if(sInited && sWvReady) return;
            sInited = true;
            final CountDownLatch cdl = new CountDownLatch(1);
            sMain.post(new Runnable(){ public void run(){
                try{
                    sWv = createWv(app);
                    sWvReady = true;
                }catch(Throwable t){
                    android.util.Log.i("DYP", "DYRPL_WV_CREATE_ERR " + t);
                    sWv = null;
                    sWvReady = false;
                }
                finally{ cdl.countDown(); }
            }});
            try{ cdl.await(10, TimeUnit.SECONDS); }catch(Throwable t){}
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    static WebView createWv(Context app){
        WebView wv = new WebView(app);
        WebSettings st = wv.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setLoadsImagesAutomatically(false);
        st.setBlockNetworkImage(true);
        st.setJavaScriptCanOpenWindowsAutomatically(false);
        st.setSupportMultipleWindows(false);
        st.setUserAgentString(DyDetail.UA);
        try{
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(wv, true);
        }catch(Throwable t){}
        wv.setWebViewClient(new WebViewClient(){
            @Override public void onPageFinished(WebView v, String url){
                synchronized(LOCK){
                    sLoaded = true;
                    LOCK.notifyAll();
                }
            }
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v,
                                                              WebResourceRequest req){
                // 网络层观察：记录页面自己发出的 douyin API 请求（真实浏览器形态）
                try{
                    String u = req == null ? "" : req.getUrl().toString();
                    if(u.contains("douyin.com/aweme/")){
                        String tail = u;
                        int q = tail.indexOf('?');
                        if(q >= 0){
                            String path = tail.substring(0, q);
                            String qs = tail.substring(q + 1);
                            // 参数名清单 + 长度（不回传值，防敏感信息过长）
                            StringBuilder pb = new StringBuilder();
                            String[] parts = qs.split("&");
                            for(int i = 0; i < parts.length && i < 30; i++){
                                String p = parts[i];
                                int e = p.indexOf('=');
                                if(e > 0){
                                    if(pb.length() > 0) pb.append(',');
                                    pb.append(p.substring(0, e)).append('(')
                                      .append(p.length() - e - 1).append(')');
                                }
                            }
                            tail = path + "?" + pb;
                        }
                        synchronized(LOCK){
                            sSeenUrls.add(0, clip(tail));
                            while(sSeenUrls.size() > 40) sSeenUrls.remove(sSeenUrls.size() - 1);
                            if(tail.contains("comment/list/reply")){
                                sNetReplyNote = "seen(页面原生)";
                            }
                        }
                    }
                }catch(Throwable t){}
                return null;   // 不拦截，放行
            }
        });
        wv.setWebChromeClient(new WebChromeClient());
        wv.addJavascriptInterface(new JsBridge(), "dypBridge");
        // attach 到前台 Activity 窗口（visibilityState=visible，用户无感）
        try{
            attachToForeground(wv);
        }catch(Throwable t){
            android.util.Log.i("DYP", "DYRPL_WV_ATTACH_ERR " + t);
        }
        return wv;
    }

    /** 把 WebView 挂到当前前台 Activity 的 WindowManager 上（1x1 屏幕外） */
    static void attachToForeground(WebView wv){
        android.app.Activity act = findForegroundActivity();
        if(act == null || act.isFinishing()){
            android.util.Log.i("DYP", "DYRPL_WV_ATTACH no-activity");
            return;
        }
        android.view.WindowManager wm = act.getWindowManager();
        if(wm == null) return;
        android.view.WindowManager.LayoutParams lp =
                new android.view.WindowManager.LayoutParams();
        lp.type = android.view.WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG;
        lp.width = 1;
        lp.height = 1;
        lp.x = -2;
        lp.y = -2;
        lp.flags = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        lp.format = android.graphics.PixelFormat.TRANSPARENT;
        try{
            wm.addView(wv, lp);
            android.util.Log.i("DYP", "DYRPL_WV_ATTACH ok");
            try{ wv.evaluateJavascript("window.dypAttached=1;", null); }catch(Throwable t){}
        }catch(Throwable t){
            android.util.Log.i("DYP", "DYRPL_WV_ATTACH add " + t);
        }
    }

    /** 从应用栈找当前前台 Activity */
    static android.app.Activity findForegroundActivity(){
        try{
            Class<?> clz = Class.forName("android.app.ActivityThread");
            Object at = clz.getMethod("currentActivityThread").invoke(null);
            Object activities = clz.getMethod("getActivities").invoke(at);
            if(activities instanceof java.util.Map){
                java.util.Map<?, ?> map = (java.util.Map<?, ?>) activities;
                android.app.Activity best = null;
                for(Object v : map.values()){
                    Object r = v.getClass().getField("activity").get(v);
                    if(!(r instanceof android.app.Activity)) continue;
                    android.app.Activity a = (android.app.Activity) r;
                    if(a.isFinishing() || a.isDestroyed()) continue;
                    best = a;
                }
                return best;
            }
        }catch(Throwable t){}
        return null;
    }

    // ==================== JS 生成（v10 诊断版） ====================

    static String buildJs(String aid, String ccid, long cur, int cnt, String reqId,
                          String msToken, String ttwid){
        String mst = msToken == null ? "" : msToken.replaceAll("[^A-Za-z0-9%._~-]", "");
        String tw = ttwid == null ? "" : ttwid.replaceAll("[^A-Za-z0-9%._~-]", "");
        return "(function(){"
            + "var REQ='" + reqId + "';"
            + "var AID='" + aid + "';var CID='" + ccid + "';"
            + "var CUR=" + cur + ";var CNT=" + cnt + ";"
            + "var MST='" + mst + "';var TW='" + tw + "';"
            + "function send(tag,txt){try{dypBridge.onResult(REQ,tag,txt||'');}catch(e){}}"
            + "function clip(s){s=s==null?'':String(s);return s.length>300?(s.slice(0,300)+'…TRUNC'):s;}"
            // DIAG 提前到第一行：不等 SDK，先落证据（防覆盖/防超时丢证据）
            + "function diag(){"
            + "var d={ua:'',sdk:0,sign:'',cks:[],vis:'',attach:0,mst:0};"
            + "try{d.ua=navigator.userAgent.slice(0,80);}catch(e){}"
            + "try{d.vis=document.visibilityState+'|'+document.hasFocus();}catch(e){}"
            + "try{d.attach=window.dypAttached?1:0;}catch(e){}"
            + "d.mst=MST?MST.length:0;"
            + "try{d.sdk=window.byted_acrawler?1:0;"
            + "if(window.byted_acrawler){"
            + "var ks=[];for(var k in window.byted_acrawler){ks.push(k);}"
            + "d.sign=ks.join(',').slice(0,120);}}catch(e){}"
            + "try{var m=document.cookie.match(/[^=;\\s]+(?==)/g);d.cks=m?m.slice(0,30).join(','):'';}catch(e){}"
            + "send('DIAG',JSON.stringify(d));}"
            + "try{diag();}catch(e){}"
            + "function esc(s){return encodeURIComponent(s);}"
            + "function buildQs(){"
            + "return 'device_platform=webapp&aid=6383&channel=channel_pc_web'"
            + "+'&aweme_id='+AID+'&comment_id='+CID"
            + "+'&cursor='+CUR+'&count='+CNT"
            + "+'&item_type=0&replace_filter=false'"
            + "+'&version_code=170400&version_name=17.4.0'"
            + "+'&cookie_enabled=true&screen_width=1920&screen_height=1080'"
            + "+'&browser_language=zh-CN&browser_platform=Win32'"
            + "+'&browser_name=Chrome&browser_version=131.0.0.0&browser_online=true'"
            + "+'&engine_name=Blink&engine_version=131.0.0.0'"
            + "+'&os_name=Windows&os_version=10&platform=PC'"
            + "+'&downlink=10&effective_type=4g&round_trip_time=50'"
            + "+(TW?('&ttwid='+TW):'')"
            + "+(MST?('&msToken='+esc(MST)):'');}"
            + "function handle(r,mode){"
            + "try{r.text().then(function(t){"
            + "var ok=t&&(t.indexOf('status_code')>=0||t.indexOf('\"comments\"')>=0);"
            + "if(ok){send(mode,t);}"
            + "else{send(mode,'HTTP'+r.status+':'+clip(t));}}).catch(function(e){"
            + "send(mode,'READERR:'+e);});}catch(e){send(mode,'ERR:'+e);}}"
            // SDK 轮询（DIAG 已先行回传，这里只管发请求）
            + "var tries=0;"
            + "function go(){"
            + "tries++;"
            + "if(!(window.byted_acrawler&&window.byted_acrawler.frontierSign)){"
            + "if(tries>60){send('M','SDK_NOT_READY(15s)');return;}"
            + "setTimeout(go,250);return;}"
            + "var qs=buildQs();"
            // M：完整 URL 进签名
            + "try{var FULL='/aweme/v1/web/comment/list/reply/?'+qs;"
            + "var ab='';"
            + "var s1=null;try{s1=window.byted_acrawler.frontierSign(FULL);}catch(e){}"
            + "if(s1){if(s1['a_bogus'])ab=s1['a_bogus'];"
            + "else if(s1['X-Bogus'])ab=s1['X-Bogus'];"
            + "else{for(var k in s1){if(String(s1[k])&&String(s1[k]).length>20){ab=String(s1[k]);break;}}}}"
            + "var u1=FULL+(ab?('&a_bogus='+ab):'');"
            + "fetch(u1,{credentials:'include'}).then(function(r){handle(r,'M');});"
            + "}catch(e){send('M','SIGNERR:'+e);}"
            // R：裸 fetch（页面 hook 自动签）
            + "try{var u2='/aweme/v1/web/comment/list/reply/?'+qs;"
            + "fetch(u2,{credentials:'include'}).then(function(r){handle(r,'R');});"
            + "}catch(e){send('R','ERR:'+e);}}"
            + "go();"
            + "})()";
    }

    // ==================== 工具 ====================

    /** 从 cookie 串提取单键值（httpOnly 键 CookieManager 才拿得到） */
    static String extractCk(String cookie, String name){
        if(cookie == null || cookie.length() == 0 || name == null) return "";
        for(String part : cookie.split(";")){
            int e = part.indexOf('=');
            if(e <= 0) continue;
            if(part.substring(0, e).trim().equals(name)){
                return part.substring(e + 1).trim();
            }
        }
        return "";
    }

    static void postMain(final ReplyCb cb, final String json, final String err){
        sMain.post(new Runnable(){ public void run(){
            try{ cb.onDone(json, err); }catch(Throwable t){}
        }});
    }
}