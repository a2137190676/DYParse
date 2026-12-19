package com.re.douyinparse;

/** 豆包解析（BugPk-Api）密钥（编译期生成，勿提交真实值）。
 *  key 按字节异或 0x4B 混淆，防 strings 直接提取。 */
public final class DoubaoSecret {
    private static final int[] H = {};

    /** BugPk-Api 豆包解析密钥 */
    public static String key() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < H.length; i++) {
            sb.append((char)((H[i] & 0xFF) ^ 0x4B));
        }
        return sb.toString();
    }
}