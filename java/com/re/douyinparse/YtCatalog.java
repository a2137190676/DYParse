package com.re.douyinparse;

import android.content.Context;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 读取 YouTube 公开目录页首批条目，只处理当前标签页和视频列表。 */
final class YtCatalog {
    private static final String SITE = "https://www.youtube.com";
    private static final Pattern LIST = Pattern.compile("(?:^|&)list=([A-Za-z0-9_-]{1,150})(?:&|$)");
    private static final Pattern CHANNEL = Pattern.compile("^/(@[^/?#]+|(?:channel|user|c)/[^/?#]+)(?:/(videos|shorts|streams|featured))?/?$");

    private YtCatalog(){}

    static String pageUrl(String input, boolean channel){
        try{
            URL u = new URL(input);
            String host = u.getHost().toLowerCase(java.util.Locale.ROOT);
            if(!("https".equals(u.getProtocol()) || "http".equals(u.getProtocol())) || u.getUserInfo() != null
                    || !(host.equals("youtube.com") || host.endsWith(".youtube.com"))) return "";
            if(channel){
                Matcher m = CHANNEL.matcher(u.getPath());
                if(!m.matches() || m.group(1).contains("\\") || m.group(1).contains("..")) return "";
                String tab = m.group(2);
                return SITE + "/" + m.group(1) + "/" + (tab == null || tab.equals("featured") ? "videos" : tab);
            }
            if(u.getQuery() == null || !YtInvidious.extractId(input).isEmpty()) return "";
            Matcher m = LIST.matcher(u.getQuery());
            if(m.find()) return SITE + "/playlist?list=" + m.group(1);
        }catch(Exception ignored){}
        return "";
    }

    static YtParser.YtVideo load(Context ctx, String input, boolean channel){
        YtParser.YtVideo v = new YtParser.YtVideo();
        v.pageUrl = pageUrl(input, channel);
        if(v.pageUrl.isEmpty()){ v.err = "无法识别 YouTube 目录链接"; return v; }
        String page = YtParser.httpGetText(ctx, v.pageUrl, 12000);
        if(page == null){ v.err = "手机未能加载 YouTube 目录页"; return v; }
        parse(page, channel, v);
        DypLog.i("YT_LOCAL_CATALOG channel=" + channel + " items=" + v.items.size());
        return v;
    }

    static void parse(String page, boolean channel, YtParser.YtVideo v){
        v.items.clear();
        v.err = "";
        try{
            String raw = YtJsSolver.extractJsonObject(page,"ytInitialData");
            Object root = raw == null ? null : XParser.Json.parse(raw);
            Object tabs = field(root, "contents", "twoColumnBrowseResultsRenderer", "tabs");
            if(!(tabs instanceof List)) tabs = field(root, "contents", "singleColumnBrowseResultsRenderer", "tabs");
            Object content = null;
            if(tabs instanceof List){
                for(Object tab : (List<?>)tabs){
                    Object t = field(tab,"tabRenderer");
                    if(Boolean.TRUE.equals(field(t,"selected"))){ content = field(t,"content"); break; }
                    if(content == null) content = field(t,"content");
                }
            }
            if(content != null) visit(content, channel, false, 0, new HashSet<String>(), v.items);
            if(v.items.isEmpty()) v.err = "公开页面没有可读取的视频，请打开 YouTube 原页查看";
        }catch(Exception e){ v.items.clear(); v.err = "无法读取 YouTube 目录页"; }
    }

    private static Object field(Object obj, String... keys){
        for(String key : keys){
            if(!(obj instanceof Map)) return null;
            obj = ((Map<?,?>)obj).get(key);
        }
        return obj;
    }

    private static String text(Object value){
        if(value instanceof String) return (String)value;
        for(String key : new String[]{"simpleText", "content"}){
            if(field(value,key) instanceof String) return (String)field(value,key);
        }
        Object runs = field(value,"runs");
        StringBuilder b = new StringBuilder();
        if(runs instanceof List) for(Object r : (List<?>)runs){
            Object s = field(r,"text");
            if(s instanceof String) b.append((String)s);
        }
        return b.toString();
    }

    private static void visit(Object node, boolean channel, boolean inList, int depth, Set<String> seen,
                              List<YtParser.YtVideo.Item> out){
        if(node == null || depth > 24 || out.size() >= 500) return;
        if(node instanceof List){
            for(Object n:(List<?>)node) visit(n,channel,inList,depth+1,seen,out);
            return;
        }
        if(!(node instanceof Map)) return;
        for(Map.Entry<?,?> entry : ((Map<?,?>)node).entrySet()){
            String key = String.valueOf(entry.getKey());
            Object child = entry.getValue();
            if("playlistVideoListRenderer".equals(key)){
                if(!channel) visit(field(child,"contents"),false,true,depth+1,seen,out);
            }else if(channel && ("videoRenderer".equals(key) || "gridVideoRenderer".equals(key)
                    || "reelItemRenderer".equals(key) || "lockupViewModel".equals(key) || "shortsLockupViewModel".equals(key))
                    || inList && "playlistVideoRenderer".equals(key)){
                add(child, channel, seen, out);
            }else if("sectionListRenderer".equals(key) || "itemSectionRenderer".equals(key)
                    || "richGridRenderer".equals(key) || "richItemRenderer".equals(key)
                    || "gridRenderer".equals(key) || "content".equals(key) || "contents".equals(key) || "items".equals(key)){
                visit(child,channel,inList,depth+1,seen,out);
            }
        }
    }

    private static void add(Object node, boolean channel, Set<String> seen, List<YtParser.YtVideo.Item> out){
        if(Boolean.FALSE.equals(field(node,"isPlayable"))) return;
        String id = text(field(node,"videoId"));
        if(id.isEmpty() && "LOCKUP_CONTENT_TYPE_VIDEO".equals(field(node,"contentType"))) id = text(field(node,"contentId"));
        if(id.isEmpty()) id = text(field(node,"onTap","innertubeCommand","reelWatchEndpoint","videoId"));
        if(!id.matches("[A-Za-z0-9_-]{11}") || channel && !seen.add(id)) return;
        YtParser.YtVideo.Item it = new YtParser.YtVideo.Item();
        it.id = id;
        it.title = text(field(node,"title"));
        if(it.title.isEmpty()) it.title = text(field(node,"metadata","lockupMetadataViewModel","title"));
        if(it.title.isEmpty()) it.title = text(field(node,"overlayMetadata","primaryText"));
        if(it.title.isEmpty()) it.title = id;
        it.durSec = YtParser.l(field(node,"lengthSeconds"));
        String duration = text(field(node,"lengthText"));
        if(it.durSec <= 0 && duration.matches("[0-9]{1,3}(:[0-5][0-9]){1,2}")){
            it.durSec = 0;
            for(String part:duration.split(":")) it.durSec = it.durSec * 60 + Integer.parseInt(part);
        }
        out.add(it);
    }
}
