package com.re.douyinparse;

/** 内置服务器安全凭据（编译期生成，勿提交真实值）。
 *  地址按字节异或混淆，HMAC key 按 unicode 异或混淆，防 strings 直接提取。 */
public final class SrvSecret {
    private static final int[] H = {61,38,47,48,115,89,80,85,92,92,61,42,49,59,25,13,21,23,5,228,237,252,247,196,197,202};
    private static final String K = "\u0079\u0073\u007a\u002e\u0028\u002e\u002a\u0029\u002a\u007d\u0029\u002e\u002e\u007c\u0073\u007f\u007c\u007a\u002d\u007a\u0073\u007b\u0073\u0079\u0072\u0028\u0028\u007b\u0028\u002d\u002f\u007f";

    /** 内置服务器地址（http://ip:port，运行时由 SrvClient 转 https） */
    public static String serverAddr() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < H.length; i++) {
            sb.append((char)((H[i] & 0xFF) ^ 0x55 ^ (i * 7)));
        }
        return sb.toString();
    }

    /** HMAC-SHA256 鉴权密钥（32 hex 字符） */
    public static String hmacKey() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < K.length(); i++) sb.append((char)(K.charAt(i) ^ 'K'));
        return sb.toString();
    }
}
