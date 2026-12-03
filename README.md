# DY解析器 (DYParse)

> **作者：大爱仙尊 / 尘** ｜ 反馈群：995434160 ｜ TG 群：https://t.me/aacaixukun

一个轻量级的多平台内容解析 Android 客户端：粘贴分享链接即可解析视频、图文、动图，并内置独立播放器。

当前支持 **23 个平台**：
**抖音 / 快手 / TikTok / X（推特）/ YouTube / B站 / Instagram / 小红书 / 微信视频号 / 微信公众号 / 微博 / 今日头条 / 西瓜视频 / AcFun / 好看视频 / 最右 / 皮皮虾 / 皮皮搞笑 / 微视 / 豆包 / 腾讯视频 / 网易云音乐 / 磁力下载**。

> ⚠️ **仅供个人学习与技术研究使用**。请勿用于任何商业用途、批量抓取或侵犯他人权益的场景。内容版权归原作者所有。

## 开源地址

| 平台 | 仓库 | 下载 |
|---|---|---|
| **Gitee**（国内推荐） | https://gitee.com/adaaixianzun/dyparse | [Releases](https://gitee.com/adaaixianzun/dyparse/releases) |
| **GitHub** | https://github.com/a2137190676/DYParse | [Releases](https://github.com/a2137190676/DYParse/releases) |

两个仓库同步更新。App 内「设置 → 更新源」可自由切换从哪边检查更新。

**相关文档**：[更新日志](CHANGELOG.md) · [贡献指南](CONTRIBUTING.md) · [开源协议](LICENSE)

---

## 功能

- 支持 **24 个平台**的 **视频 / 图文 / 动图 / 音频** 解析：
  抖音、快手、TikTok、X（推特）、YouTube、B站、Instagram、小红书、微信视频号、微信公众号、微博、今日头条、西瓜视频、AcFun、好看视频、最右、皮皮虾、皮皮搞笑、微视、豆包、即梦AI、腾讯视频、**网易云音乐**、磁力下载
- **悬浮球剪贴板识别（v2.1.9）**：点击悬浮球自动识别剪贴板链接、自动解析、自动下载，全程后台静默执行，无需手动开启设置页的「识别剪贴板」；长按悬浮球弹菜单：输入链接 / 返回应用 / 关闭悬浮窗
- **网易云音乐（v2.1.8）**：单曲解析（歌名/歌手/专辑/封面/时长 + 音质直链分卡 + 音频直链，优先 320kbps MP3，下载归入「音乐」分类）；**歌手主页、歌单、专辑解析**——列表页逐首下载或看详情。走第三方公开接口，不逆向官方协议；受版权限制的歌会明确提示原因
- **聚合解析通道（v2.1.2）**：`video-crack v2` 免 Key 直连，覆盖 B站（BV/av/b23.tv/分P）、抖音（短链+长链）、快手短链、TikTok、微信视频号、最右，0.4~5s 返回；失败自动回落到本地解析器
- **抖音本地直连（v2.1.2）**：走 `api.amemv.com` 详情接口，免 Cookie、免签名、免服务器，支持原画多档清晰度、图集原图、实况动轨、背景音乐
- **磁力 / BT 种子下载（v2.1.0）**：`magnet:` 链接与 `.torrent` 直链全部本机完成、不经服务器；支持文件选择、边下边播、种子自动保留、断点续传
- **实况图导出方式（v2.1.5）**：设置 → 实况图导出 → 导出方式，三种可选——实况照片（单 .jpg，相册长按可播放）/ 视频 MP4（只存动轨）/ 动图 GIF（480px，聊天直发）；抖音与 TikTok 实况图同时生效，默认仍是实况照片
- **按标题命名（v2.1.3）**：下载文件用视频标题命名，自动清理 emoji、`#`/`@`、装饰符号和非法字符，空格统一成 `_`；批量下载同样生效，重名自动加 `_2`/`_3`
- **图片格式修正（v2.1.3）**：字节系图床默认回 webp，现在请求时优先要 JPEG，下载后按真实文件头校正后缀（JPEG/PNG/WEBP/GIF 自动识别）
- **多平台本地直连**（v1.3.7.7）：微博 / 微信公众号 / 今日头条 / 西瓜视频 / AcFun / 好看视频 / 最右 / 皮皮虾 / 皮皮搞笑 全部纯 HTTP 本地解析，免 Cookie、免服务器、免第三方 API
- **主页列表**：YouTube 频道 / TikTok 用户 / X 用户主页 / B站空间 / Instagram 用户主页 / **抖音主页** 一键列出全部作品，支持逐条下载与全部下载（每页 100 条，带翻页）
- **抖音主页全量翻页（v1.3.7.2）**：主页作品列表一次拿全，实测 280 条作品 16 页全部翻完；需登录 Cookie（登录一次即可，Cookie 只存本机不上传）
- **Instagram 登录解析**：App 内登录 IG 抓 Cookie 存本地（不上传），带登录态直连解析 Reel 视频流与主页作品列表
- **B站本地直连**：view / playurl 接口免签直连，单视频、**合集（ugc_season）**、分P、空间主页都能用
- **X 外链卡片深挖**：纯卡片推文自动解短链挖出视频
- 图集左右滑动切图、点击查看大图
- 独立播放器：
  - 竖屏视频保持竖屏、横屏视频自动横屏
  - 单击显隐控制栏（4 秒自动淡出）
  - **双击左/右 → 回退/前进 10 秒**
  - **长按左/右 → 连续快退/快进**
  - 倍速播放 `0.5X / 1.0X / 1.25X / 1.5X / 2.0X`
  - 内置下载按钮
  - 沉浸式全屏 + 刘海区域铺满
- **小窗与全屏体验一致**：双击暂停、长按左右快退/快放、倍速选择
- **支持幻灯片（slides）**：满足多图动图作品
- **音频提取为 MP3**（192kbps），快手额外支持独立音轨直转
- **BGM 提取**：抖音背景音乐原曲 MP3 直接下载，免转码
- 自动提取分享口令里的链接
- 切到后台自动暂停播放
- **下载目录分类**：视频 / 图片 / 音频 / 合集各自独立目录，均支持自定义路径
- **下载历史**：历史页签展示下载记录（文件名 + 时间 + 大小）
- **双更新源**：Gitee / GitHub 可切换（**设置 → 更新源**，固定入口），Gitee raw 主下发
- **弹窗更新（v2.1.6）**：检测到新版本以小尼弹窗展示（设置 → 更新源 → 弹窗更新开关，默认开）；弹窗配置纯远程——Gitee raw 直链优先、失败自动回落服务器，无本地兜底；弹窗内可直达 QQ 群 / TG 群
- **GitHub 镜像加速**（v1.3.7.4）：设置 → GitHub 访问方式，可选「镜像加速 / 直连」。
  镜像模式自动从 4 个公开镜像挑可用的，全部失效自动回退直连，不挂代理也能用 GitHub 源
- **运行日志**：设置内查看解析 / 下载 / 报错记录
- **境外代理策略**：X 挂代理直连（不烧机场流量），失败自动回退服务器中转；YouTube 登录后走服务器解析 + 流式中转播放/下载
- **YouTube 登录解析**：App 内登录 Google 账号自动抓 Cookie 上传服务器，解除 YouTube 风控
- **解析后自动播放 / 自动下载**（v1.3.7.4，默认都关闭）：设置内两个独立开关，都开则同时进行
- **剪贴板自动识别**（v1.3.7.4，内置常开）：回前台自动读剪贴板口令填进输入框，支持一次识别多条
- **后台下载稳定**（v1.3.7.4）：读超时 90 秒、失败重试 6 次带递增退避、**文件名稳定化让 `.part` 断点续传真正生效**、
  失败保留残片重新点下载自动接续；通知栏实时显示进度与速度（如 `1.8MB/s`）
- **后台保活引导**（v1.3.7.4）：设置 → 后台保活（下载不中断）。电池优化白名单一键申请 +
  按机型直达厂商「自启动 / 后台运行管理」页（华为/荣耀/小米/红米/OPPO/一加/真我/vivo/iQOO/魅族/华硕/三星）。
  这类设置属系统级权限，App 不能代改，只做检测与引导
- **存储写入检测**（v1.3.7.4）：设置 → 下载路径 → 存储写入检测，显示系统版本、权限、目标目录与可写状态，
  Android 10 等受限系统下载失败时先看这里
- **系统版本兼容**：`minSdkVersion=21`（Android 5.0）可安装；**实际建议 Android 8+**（Android 7 视设备 WebView 版本）
- **多链接批量解析**（v1.3.7.4）：一行一个链接，串行静默解析，跑完统一进列表页
- **列表持久化**（v1.3.7.4，默认开启）：批量结果退出重进仍在，可继续追加或点击清空
- **主页/合集解析前置确认**（v1.3.7.4）：说明会抓全量并清空列表，开了自动下载时额外警告

详细的多平台实现说明见 App 内 **关于 → 平台支持说明**。

## 界面预览

主界面采用深色卡片风格（`#0E0E12` / 抖音红 `#FE2C55`），播放器为纯黑沉浸式 + 上下渐变遮罩。

## 技术实现

| 模块 | 方案 |
|---|---|
| 抖音 | `WebView` 加载分享页，注入 JS hook 捕获 `fetch` / `XMLHttpRequest` 中的 `aweme_detail` 响应 |
| 抖音主页 | PC 主页（`www.douyin.com/user/{sec_uid}` + 桌面 UA）+ 签名接口 `aweme/v1/web/aweme/post/`（`aid=6383`、`count=18`、`a_bogus` + secsdk）+ 1500ms 间隔逐页翻完；同 sec_uid 只翻一次，完成后收起 WebView |
| 快手 | 纯 HTTP，无 WebView，解析分享页 SSR 里的 `window.INIT_STATE` |
| 微信视频号 | 本地 POST `finder-preview/api/feed/get_feed_info`，`{"baseReq":{"generalToken":""},"shortUri":"xxx"}`；**正常响应码是 201**，必须用 `2xx` 判定。视频流需元宝 Cookie 换 `generalToken` |
| 微信公众号 | SSR 直出，直接抽 `var msg_title` / `var nickname` / `var ct`；正文图 `data-src` 尺寸段改 `/0` 取无损原图；内嵌视频 `mpvideo.qpic.cn` 按 `file_id` 分组取 `.f10104` 最高码率 |
| 微博 | `genvisitor` 拿 `tid` → `incarnate` 换 `SUB/SUBP`；视频专页走 `weibo.com/tv/api/component`，**必须带 `PAGE-REFERER` 头**（不带返 200 空 body），拿 2K/1080P/720P/480P 四档；图床 `osj1080` 去水印 |
| 今日头条 | `m.toutiao.com/article/{id}/` 的 `script#RENDER_DATA`（URL 编码 JSON）→ `playAuthTokenV2`（base64）→ `GetPlayInfoToken` → `vod.bytedanceapi.com` → `PlayInfoList`；`/group/` 会 301 到 `/article/` |
| 西瓜视频 | 已纯 SPA无内嵌数据，同一 ID 在头条 `article` 页有完整 `RENDER_DATA`，直接复用头条 VOD 链路 |
| AcFun | `m.acfun.cn/v/?ac={id}` 页面 `window.videoInfo` + `var playInfo`（`streams[].cdnUrls[]`）；老接口 `/rest/pc-direct/play/playInfo` 已全 404 |
| 好看视频 | `window.__PRELOADED_STATE__.curVideoMeta`：`clarityUrl[]` 四档清晰度、作者在 `source_name`（不是 `author.name`）、`html5_playurl` 是百家号页面不是视频 |
| 最右 / 皮皮虾 / 皮皮搞笑 | 页面 `window.__INITIAL_STATE__`，结构不稳定，用递归 `deepFindUrl` / `deepFindStr` 通用挖掠 |
| 微视 | `weishi.qq.com/webshare/{id}` + `window.Vise.initState`（首页有 401 反爬，需分享页）|
| 小红书 | `window.__INITIAL_STATE__`（PC `note.noteDetailMap` / 移动 `noteData.data`）；图取 `infoList` 里无 `WM` 的原图；视频优先 `consumer.originVideoKey` → `sns-video-bd.xhscdn.com` |
| 豆包 | 分享页内嵌 JSON → 递归取 `vid` → `POST samantha/media/get_play_info` `{"key":vid}` → `original_media_info.main_url` |
| 即梦AI（v2.1.2） | `POST jimeng.jianying.com/mweb/v1/get_item_info`，body `{"published_item_id":"<id>"}`；短链 `/s/xxx` 先跟随重定向再抠 ID |
| 网易云音乐（v2.1.8） | 单曲：元数据走官方公开 `api/song/detail`（免登录）；直链走第三方 `music-api.gdstudio.xyz`（主，`br=320/192/128/999`）+ `api.i-meto.com/meting`（备）。官方外链 `song/media/outer/url` 已作废（302→/404）。列表：歌手走 `api/artist/top/song`（热门 50 首），歌单走 `api/v3/playlist/detail`（trackIds 全量）后按 `api/song/detail` 批量补全，专辑复用歌单接口 |
| 抖音本地直连（v2.1.2） | `api.amemv.com/aweme/v1/aweme/detail/`，固定 `aid=6383&device_platform=web&version_code=190500`；**必须移动端 UA**（桌面 UA 返回 200 但 body 为 0） |
| 聚合通道（v2.1.2） | `video-crack v2` `GET /video-crack/v2/parse?content=<url>`，免 Key；返回 `{"code":0,"data":{title,url,cover,imageUrl[],music}}`，`code=-2` 即不支持，自动回落本地解析 |
| TikTok | 纯 HTTP + 自管 Cookie 会话，双页面模板互为兜底；下载走服务器中转（tikwm 直链） |
| X（推特） | fxtwitter / syndication 双源纯 HTTP；挂代理直连 CDN，失败自动回退服务器中转；外链卡片深挖 |
| YouTube | **Invidious 直连优先**（免服务器、免登录，手机直连公共实例取带 url 的 adaptiveFormats）；失效后回退本机 player.js 求解；再回退服务器 yt-dlp |
| 主页列表 | 服务器 `/api/profile/list`：YouTube/TikTok 用 yt-dlp flat，X 用页面正则 |
| 数据提取 | 抖音优先 `window._ROUTER_DATA`，降级到 HTML 正则 |
| JSON 解析 | 自实现轻量 `JP` 解析器，避免引入第三方依赖 |
| 播放器 | `VideoView` + 反射调用 `getMediaPlayer()` 拿底层实例做倍速控制 |
| 手势 | `GestureDetector` 处理单击/双击，`OnTouchListener` + `Handler` 处理长按连续 seek |

## 新增平台详解（v1.3.7.7）

本轮新增平台**全部为本地直连解析**，不依赖服务器、不依赖第三方付费 API。

### 小红书

- 数据在页面 `window.__INITIAL_STATE__`，但**现在强制登录**：
  - `www.xiaohongshu.com/explore/{id}` → `note.noteDetailMap` 是 `{}`（空）
  - `www.xiaohongshu.com/discovery/item/{id}` → `noteData.data` 也是 `{}`
- ⚠️ 风控时会 **302 到 `/404/sec_xxx`，`error_code=300031`**（当前笔记暂时无法浏览）。
  这不是笔记删除，是 IP/访问频率被拦。机房 IP 几乎必中。
- 已实现：`__INITIAL_STATE__` 解析（兼容 PC `noteDetailMap` / 移动 `noteData.data` 两种结构）、
  `undefined` / `new Map()` / `new Set()` / `new Date()` 转换、图片 `infoList` 取无 `WM` 原图、
  视频 `consumer.originVideoKey` → `sns-video-bd.xhscdn.com/{key}`。
- 已提供精确错误提示：`300031` 风控、`/404` 已删、`/login` 需 Cookie。

### 豆包

- 分享页：`/thread/{id}`（对话）、`/video-sharing`（视频）、`/music-sharing`（音乐）。
- 视频取流：从页面 JSON 递归找 `vid` → `POST https://www.doubao.com/samantha/media/get_play_info` →
  body `{"key": vid}`，带 `aid=497858&device_platform=web&samantha_web=1` 等 query → `data.original_media_info.main_url`。
- 这条比原项目的 FPLAY 解密路径（`alice/resource/get_video_model`）简单得多，优先用它；FPLAY 暂未实现。
- 页面 JSON 拿不到时，会从所有 `{` 里尝试找最大合法 JSON 作主数据（`tryParseObject` 手写括号匹配）。

### 微信视频号

- **元数据**：本地 POST `channels.weixin.qq.com/finder-preview/api/feed/get_feed_info`，匿名体格为
  `{"baseReq":{"generalToken":""},"shortUri":"xxx"}`。实测 **250ms** 返回（旧 WebView 方案要 12 秒）。
- ⚠️ **该接口正常响应码是 `201 Created`，不是 200**，必须用 `code >= 200 && code < 300` 判定。
- **视频流**：匿名只能拿到元数据 + 封面。需在设置里登录**腾讯元宝**，
  用 `hy_user` / `hy_token` 打 `yuanbao.tencent.com/api/weixin/get_parse_result` 换 `generalToken` + `eid`，
  再用带 token 的 `get_feed_info` 拿 `feedInfo.videoUrl`。
- ⚠️ 元宝登录页会给**未登录访客也下发** `hy_user`/`hy_token`，所以「Cookie 存在」≠「已登录」。
  必须由用户点「我已登录完成」手动确认。

### 微信公众号

- 文章为 SSR 直出，直接从 HTML 抽变量，免 Cookie。
- 字段格式有坑：`var msg_title = '...'.html(false)`、`var nickname = htmlDecode("...")`、
  `var ct = "1790833583"`、`var create_time = "1790833583" * 1`——需要多正则依次尝试 + 去外壳。
- **正文图无损原图**：`data-src` 里的尺寸段 `/640` `/300` `/200` `/6` 全改成 `/0`。
- **内嵌视频**：`mpvideo.qpic.cn` 同一 `file_id` 有 `.f10002` / `.f10004` / `.f10102` / `.f10104` 四个码率，
  **数字越大越高**（f10104 最高）。不能用 `{[^{}]*?url:...}` 匹配块（外层有嵌套会失败），
  直接全局抓直链按 `file_id` 分组取最大最稳。
- **内嵌音频**：`<mpvoice voice_encode_fileid="...">` → `res.wx.qq.com/voice/getvoice?mediaid={id}`。

### 微博

- **Visitor 访客会话**：`genvisitor?cb=parser_callback` 拿 `data.tid` → `visitor?a=incarnate&t={tid}` 换 `SUB`/`SUBP`。
  ⚠️ 拿 `sub` 当 `t` 参数会返 `retcode 50111257 tid不合法`。
- **视频专页**：`POST weibo.com/tv/api/component`，body `data={"Component_Play_Playinfo":{"oid":"{media_id}"}}`。
  ⚠️ **必须带 `PAGE-REFERER: /tv/show/1034:{id}` 头**，不带就 HTTP 200 但 body 空。
- 一次拿到 **超清 2K / 高清 1080P / 高清 720P / 标清 480P** 四档，自动取最高。
  注意 `urls` 是**纯字符串映射**（不是对象），且 `stream_url` 字段是 `null`。
- 图床去水印：`mw690` / `mw2000` / `large` / `woriginal` / `bmiddle` / `thumbnail` / `orj360` / `orj480` → `osj1080`。
- 实况：`pics[i].type == "livephoto"` 时取 `pics[i].videoSrc`。

### 今日头条 / 西瓜视频

- 链路：`m.toutiao.com/article/{id}/` 的 `script#RENDER_DATA`（**URL 编码**的 JSON）
  → `articleInfo.playAuthTokenV2`（base64）→ 解出 `GetPlayInfoToken`
  → `GET vod.bytedanceapi.com/?{token}` → `Result.Data.PlayInfoList`（每项含 MainPlayUrl / Bitrate / Width / Height / Duration）。
- ⚠️ `/group/{id}/` 会 **301** 跳 `/article/{id}/`。
- ⚠️ `/video/` `/w/` `/i{id}/` `/item/` 对文章类内容全是 **404**，而 404 页**也有 RENDER_DATA**（`type:"404"`），不早退就会把错误页当内容解析。
- ⚠️ `playAuthTokenV2` **所有文章都有该字段**，图文类是空串，视频类才 1072 字符。
- ⚠️ `Duration` 单位是**毫秒**。
- **西瓜视频已纯 SPA**（`www.ixigua.com` 页面里没有任何数据），
  但同一个 ID 在 `m.toutiao.com/article/{id}/` 有完整 `RENDER_DATA`，所以直接复用头条链路。

### AcFun

- 页面：`m.acfun.cn/v/?ac={id}`（PC 版会 302，统一走移动版）。
- `window.videoInfo` 拿标题 / 封面 / 时长 / `ac` 号；
  `var playInfo` 拿 `streams[]`，每档带 `qualityLabel` / `width` / `height` / `cdnUrls[0].url`。
- ⚠️ 老接口 `/rest/pc-direct/play/playInfo` **已全部 404**，不要再试。
- ⚠️ 手机端直连只拿 215 字节（反爬），需要完整浏览器头（Sec-Fetch-* / Accept-Language / Upgrade-Insecure-Requests）+ gzip 解压。

### 好看视频

- `window.__PRELOADED_STATE__.curVideoMeta`：`clarityUrl[]` 四档（标清 / 高清 / 超清 / 蓝光 1080P）。
- ⚠️ **作者在 `source_name`，不是 `author.name`**。
- ⚠️ `html5_playurl` 是**百家号页面地址**，不是视频地址，不能当直链用。

### 最右 / 皮皮虾 / 皮皮搞笑 / 微视

- 统一套路：页面 `window.__INITIAL_STATE__`（微视是 `window.Vise.initState`）→ JSON 解析 → 递归挖掠。
- 这四个平台**页面结构不稳定**，用 `deepFindUrl()` / `deepFindStr()` 递归查找比写死路径健壮得多。
- 微视首页 `isee.weishi.qq.com` 有 **401 反爬**，需走 `weishi.qq.com/webshare/{id}` 分享页。
- ⚠️ 这四个平台反爬较严，部分链接可能解析失败，属预期内。

## 服务器依赖（哪些功能必须服务器）

App 内置服务器加速层（开箱即用，设置里可自填替换）。以下功能**必须有服务器**：

| 功能 | 为什么必须服务器 | 无服务器时的表现 |
|---|---|---|
| **YouTube 解析/播放/下载** | **v2.1.1 起本地可用**：Invidious 公共实例直连解析 + 手机直连取流（支持 Range），免服务器；实例全挂时回退本机 player.js 求解，再回退服务器 yt-dlp | 正常情况下完全不受影响；只有所有 Invidious 实例都失效时才会退到服务器 |
| **YouTube 主页列表** | 同上，频道列表走 yt-dlp flat | 同单视频 |
| **X 无代理时的播放/下载** | X 视频 CDN（video.twimg.com）国内 DNS 污染；没挂代理时只能服务器中转 | 提示用户挂代理；服务器可用时自动回退中转 |
| **X 外链卡片深挖** | 短链（tinyurl 等）解跳 + 落地页抓取在服务器执行 | 纯卡片推提示「外链没挖到视频」 |
| **TikTok 下载（v2.1.0 起本地可用）** | 主页列表直链经手机本地 `TtParser` 解析（`tpl=apidata`），批量下载同样本地优先；服务器 `/api/tt` 只在本地失败时兜底。CDN 拉流需挂代理 | 本地能解析就能下；无代理时 CDN 可能 403 |
| **TikTok / 快手主页列表（v2.1.0 起本地可用）** | WebView 打开主页 + 自动滚动加载更多，`PROFILE_HOOK_JS` 旁路拦截数据，全部本地完成 | 完全不受服务器影响 |
| **X 主页列表（v2.1.0 起本地可用）** | 直连 `x.com/<name>` 网页，桌面 UA + 反转义 RSC 数据流抽推文，游客态即可 | 完全不受服务器影响；敏感账号仍需网页登录 |
| **B站解析/播放/下载** | view / playurl 接口国内可直连，本地免签解析；支持**纯 av号/BV号**与 **b23.tv 短链**（自动展开 302）。CDN 拉流必须用桌面 UA + `buvid3` Cookie（手机 UA 一律 403），满足后直连播放 | 服务器不可用不影响；仅直连异常时少了中转兜底 |
| **B站清晰度** | 走 DASH（fnval=4048），从 dash.video 挑最高档。匿名封顶 480P/720P；填 `SESSDATA` 登录 → 1080P；大会员 → 1080P60/1080P+；大会员 + 4K 原片 → 4K。**Cookie 只存本地、不上传服务器** | 不填 Cookie 也能用，只是 480P/720P |
| **B站双轨合成** | DASH 视频轨与音频轨在播放时用 MergingMediaSource 合并；下载后 MediaMuxer 无损合成 mp4 | 回退 fnval=1 整段 mp4（自带音轨） |
| **Instagram 解析/主页** | 匿名只能拿封面（视频流 403 login_required）；需 App 内登录抓 `sessionid` 存本地，带登录态直连 `api/v1/media` 拿视频直链 | 无 Cookie 提示去登录；主页接口 429 时回退 WebView + 注入 Cookie 收集 |
| **Instagram Cookie** | 全本地保存 `files/cookies/instagram.txt`，不上传服务器 | 完全不受服务器影响 |
| **抖音实况图（v1.3.7.1 起本地优先）** | 详情接口强制要求 `UIFID_TEMP` 访客凭据（缺失固定 403 `ArgusSecurityPlugin`）。App 会**自动静默获取**（隐藏 WebView 桌面 UA，实测 2-3 秒），拿到后本地签名，**不走服务器**；服务器只作兜底 | 提前拿过凭据的用户完全不受影响；新装用户只要网络能开抖音页面也能自取 |
| **抖音主页列表（v1.3.7.2 起本地可用）** | 本地 WebView 跳 PC 主页 + 签名接口翻页，需要登录 Cookie（登录一次即可）。Cookie 只存本机，不上传服务器 | 服务器不可用完全不影响；未登录只能拿到第一页约 20 条 |
| **自更新加速** | version.json + APK 下发走内置服务器优先 | 自动回退 Gitee / GitHub 直连检查 |
| **网易云音乐（v2.1.8）** | **完全不需要服务器**：元数据/歌手/歌单/专辑列表走官方公开接口，直链走第三方公开实例，全部手机直连 | 完全不受服务器影响；但第三方接口若停服，会明确提示「暂不可用」，不静默失败 |
| **聚合解析通道（v2.1.2）** | **完全不需要服务器**：`video-crack v2` 为第三方公网服务，手机直连；失败自动回落本地解析器 | 完全不受服务器影响；该 API 若停服，B站/抖音等仍走各自本地解析器 |

**服务器到期后**（当前 2027-04-20）：
- **新增多平台解析（微博 / 公众号 / 头条 / 西瓜 / AcFun / 好看 / 微信视频号元数据）完全不受影响**：
  这些平台全部是本地 HTTP 直连解析，不走服务器、不用第三方 API\n- 抖音 / 快手解析、下载完全不受影响
- **抖音主页全量翻页自 v1.3.7.2 起不受影响**（本地 WebView + 签名翻页，Cookie 只存本机）
- **抖音实况图自 v1.3.7.1 起也不受影响**（凭据 App 内自取 + 本地签名，服务器只兜底）
- **B站解析、播放、下载不受影响**（本地直连 API + CDN 直连，不依赖服务器）
- **Instagram 解析、主页、下载不受影响**（Cookie 存本地，全走你自己网络）
- **TikTok / 快手 / X 主页列表自 v2.1.0 起不受影响**（本地 WebView 滚动收集 / x.com 网页直连）
- **TikTok 下载自 v2.1.0 起本地优先**（本地 `TtParser`），X 挂代理可下载
- **YouTube 单视频解析/播放/下载自 v2.1.1 起不受影响**（Invidious 直连 + 本机 player.js 求解，纯手机侧）
- YouTube 主页列表、X 无代理时的中转、X 外链深挖不可用
- 所有功能自动降级，不会崩

> ⚠️ 服务端源码未进开源仓库（含 HMAC 鉴权与访客凭据池）。自建服务器可参考 README 技术实现章节自行实现（yt-dlp + ffmpeg + 机场代理即可），或联系作者获取服务端部署支持。

### 抖音：为什么不用直接 HTTP 请求？

抖音分享页有较为严格的风控（`a_bogus`、`X-Bogus` 签名、滑块验证）。直接用 `curl`/`OkHttp` 请求 `iesdouyin.com` 通常返回验证页。本项目通过 **真实 WebView 加载页面** 让浏览器自己完成签名与验证，再从 JS 层截获结构化数据，鲁棒性更好。

### 抖音实况图：UIFID_TEMP 为什么要「让浏览器去拿」

实况照片（Live Photo）的动轨只在 PC 详情接口 `/aweme/v1/web/aweme/detail/` 下发，
而该接口在 `ArgusSecurityPlugin` 后面，缺少 `uifid` 时固定返回：

```
403 Blocked by ArgusSecurityPlugin Uifid Not Found
```

实测 3 种 UA（桌面 Chrome / iPhone Safari / 安卓 Chrome）× 4 种 Cookie（无 / 仅 ttwid / 仅 msToken / ttwid+msToken）
共 12 组，**全部 403**。这层校验与 UA 无关，只看身份凭据。

`UIFID_TEMP` 由字节服务端签发，只发给「通过了 `__ac_signature` 挑战的客户端」，
**没有算法可以离线伪造**（这一点在开源项目 `ddcookimk` 的 README 里也有同样结论）。

所以本项目的做法是：**让 App 里的 WebView 去当那个「通过挑战的客户端」**。

1. 后台建一个 1×1 透明 WebView（桌面 UA），load `https://www.douyin.com/`
2. 抖音 JS 自己算 `a_bogus` / `__ac_signature` 过挑战
3. 服务端下发 `UIFID_TEMP`（实测 3-6 秒，与是否登录、是否点开视频**都无关**）
4. 用 `CookieManager.getCookie()` 读出来（HttpOnly 也能读，`getRequestHeaders()` 读不到）
5. 存本地，之后本地签名请求 detail 接口

拿到凭据后只需「干净三件套」`UIFID_TEMP` + `ttwid`；
带 `__ac_*` / `bd_ticket_*` / `fpk*` 反而会触发 `403 Blocked by ArgusSecurityPlugin Validate Error`。

### 快手：为什么要按结构找节点

短链 `v.kuaishou.com/xxx` 会 302 到 `v.m.chenzhongtech.com/fw/photo/{photoId}`。
页面里内嵌 `window.INIT_STATE`，**顶层 key 被逐字符 -1 混淆**：

```
tusjoh  → string
qipup   → photo
```

但 value 全是明文。所以解析器不认任何 key 名，直接递归找「同时有 `photoId` 和 `mainMvUrls`/`manifest`/`atlas` 」的那个节点。这样即使快手改 key，解析也不会挂。

快手分享页额外提供一条独立音轨（`soundTrack.audioUrls`，m4a），转 MP3 时优先用它——比下载整条视频再抽音轨快一个数量级（实测 0.9s vs 14s）。

### TikTok：两个模板 + Cookie 会话

TikTok 的页面模板由 URL 形式决定，两种都要兜：

| URL 形式 | 数据载体 | 字段路径 |
|---|---|---|
| `@用户名/video/{id}` | `__UNIVERSAL_DATA_FOR_REHYDRATION__` | `__DEFAULT_SCOPE__["webapp.video-detail"]` 或 `["webapp.reflow.video.detail"]` |
| `@i/video/{id}` | `<script id="api-data">` | `{"videoDetail": ...}` |

`@i` 是占位用户名，TikTok 不校验。**模板 A 有时会返回 HTTP 400**，此时自动切模板 B 兜底——这不是可选优化，是必须的。

**关键机制：Cookie 会话必须自洽。**

`playAddr` 里带 `tk=tt_chain_token`，CDN 会拿这个参数去比对请求头里的 Cookie。页面和视频必须来自同一个 `CookieStore`，否则一律 403。所以 `TtParser` 全程用一个 `java.net.CookieManager` 自己管，不碰 WebView 的 CookieManager。

**下载分流：两套 CDN 行为相反。**

实测：
```
v16m.tiktokcdn.com           直连 200，走代理反而 SSL_ERROR_SYSCALL
v16-webapp-prime.tiktok.com  必须走代理
```

所以下载器按 host 判断首选方式，4xx 或抛异常就自动换另一种。

### 关于开源项目的调研

无登录解析 TikTok 目前有四种流派：

| 流派 | 代表项目 | 做法 | 代价 |
|---|---|---|---|
| SSR hydration JSON | `imputnet/cobalt` (45k★) | 抓页面，切出 hydration JSON | 无需签名，最轻 |
| Web API + 自算签名 | `Evil0ctal/Douyin_TikTok_Download_API` (20k★) | 纯 Python 实现 `X-Dynosaur`/`X-Bogus`/`X-Gnarly` | 需逆向 webmssdk 字节码 VM |
| jsdom 执行真实 SDK | `TobyG74/tiktok-api-dl` | 把官方签名 JS 塞进 jsdom 跑 | SDK 一更新就得换文件 |
| 移动端 App API | 同上项目备选 | `api16-normal-useast5.tiktokv.us` | 风控最严 |

本项目采用**流派一**：够用、稳定、不依赖签名算法。签名流派的价值在于能调 `item/detail` 等接口拿更全的数据，但解析单个作品用不上。

一个共通点：**没有任何项目是真·零状态请求**。都要一个服务端下发的 `tt_chain_token` 类 cookie、一批自洽的浏览器指纹参数、以及格式正确的 `msToken`。所谓「无登录」是「不需要账号」，不是「不需要状态」。

## 服务器对接与内置

### 为什么用服务器

服务器不是必须的，App 不连服务器也能完整工作（本地 WebView 解析 + Gitee 更新）。服务器是**加速层**：

| 场景 | 有服务器 | 无服务器 |
|---|---|---|
| 抖音实况照片 | **v1.3.7.1 起本地签名即可**（凭据自动获取），服务器仅兜底 | 完全可用，凭据本地获取、本地签名 |
| 短链解析 | 服务端秒解，抗本地 DNS 波动 | 本地解析，偶发慢/失败 |
| 自更新 | 服务器直下 APK，快 | 走 Gitee Releases，可用但慢 |

**服务器到期/挂了 App 自动回退本地**，功能不中断，只是部分场景降级。

### 怎么对接（自建服务器）

1. 把 `server/` 目录拷到你的 Linux 机器，`python3 server.py 8080`
2. 可选：`uifid.txt` 里放抖音访客凭据（一行一个），实况解析才有加速
3. 可选：`auth_key.txt` 放 32 hex 密钥，开启 HMAC 鉴权（App 源码里也要配同一个 key）
4. App 内 **设置 → 代理/服务器** 填你的地址（`http://ip:8080`），覆盖内置

> 注意：自填服务器走**兼容模式**（无 TLS pin），因为 App 无法预知你的证书。生产环境请自己套 Nginx + HTTPS。

### 怎么内置（编译期注入，防止暴露）

App 内置服务器地址不进源码仓库，走**编译期注入**：

1. 项目根新建 `secret_srv.txt`，写一行地址 `http://ip:8080`（已在 `.gitignore`，不会误传）
2. `bash build.sh` 时 `tools/inject_srv.py` 自动把地址写进 `SrvConfig.java`，编译完恢复占位符 `<INJECT_SERVER>`
3. 要覆盖内置地址：用户设置里自填，优先级最高；清空即回退内置

**安全加固（内置地址场景）**：内置服务器走 HTTPS + 证书 pin + HMAC 鉴权，对应配置在 `SrvSecret`（地址与 key 混淆存储）与 `SrvCert`（证书混淆存储）。这两类文件在仓库里是**空壳占位版**，真实值只存在于本地 `secret_src/`（已 `.gitignore`），由 `build.sh` 构建时自动覆盖、构建后自动还原。

## 编译

### 依赖

- `aapt` / `zipalign` / `apksigner`（Android SDK Build-Tools）
- `d8.jar` 或 `r8.jar`（二者同一份 jar 两个入口，脚本会自动找；找不到会自动下载）
- `javac`（JDK 8+）
- `python3`（合包与对齐检查用）
- `android.jar`（Android SDK Platform，放在项目根目录）

### 步骤

```bash
# 1. 准备 android.jar（示例：Android 14）
cp $ANDROID_HOME/platforms/android-34/android.jar .

# 2. 下载依赖库（Media3 / Guava / Kotlin stdlib 等，约 14MB）
bash fetch_libs.sh

# 3. 编译 + 签名
bash build.sh

# 4. 产物
# build/DYParse.apk
```

> `libs/` 下的依赖不会进入仓库（已加入 .gitignore），请用 `fetch_libs.sh` 获取。

> **不支持 GitHub Actions 云端编译**：本项目用裸 `aapt + javac + d8 + apksigner` 构建，依赖 `libs/` 里 12 个 jar（Media3 / ffmpeg-kit / Kotlin 等，约 14MB）。这些 jar 不进仓库，云端 checkout 后没有它们必然编译失败。请在本机按上面步骤编译。仓库中已移除 `.github/workflows/`。

`build.sh` 会自动按以下顺序找 dex 工具链，**不需要手动改路径**：

1. `$ANDROID_HOME/build-tools/*/lib/d8.jar`
2. `$ANDROID_SDK_ROOT/build-tools/*/lib/d8.jar`
3. `/opt/android*`、`/usr/lib/android-sdk` 等标准位置
4. 项目内 `./tools/r8.jar`、`./r8.jar`
5. 都没有则自动从阿里云下载 `r8.jar` 到 `./tools/`

可用的环境变量：

| 变量 | 作用 |
|---|---|
| `D8_JAR` | 手动指定 d8.jar / r8.jar 路径 |
| `NO_DOWNLOAD=1` | 禁止联网下载 r8.jar |
| `NO_SDCARD=1` | 不自动复制到 `/sdcard/Download` |
| `KS_FILE` / `KS_PASS` | 指定 keystore 与密码（默认 `./debug.keystore` / `android`） |

### 打包细节

`classes.dex`、`resources.arsc`、`lib/**/*.so` **必须 STORED**（不压缩），否则 `zipalign` 无法给 so 做 4 字节对齐，安装后可能告警。脚本用 Python 统一重写 zip 保证这点，并在打包后自检：

- 所有 `.so` 的压缩方式必须是 STORED
- `zipalign -c -v 4` 对齐校验必须通过

## 项目结构

```
.
├── AndroidManifest.xml
├── build.sh                        # 一键编译脚本
├── fetch_libs.sh                   # 下载 libs/ 依赖
├── android.jar                     # 编译用 Android SDK stub
├── debug.keystore                  # 调试签名（发布请替换）
├── tools/r8.jar                    # dex 工具（build.sh 自动准备）
├── res/
│   ├── drawable/                   # 圆角背景、进度条、滑块等
│   ├── drawable-*dpi/              # 应用图标（圆形，非方块）
│   ├── layout/
│   │   ├── activity_main.xml       # 主界面
│   │   └── activity_player.xml     # 播放器界面
│   └── values/
│       ├── colors.xml
│       └── strings.xml
└── java/com/re/douyinparse/
    ├── MainActivity.java           # 主界面 + 抖音 WebView 解析 + 下载/转码调度
    ├── PlayerActivity.java         # 全屏播放器 + 手势 + 倍速
    ├── KsParser.java               # 快手：INIT_STATE 解析 + 独立音轨
    ├── TtParser.java               # TikTok：双模板 + Cookie 会话 + CDN 分流
    ├── InnerDownloader.java        # 应用内下载器（带进度）
    ├── Mp3Converter.java           # ffmpeg-kit 转 MP3
    ├── AudioExtractor.java         # MediaExtractor 抽音轨（备用）
    └── ApkProvider.java            # 自更新用的 FileProvider
```

### 签名

脚本默认使用项目内 `debug.keystore`（密码 `android`）。**发布前请替换为你自己的 keystore。**

```bash
keytool -genkey -v -keystore release.keystore -alias dyp -keyalg RSA -keysize 2048 -validity 10000
```

修改 `build.sh` 的 `apksigner` 行，或直接用环境变量覆盖（推荐，不改脚本）：

```bash
KS_FILE=./release.keystore KS_PASS=你的密码 bash build.sh
```

## 使用

### 方式一：界面操作

粘贴链接 → 点「解析」→ 结果出来后点「全屏播放」。

支持的链接形式：

```
抖音   https://v.douyin.com/xxxxxxx/
       https://www.iesdouyin.com/share/video/<id>/
       7.43 复制打开抖音，看看【xxx的作品】... https://v.douyin.com/xxx/ ...
快手   https://v.kuaishou.com/xxxxxxx
       https://www.kuaishou.com/short-video/<id>
       ...复制此链接，打开【快手】直接观看！https://v.kuaishou.com/xxx ...
TikTok https://www.tiktok.com/t/XXXXXXXXX/
       https://www.tiktok.com/@user/video/<id>
       https://vt.tiktok.com/XXXXXXX/
X      https://x.com/<user>/status/<id>
       https://twitter.com/<user>/status/<id>
YouTube https://www.youtube.com/watch?v=<id>
       https://youtu.be/<id>
       https://www.youtube.com/shorts/<id>
       https://www.youtube.com/@频道名
B站    https://www.bilibili.com/video/BVxxxxxxxxxx
       https://www.bilibili.com/video/av<数字>
       https://space.bilibili.com/<mid>
Instagram https://www.instagram.com/reel/<code>/
       https://www.instagram.com/p/<code>/
       https://www.instagram.com/<用户名>
主页   抖音 /user/、快手 /profile/、TikTok @用户、X 用户名、
       YouTube @频道、B站 space、Instagram 用户名
```

口令里的链接会自动抠出来，不用手动清理。

### 方式二：Intent 直传（调试用）

```bash
adb shell am start -n com.re.douyinparse/.MainActivity \
  --es url 'https://v.kuaishou.com/xxxxxxx'
```


## 项目结构

```
.
├── AndroidManifest.xml
├── build.sh                        # 一键编译脚本
├── android.jar                     # 编译用 Android SDK stub
├── debug.keystore                  # 调试签名（发布请替换）
├── res/
│   ├── drawable/                   # 圆角背景、进度条、滑块等
│   ├── layout/
│   │   ├── activity_main.xml       # 主界面
│   │   └── activity_player.xml     # 播放器界面
│   └── values/
│       ├── colors.xml
│       └── strings.xml
└── java/com/re/douyinparse/
    ├── MainActivity.java           # 主界面 + 抖音 WebView 解析 + 下载/转码调度
    ├── PlayerActivity.java         # 全屏播放器 + 手势 + 倍速
    ├── KsParser.java               # 快手：INIT_STATE 解析 + 独立音轨
    ├── TtParser.java               # TikTok：双模板 + Cookie 会话 + CDN 分流
    ├── InnerDownloader.java        # 应用内下载器（带进度）
    ├── Mp3Converter.java           # ffmpeg-kit 转 MP3
    ├── AudioExtractor.java         # MediaExtractor 抽音轨（备用）
    └── ApkProvider.java            # 自更新用的 FileProvider
```

## 版本更新机制

App 内置检查更新，基于 **Gitee / GitHub Releases API**，不需要自建服务器。默认使用 Gitee。

### 配置

打开 `java/com/re/douyinparse/MainActivity.java`，改这两行：

```java
static final String UPD_SOURCE = "gitee";   // gitee 或 github
static final String GH_OWNER = "你的用户名";
static final String GH_REPO  = "仓库名";
```

### 发布新版本

1. 改 `AndroidManifest.xml` 里的版本号：
   ```xml
   android:versionCode="10100"     <!-- 必须递增！ -->
   android:versionName="1.1.0"     <!-- 给人看的 -->
   ```
2. 编译：`bash build.sh`
3. 在 GitHub 建 Release，**Tag 用 `v1.1.0`**（对应 versionName）
4. 把 `build/DYParse.apk` 上传为附件
5. 用户点「关于 → 检查更新」就会看到新版本，可直接下载

### 版本号规则

> **v1.3.7.3 起规则变更（重要）**
>
> 老规则 `major*10000 + minor*100 + patch` 有致命缺陷：`1.3.7.1` 的 `versionCode` 是 `103701`，
> 而 `1.3.8` 按老规则只有 `10308`，**数值倒退**，导致装过 `1.3.7.1` 的用户永远收不到后续更新。
>
> 新规则每段占两位，给每段留出 100 的空间：

```text
versionCode = major*1000000 + minor*10000 + patch*100 + sub
```

| versionName | versionCode |
|---|---|
| 1.3.7 | 1030700 |
| 1.3.7.1 | 1030701 |
| 1.3.7.3 | 1030703 |
| 1.3.8 | 1030800 |
| 1.3.10 | 1031000 |
| 1.4.0 | 1040000 |
| 2.0.0 | 2000000 |

三位、四位版本都能正常递增，不会再出现数值倒退。

> 注意：只有 `versionCode` 大于用户当前版本时才会提示更新。
>
> **老版本兼容说明**：`v1.3.6` 及以前、`v1.3.7` 的用户，其 App 内 `parseVer` 是旧算法，
> 但它们仍能检测到 `v1.3.7.3`（旧算法把 `v1.3.7.3` 算成 `10307`，大于它们自己的 `10306`/`10307`）。
> 只有 `v1.3.7.1` 和 `v1.3.7.2` 这两个版本因自身 `versionCode` 过大（`103701`/`103702`）无法自动检测，
> 需要手动到发布页下载一次，覆盖安装不丢数据。

### 服务器下发升级公告

`version.json` 支持 `upgrade_notice` 字段，用于给老版本推送公告：

```json
"upgrade_notice": {
  "title": "请手动更新到 v1.3.7.3",
  "message": "……说明正文……",
  "url": "https://gitee.com/adaaixianzun/dyparse/releases",
  "until": 1030703
}
```

- `until`：当前 `versionCode` 小于它才弹；设 `0` 或缺省表示不限版本。
- 同一个 `versionCode` 只弹一次（存在 SharedPreferences，键名 `upg_notice_<versionCode>`）。
- 只在自建服务器（源 0）返回的 `version.json` 里生效，不走 Gitee / GitHub。


## 已知限制

**通用**

- **不支持真正的倒放**：Android `MediaPlayer.setPlaybackParams` 不接受负速度，长按左侧实现为高频精准 `seekTo` 回退。
- **CDN 直链有时效**：`playAddr` 里带 `expire` 参数，过期后需重新解析。快手图文（note）类链接有效期更短（约 2 天）。

**抖音**

- **依赖页面结构**：解析基于 `_ROUTER_DATA` 与 `aweme_detail` 响应格式，页面改版可能导致失效。
- **CDN 校验**：需要 `Referer: https://www.douyin.com/` 与移动端 UA，代码中已统一处理。
- **风控**：高频请求会触发滑块验证。请勿批量抓取。

**快手**

- **依赖 INIT_STATE 结构**：解析按「有 photoId + manifest」的节点定位，不认 key 名，抗改名能力较强；但如果快手把整个数据搬出 `window.INIT_STATE`，需要改抓取点。
- **`video-def` 直链**：`manifest.adaptationSet` 里是 HLS（m3u8），目前用的是 `mainMvUrls` 的 mp4 直链，两者都能播，mp4 更省事。

**TikTok**

- **必须有能访问 TikTok 的网络**：直连不通时需在「代理设置」填境外代理。
- **两套 CDN 行为相反**：`*.tiktokcdn.com` 直连、`*webapp-prime.tiktok.com` 走代理。程序会自动切换，但若两边都被封，仍会失败。
- **Cookie 会话耦合**：页面与下载必须共用同一 `CookieStore`。若中途重新解析，旧的 `playAddr` 会失效。
- **`@用户名` 页可能 400**：自动回退到 `@i` 占位模板。占位模板数据完整，但拿不到该用户的其它信息。
- **风控**：`statusCode` 10000 / 10101 表示被拦截，需要换节点或稍后重试。

## 免责声明

本项目仅供 **安全研究与 Android 逆向技术学习** 使用。使用者应自行承担使用风险，包括但不限于违反平台服务条款、侵犯内容版权等。作者不对任何滥用行为负责。

如本项目涉及侵权，请联系删除。

**本软件全程免费且开源，严禁用于任何商业用途或违法行为，否则一切后果自负。**

问题反馈：QQ 2137190676
