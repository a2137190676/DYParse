# -*- coding: utf-8 -*-
import io

p = "java/com/re/douyinparse/MainActivity.java"
s = io.open(p, encoding="utf-8").read()

anchor = "    void showDonatePage(){"
assert s.count(anchor) == 1, s.count(anchor)

code = '''    /** 赞助名单：微云共享链截取 html_content 字符串动态配置。
     *  作者在微云编辑「赞助名单」笔记，App 进赞助页自动拉取。
     *  网络失败/无内容时用缓存，无缓存用占位。 */
    static final String DONATE_LIST_URL = "https://sharechain.qq.com/6b5dc71dfcfedf5033ee6945b9d90786";
    static final String KEY_DONATE_LIST = "donate_list_text";
    static final String KEY_DONATE_LIST_TS = "donate_list_ts";

    /** 名单展示文本：缓存优先，无缓存占位 */
    String donateListText(){
        String cache = getSharedPreferences(SP, MODE_PRIVATE).getString(KEY_DONATE_LIST, "");
        if(cache != null && cache.length() > 0) return "── 赞助名单 ──\\n" + cache;
        return "── 赞助名单 ──\\n暂无人赞助，期待第一个名字。";
    }

    /** 后台刷新：拉共享链 -> 截 html_content -> 去标签反转义 -> 更新 UI 与缓存 */
    void refreshDonateList(final TextView note){
        new Thread(new Runnable(){ public void run(){
            final String txt = fetchDonateList();
            if(txt == null || txt.length() == 0) return;
            getSharedPreferences(SP, MODE_PRIVATE).edit()
                .putString(KEY_DONATE_LIST, txt)
                .putLong(KEY_DONATE_LIST_TS, System.currentTimeMillis())
                .apply();
            if(note != null){
                h.post(new Runnable(){ public void run(){
                    try{ note.setText("── 赞助名单 ──\\n" + txt); }catch(Throwable t){}
                }});
            }
        }}).start();
    }

    /** 拉共享链并截取名单文本；失败返回 null */
    String fetchDonateList(){
        try{
            String html = httpGetText(DONATE_LIST_URL, 9000, 12000);
            if(html == null || html.length() < 200){
                DypLog.i("DONATE_LIST_HTTP_FAIL");
                return null;
            }
            int i = html.indexOf("html_content");
            if(i < 0) return null;
            int ob = html.indexOf("\\\\"", i);   // 值开头的引号
            if(ob < 0) return null;
            int oe = -1;
            boolean esc = false;
            for(int j = ob + 1; j < html.length() - 1; j++){
                char c = html.charAt(j);
                if(c == '\\\\' && !esc){ esc = true; continue; }
                if(c == '"' && !esc){ oe = j; break; }
                esc = false;
            }
            if(oe < 0) return null;
            String raw = html.substring(ob + 1, oe);
            String t = unescJson(raw);
            t = t.replaceAll("<[^>]+>", "\\n").replaceAll("\\\\n{2,}", "\\n").trim();
            if(t.length() == 0) return null;
            DypLog.i("DONATE_LIST_OK len=" + t.length());
            return t;
        }catch(Throwable t){
            DypLog.i("DONATE_LIST_ERR " + t);
            return null;
        }
    }

    /** JSON 字符串反转义：\\\\uXXXX 转字符、\\\\n \\\\r \\\\t 转控制符、\\\\" 转引号 */
    static String unescJson(String s2){
        if(s2 == null) return "";
        StringBuilder b = new StringBuilder();
        for(int k = 0; k < s2.length(); k++){
            char c = s2.charAt(k);
            if(c == '\\\\' && k + 1 < s2.length()){
                char n = s2.charAt(k + 1);
                if(n == 'u' && k + 5 < s2.length()){
                    try{
                        b.append((char) Integer.parseInt(s2.substring(k + 2, k + 6), 16));
                        k += 5;
                        continue;
                    }catch(Throwable t){}
                }
                if(n == 'n'){ b.append('\\n'); k++; continue; }
                if(n == 'r'){ b.append('\\r'); k++; continue; }
                if(n == 't'){ b.append('\\t'); k++; continue; }
                if(n == '"' || n == '\\\\' || n == '/'){ b.append(n); k++; continue; }
            }
            b.append(c);
        }
        return b.toString();
    }

'''

s = s.replace(anchor, code + anchor)
io.open(p, "w", encoding="utf-8").write(s)
print("OK insert methods")
