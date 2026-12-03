package com.re.douyinparse;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 内置服务器安全连接：TLS pin 证书 + HMAC-SHA256 鉴权头。
 *
 * 双保险：
 *  - pin：只信内置证书（DER 混淆存储），抓包工具挂的自签证书会被拒
 *  - HMAC：/api/* 等接口要 X-TS/X-NONCE/X-SIGN 三件套，没内置 key 的请求 403
 *
 * 用户自填的服务器地址不 pin（他们有证书/HTTP 都自己负责），
 * 但 HMAC 头只在目标是内置地址时打，自填服务器由 server.py 兼容模式放行。
 */
public final class SrvClient {

    private static final Object LOCK = new Object();
    private static volatile X509Certificate pinnedCert;
    private static volatile SSLContext sslCtx;

    /** 证书 DER（base64）混淆：每字节与 0x5A 异或 */
    private static final String CERT_B64_XOR =
        SrvCert.part0() + SrvCert.part1() + SrvCert.part2() + SrvCert.part3();

    /** 内置地址（http://ip:8080 → https://ip:8443；https 不变） */
    public static String builtinBase() {
        String a = SrvSecret.serverAddr();
        if (a == null || a.length() == 0) return "";
        if (a.startsWith("http://")) {
            // HTTP 端口 -> HTTPS 端口（服务器双端口：8080 明文 / 8443 TLS）
            String hostPort = a.substring(7);
            int c = hostPort.lastIndexOf(':');
            if (c > 0) hostPort = hostPort.substring(0, c) + ":8443";
            return "https://" + hostPort;
        }
        if (a.startsWith("https://")) return a;
        return "https://" + a;
    }

    /** 该地址是不是内置服务器（http:8080 或 https:8443 变体都算） */
    public static boolean isBuiltin(String url) {
        if (url == null) return false;
        String httpsBase = builtinBase();      // https://ip:8443
        if (httpsBase.length() > 0 && url.startsWith(httpsBase)) return true;
        String a = SrvSecret.serverAddr();     // http://ip:8080（原始形式）
        if (a == null || a.length() == 0) return false;
        return url.startsWith(a) || url.startsWith(a.replace("http://", "https://"));
    }

    /** 内置 URL 的 http 形式转 https 形式（8080 -> 8443） */
    public static String toHttps(String url) {
        String a = SrvSecret.serverAddr();
        if (a == null || a.length() == 0 || url == null) return url;
        String httpBase = a;                   // http://ip:8080
        if (url.startsWith(httpBase)) {
            String rest = url.substring(httpBase.length());
            return builtinBase() + rest;
        }
        // 已是 https://ip:8443 形式
        String httpsOld = a.replace("http://", "https://");   // https://ip:8080（旧）
        if (url.startsWith(httpsOld)) {
            String rest = url.substring(httpsOld.length());
            return builtinBase() + rest;
        }
        return url;
    }

    /** 给「目标 URL」计算 HMAC 三件套并设置到连接上；非内置 URL 不动 */
    public static void sign(HttpURLConnection c, String url) {
        if (!isBuiltin(url)) return;
        try {
            java.net.URI u = new java.net.URI(url);
            String path = u.getPath();
            String ts = String.valueOf(System.currentTimeMillis() / 1000);
            String nonce = Long.toHexString(new SecureRandom().nextLong())
                    + Long.toHexString(new SecureRandom().nextLong());
            String msg = path + "\n" + ts + "\n" + nonce;
            String key = SrvSecret.hmacKey();
            byte[] raw = hmacSha256(key.getBytes("UTF-8"), msg.getBytes("UTF-8"));
            String sign = toHex(raw);
            c.setRequestProperty("X-TS", ts);
            c.setRequestProperty("X-NONCE", nonce);
            c.setRequestProperty("X-SIGN", sign);
        } catch (Throwable t) { /* 失败不阻断请求，服务器会 403 或兼容放行 */ }
    }

    static byte[] hmacSha256(byte[] key, byte[] data) throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** 对内置 URL 开连接：统一转 https:8443 + pin 校验；非内置原样处理 */
    public static HttpURLConnection open(String url, java.net.Proxy px) throws Exception {
        if (!isBuiltin(url)) {
            return (HttpURLConnection) (px != null ? new URL(url).openConnection(px)
                    : new URL(url).openConnection());
        }
        String httpsUrl = toHttps(url);
        URL u = new URL(httpsUrl);
        HttpsURLConnection c = (HttpsURLConnection) (px != null ? u.openConnection(px)
                : u.openConnection());
        c.setSSLSocketFactory(sslContext().getSocketFactory());
        c.setHostnameVerifier(ALLOW_ANY_HOST);
        return c;
    }

    static final HostnameVerifier ALLOW_ANY_HOST = new HostnameVerifier() {
        @Override public boolean verify(String hostname, SSLSession session) {
            // 证书校验交给 pin（IP 直连时 hostname 本来就没意义）
            return true;
        }
    };

    static X509Certificate loadCert() throws Exception {
        if (pinnedCert != null) return pinnedCert;
        synchronized (LOCK) {
            if (pinnedCert != null) return pinnedCert;
            // 1) 解混淆
            char[] chars = CERT_B64_XOR.toCharArray();
            byte[] b64 = new byte[chars.length];
            for (int i = 0; i < chars.length; i++) b64[i] = (byte) ((chars[i] & 0xFF) ^ 0x5A);
            // 2) base64 -> DER
            byte[] der = android.util.Base64.decode(new String(b64), android.util.Base64.DEFAULT);
            // 3) 解析证书
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            X509Certificate cert;
            try (InputStream in = new java.io.ByteArrayInputStream(der)) {
                cert = (X509Certificate) cf.generateCertificate(in);
            }
            pinnedCert = cert;
            return cert;
        }
    }

    static SSLContext sslContext() throws Exception {
        if (sslCtx != null) return sslCtx;
        synchronized (LOCK) {
            if (sslCtx != null) return sslCtx;
            final X509Certificate cert = loadCert();
            TrustManager[] tms = new TrustManager[]{ new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                @Override public void checkServerTrusted(X509Certificate[] chain, String authType)
                        throws java.security.cert.CertificateException {
                    if (chain == null || chain.length == 0) throw new java.security.cert.CertificateException("empty chain");
                    // pin：只认内置证书
                    if (!Arrays.equals(chain[0].getEncoded(), cert.getEncoded()))
                        throw new java.security.cert.CertificateException("cert pin mismatch");
                }
                @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tms, new SecureRandom());
            sslCtx = ctx;
            return ctx;
        }
    }
}