# IG 批次 I03：把「登录=是、feed 0、0 请求」的根因补上 + 评论分页

- 基线：`feat/flare-ig`（I02 之后，head 698bf820d）
- 分支工作树：`D:\DS Bot\flare-wt\wt-f`
- 限制：本机无 macOS/Xcode、无真机、无真实 IG cookie。Swift 只做静态自检（括号配平 + 逐行 review），
  端到端取数必须真机登录 cookie 才能确认；下文把「源码可证」和「需真机」分开写，不冒充已验证。

## 1. 现状盘点（逐能力：能 / 不能 / 根因）

| 能力 | 现状 | 实现位置 / 接口 | 根因或说明 |
| --- | --- | --- | --- |
| 登录态 | 能（源码完整） | `CookieLoginView`（WKWebView 登网页）→ `InstagramStore.adopt`；`WebPlatformView` 网页兜底；`InstagramStateIsolator` 冷启动从 WK/共享仓库恢复；KMP `InstagramSwiftBridge.adopt` | 共用 `WKWebsiteDataStore.default()`；判据只认 `sessionid` 非空。**真机需确认 cookie 服务端是否接受**（`hasUsableSession` 不校验服务端）。 |
| 首页/关注流 | 能 | `GET/POST /api/v1/feed/timeline/`（`InstagramService.homeFeed`） | POST 表单体，失败自动换 GET。**本批之前**自动刷新会被 safeMode 静默挡掉且不补 → 真机现象「登录=是、feed 0、0 请求」。本批修。 |
| 推荐/Explore | **未实现（原生）** | 无 | 依赖的 explore/discover 端点与返回结构未在本机用真实 cookie 验证过，不臆造死端点。需要时可从工具栏「网页版」进 `instagram.com/explore/` 看推荐。 |
| 看图片（多图） | 能 | `IGMediaCarousel`（TabView 逐张）+ `IGImageGalleryView`（全屏左右滑 + 双指缩放 + 保存） | carousel 已摊平子项，横竖图各用自身比例。 |
| 看视频 | 能 | `IGVideoPlayer`(AVPlayer + Referer/UA/Cookie) + 全屏 `IGFullscreenVideoPresenter` | 选 ≤720p 短边的渐进式 mp4，6S 不拉高码率/HLS 分片。 |
| 评论 | 能（本批加「加载更多」） | `GET /api/v1/media/{pk}/comments/`；`POST /api/v1/web/comments/add/{pk}/` | 本批之前只取第一页；现按 `next_min_id` 分页。**分页参数名 `min_id` 需真机确认**。 |
| 他人主页 | 能 | `GET /api/v1/users/web_profile_info/?username=`（+ `GET /api/v1/feed/user/{id}/` 翻页） | 九宫格节点字段与时间线不同，已单独归一（`profileMedia`）。 |
| 点赞/取消 | 能 | `POST /api/v1/web/likes/{id}/like|unlike/` | 乐观更新 + 失败回滚；写操作被拒走风控文案，不踢登录。 |

## 2. 本批改了什么（I03）

1. **安全模式解除后补首屏刷新（修真机「登录=是、feed 0、0 请求」根因）**
   - `LaunchGuard.markFullUIShown`：主界面稳定 45 秒解除 safeMode 时，`post(.flareLaunchGuardSafeModeCleared)`。
   - `LaunchGuard.markStable`：进后台时若本次是从安全模式走出，也广播一次。
   - `InstagramStore`：init 里监听该通知 → `refreshAfterRecovery()`（受 loaded / refreshing / 未登录守卫，不会重复发请求），并落一条 STATE 诊断「安全模式解除 · 补刷新触发」。
   - 逻辑依据见 `evidence/IG_LOGIN_VS_FEED.md` §3.3（build131 最符合「状态已登录 + safeMode 挡住自动刷新 + 解除后不补」）。
2. **切回 IG tab 补一次受守卫的刷新**
   - `InstagramFeedView` 的 `.task` 改为 `.onAppear`：`.task` 只在视图身份首次出现跑一次，切走再切回不重跑；改成 `.onAppear` 后，若首屏曾因安全模式/断网/失败没拉成，切回 IG 会再补一次（守卫保证不重复、不刷已加载列表）。
3. **评论分页**
   - `InstagramService.comments(mediaId:cursor:)` 返回 `(items, next)`，按 `min_id` 翻页、读 `next_min_id`。
   - `InstagramPostView`：新增 `nextCommentsCursor` / `isLoadingMoreComments`，评论列表底部出「加载更多评论」，去重追加。

## 3. 6S 低性能措施（本批不加重，保持既有）

- 图片：`IGImageCache` NSCache + URLCache，候选图取 ≤1080 宽、按目标像素解码缩放，`totalCostLimit` 96MB / 240 张，LazyVStack 懒加载，首屏只预取前 4 张封面。
- 视频：≤720p 短边、优先渐进式 mp4，内联播放，离场即停并归还音频会话；不预加载多份媒体。
- 本批只加「受守卫的一次刷新」和「评论翻页」，无新增长驻定时器/重绘；safeMode 补刷只在解除那一刻触发一次。

## 4. 需真机确认（源码不能定论）

- V1：本地恢复的 `sessionid` 服务端是否接受（点一次刷新看 `instagram.txt` 的 `RES/ERR` 状态码与 body）。诊断已补 `REQ`/`ERR`/门禁原因（I02）。
- V2：评论分页参数 `min_id` 与返回 `next_min_id` 是否与服务端一致（真机点「加载更多评论」看是否续上）。
- V3：`X-IG-WWW-Claim` 缺省不发是否有影响（Swift 仅在 cookie 含该字段时发）。
- V4：6S 上登录页（1280 宽 + 桌面 UA + 0.30 缩放）能否正常输入/扫码。

## 5. 登录入口方案（用户怎么在 App 内登录 IG）

三条入口，任选：
1. IG 页「网页登录」按钮 → `CookieLoginView` 打开 `https://www.instagram.com/accounts/login/`（桌面 UA），登完自动抓 `sessionid` 回写 Store。
2. 若本机 Safari/其它 WebView 已登好 IG → IG 页点「使用网页登录态」，只读系统 cookie 仓库恢复，不新开网页。
3. KMP 账号库「添加账号」选中 Instagram 登录成功后，经 `InstagramSwiftBridge.adopt` 自动同步到原生页。

## 6. I04：封号事故止损——风险闸 + 默认只读（Chief 批准落码，随下一批出包，不单独推 CI）

背景：用户真实 IG 账号因用 Flare IG 被封（申诉中）。根因=第三方客户端高危请求特征（见上）。本批只做止损，不改请求特征本身。

改动位置：
- `InstagramModels.swift`：新增 `IGError.readOnly`（只读模式提示）。
- `InstagramStore.swift`：新增 `hasAcknowledgedRisk` / `interactionsEnabled` / `hasMore` 三个 @Published；`acknowledgeRisk(enableInteractions:)`、`setInteractionsEnabled(_:)`；`setLiked` 顶部加 `guard interactionsEnabled else { throw .readOnly }`（点赞/取消默认不发）；refresh/loadMore 回填 `hasMore`；logout 清 `hasMore`。持久化键 `instagram.risk.acknowledged` / `instagram.interactions.enabled`，默认都是关闭（只读）。
- `InstagramExtras.swift`：新增 `InstagramRiskGateView`（铺满内容区、不可忽略的风险提示 + 「只读浏览（推荐）」/「我已知风险，开启互动」二次确认）；`IGLikeButton.toggle` 未开启互动时只提示不发请求。
- `InstagramFeedView.swift`：给根视图加 `.overlay` 风险闸（`isLoggedIn && !hasAcknowledgedRisk` 时显示）；工具栏菜单加「开启互动（有封号风险）/关闭互动（改只读）」+ 二次确认 alert；**首屏不再自动 refresh**（改手动「现在加载」/下拉/工具栏刷新）；**滚到底自动 loadMore 改手动「加载更多」**（保守降频）。
- `InstagramPostView.swift`：评论发送 `sendComment` 加只读守卫；主页九宫格自动续页改手动「加载更多」（保守降频）。

6S：全部纯文本/按钮，无重效果；请求频率下降（无首屏自动、无滚动自动续页）。

未做（按 Chief 指示，仅评估不落码）：彻底改「内置网页版浏览（WKWebView 正常刷 instagram.com、不抽 cookie 裸打 /api/v1）」——更稳，但 6S 上 WKWebView 常驻浏览内存/发热代价高，需实测评估后再决定。

