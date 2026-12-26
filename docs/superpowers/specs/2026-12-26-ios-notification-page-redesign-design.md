# iOS 通知页原生化重构设计文档

> **最终真机/Duo 验证修订（2026-12-26）**：在 iPhone Duo 模拟器上实测 `ToolbarTitleMenu`、Duo 竖向栏圆形头像按钮与内联账号下拉胶囊后，用户拍板**账号切换入口回归原有 `.toolbar` 中的 `NotificationAccountsMenu` 形态**（保留本地化未读文案与去除冗余状态同步逻辑），**`type` 筛选保留本次重构后的列表顶部内联 `NotificationFilterBar`（`FlareTabBarStyle` + `accessoryItems` + `contentKey` 无闪烁切换）**，同时保留语义色通知图标、重构后的 `UserListUIView` 与原生 `UIContentUnavailableView` 空状态。

## 1. 背景与目标（Intent & Why）

当前 iOS 端通知页（[NotificationScreen.swift](file:///Users/tlaster/.gemini/antigravity/worktrees/Flare/optimize_ios_notification_page/appleApp/ios/UI/Screen/NotificationScreen.swift)）与 Flare 中其他已经原生打磨过的 iOS 页面（`HomeTimelineScreen`、`ProfileScreen`、`StatusDetailScreen`、`DiscoverScreen`、`MangaDetailScreen`）存在明显断层：

1. **导航栏与账号切换粗糙**：页面缺失 `.navigationTitle`（单账号时顶部导航栏几乎空白）；多账号时 `NotificationAccountsMenu` 放在右上角，手工拼装了 `AvatarView` + 两行文字 + 硬编码英文 `"\(count) unread"`（且展示的是跨账号总未读数而非当前账号）+ 缩小的 FontAwesome 圆形箭头，在 iOS 26/27 Liquid Glass 工具栏胶囊内显得拥挤且非原生。
2. **type 筛选在 iPhone 与 iPhone Duo 上均不自然**：
   - iPhone（`compact`）下用 `.safeAreaInset(edge: .top)` 将分段选择器裸浮在滚动内容上方（无衬底），靠 `GeometryReader` 手算 `topContentInset`（仅 1 个筛选时仍残留 `+ 8` 空隙，下拉刷新与滚动内容易穿帮）。
   - iPhone Duo 展开 / iPad（`regular`）下把带 `.padding(.horizontal)` 的 4 段 `Picker(.segmented)` 塞进 `.toolbar`，与 `TabView(.sidebarAdaptable)` 的顶部 Tab 胶囊及账号菜单互相挤压，在 iOS 26/27 玻璃栏中出现双层胶囊感；未适配 iOS 27.1+ Duo 竖向边缘工具栏（`toolbarVerticalEdge`）；更严重的是它错写在 `if presenter.state.canSwitchAccount` 分支中，导致单账号在宽屏/Duo 展开时 type 切换直接消失。
   - 切换账号或 type 时使用 `.id(timelineKey)` 销毁并重建整个 `UITimelineCollectionViewController`，产生明显闪烁。
3. **通知条目与空状态缺少通知专属层次**：顶部动作图标在 `StatusTopMessageUIView` 中全部为单色灰；Bluesky / XQT / VVO 聚合通知（`UserListUIView`）渲染为横滑的 280pt 粗边框 `UserChipView` 大卡片 + 1px 实线边框引用框；空列表仅展示通用问号图标与 `list_empty_title`。

本次重构的目标是将 iOS 通知页从顶栏到列表条目、空状态整体升级为纯正的原生 iOS 设计风格，覆盖 iOS 17–27（含 Liquid Glass 与 iPhone Duo 折叠/展开/竖向工具栏形态）。

---

## 2. 范围定义（Goals / Non-Goals / Anti-Goals）

### Goals
- **原生导航栏与账号切换**：始终提供语义清晰的导航标题与滚动最小化导航栏（`ScrollMinimizingNavigationBar`）；多账号采用原生 `ToolbarTitleMenu` + iOS 26+ `navigationSubtitle` 展示当前账号的本地化未读数，并在菜单内分账号标出各自未读数。
- **iPhone Duo 完整适配**：在 iOS 27.1+ `toolbarVerticalEdge != nil` 时不放自定义 `.title` 项（避免挤出额外横栏），账号切换改为紧凑的圆形头像菜单按钮（若其他账号有未读则叠加系统强调色小圆点）；type 筛选条完全移出 `.toolbar`，在任何尺寸与折痕状态下都不挤占工具栏或顶栏 Tab。
- **统一的列表内联筛选条**：复用 Flare 现有的 `FlareTabBarStyle`（Card 模式与多列下为胶囊，Plain 单列下为下划线 + 细线分隔），通过 `UITimelineCollectionView` 的顶部 `accessoryItems` 挂载，在 `supportedFilters.count > 1` 时始终可见（不依赖 `canSwitchAccount`）。
- **无闪烁平滑切换**：移除 `.id(timelineKey)`，通过 `UITimelineCollectionView` 的 `contentKey` 原地替换数据并在切换时自动滚回顶部。
- **通知条目与空状态原生化**：
  - 为通知页的顶部动作图标增加符合苹果 HIG 的语义色（不影响普通时间线）；
  - 重构 `UserListUIView`（仅用于通知），用紧凑可点头像条 + 简洁汇总文案 + 柔和次级表面填充引用卡片取代 280pt 边框大卡片与 1px 实线边框；
  - 用原生 `UIContentUnavailableView` 提供按当前筛选类型区分的通知空状态（含无可用通知账号的提示）。

### Non-Goals
- 不改动 Kotlin 共享 Presenter（`AllNotificationPresenter`、`AllNotificationBadgePresenter`）与数据模型（`UiTimelineV2`）。
- 不新增「一键全部已读」或左滑单条操作（后端 Presenter 尚未提供相关能力）。
- 不改动 macOS、Android、Desktop、Web 端通知页。
- 不实现 Duo/iPad 双栏收件箱侧边栏（已在方案评审阶段排除）。

### Anti-Goals
- 绝不在 `.toolbar` 中放置横向分段控件或多行自定义 `HStack` 胶囊，避免与 Liquid Glass、顶部 `TabView` 胶囊或 Duo `toolbarVerticalEdge` 冲突。
- 绝不在单账号（`!canSwitchAccount`）时隐藏 type 筛选条。
- 绝不继续使用 `.safeAreaInset(edge: .top)` + `GeometryReader` 手算 `topContentInset` 的方案。
- 绝不破坏或意外改变普通时间线（Home、Profile、StatusDetail、Discover）的布局、空状态或滚动锚点恢复逻辑。

---

## 3. 技术约束（Constraints）

- **系统版本与工具链**：部署目标 iOS 17.0+，使用 iOS 27.3 SDK 编译，Swift 6.3（`SWIFT_DEFAULT_ACTOR_ISOLATION: MainActor`）。所有 iOS 26 / 27.0 / 27.1 API 必须使用 `@available` / `#available` 守卫（已有 `Backport.navigationSubtitle`、`ScrollMinimizingNavigationBar` 等参考）。
- **显示模式与无障碍**：同时兼容 `TimelineDisplayMode.card` 与 `.plain`、单列与多列（`TimelineColumnPolicy.adaptive`）、深浅色、高对比度（Increased Contrast）、动态字体（Dynamic Type）、减弱动态效果（Reduce Motion）、RTL 以及 VoiceOver。
- **本地化**：所有新增面向用户的文案（未读数、多人汇总、空状态标题与说明）必须加入 `appleApp/Shared/FlareAppleResource/Resources/Localizable.xcstrings`（提供 `en` 基准以及 `zh-Hans` / `zh-Hant` 翻译；其余语言由现有构建脚本 `fill_missing_localizations.py` 兜底）。
- **工程配置**：若新增 Swift 文件并纳入单元测试，须同步更新 `appleApp/project.yml`（特别是 `iOSTests` 的显式 `sources` 列表）。

---

## 4. 方案对比（Approaches）

在可视化对比中评估了三个可行方案：

| 方案 | 核心做法 | 权衡 | 结论 |
|------|----------|------|------|
| **方案 A（选定）** | 原生 `ToolbarTitleMenu` 切账号 + Duo 竖向栏圆形头像按钮 + 列表顶部 `accessoryItems` 内联 `FlareTabBarStyle` 筛选条 + 通知条目/空状态整体原生化 | 与 Home / Profile / StatusDetail 设计语言完全统一；type 切换 1 次点击直达且在 Duo 任意形态下零拥挤；筛选条随列表自然滚动（点底部通知 Tab 可一键回顶） | **采用**（用户确认方案 A + 条目整体原生化） |
| **方案 B** | Apple Mail 风格极简工具栏：取消常驻筛选条，右上角/竖向栏仅放 `line.3.horizontal.decrease` 筛选图标菜单 | Liquid Glass 与 Duo 竖向栏最极简、可视面积最大，但每次切换 type 需 2 次点击 | 放弃 |
| **方案 C** | iPhone 顶部 `.bar` 固定分段栏 + Duo 展开/iPad 多账号 `AdaptiveSplitContainer` 双栏收件箱 | 宽屏重度多账号一目了然，但改动面过大且对单账号价值有限 | 放弃 |

---

## 5. 详细设计（Detailed Design）

### 5.1 导航栏、标题与账号切换（`NotificationScreen.swift`）

抽取纯逻辑模型 `NotificationHeaderPresentation`（便于单元测试）统一决定顶部 chrome：

1. **基础导航修饰**：
   - 始终设置 `.navigationBarTitleDisplayMode(.inline)` 与 `.modifier(ScrollMinimizingNavigationBar())`。
   - `.navigationTitle(...)` 始终有值（用于系统标题、返回栈历史与无障碍）：
     - 多账号（`canSwitchAccount == true`）且已解析选中账号：选中账号的 `profile.handle.display`；
     - 单账号或无账号：`"home_tab_notifications_title"`（通知 / Notifications）。
2. **副标题（iOS 26+ `.backport.navigationSubtitle(...)`）**：
   - 未读数展示语义修正为**以当前选中账号为准**（彻底修复跨账号总和错位与硬编码英文 `"\(count) unread"`）：
     - 多账号时：
       - 若当前选中账号 `badge > 0`：显示本地化 `notification_subtitle_with_unread`（如 `"Notifications · 3 unread"` / `"通知 · 3 条未读"`）；
       - 若当前账号 `badge == 0` 但其他账号未读总和 `otherUnread > 0`：显示本地化 `notification_subtitle_other_unread`（如 `"Notifications · 2 in other accounts"` / `"通知 · 其他账号 2 条未读"`）；
       - 若全部为 0：显示 `"home_tab_notifications_title"`（`"Notifications"` / `"通知"`）。
     - 单账号时：
       - 若 `badge > 0`：显示本地化 `notification_unread_count`（如 `"3 unread"` / `"3 条未读"`）；
       - 若 `badge == 0`：不设副标题（传空或省略修饰）。
   - 注意：在 iOS 27.1+ Duo 竖向边缘工具栏（`toolbarVerticalEdge != nil`）下不依赖水平标题区，因此副标题逻辑不强迫产生横栏。
3. **多账号切换控件（`canSwitchAccount == true`）**：
   - **常规水平导航栏（`toolbarVerticalEdge == nil` 或 `< iOS 27.1`）**：
     - 在 `compact` 下：优先使用 `ToolbarItem(placement: .title)` 显示紧凑单行标签（`AvatarView` 20×20 + 账号 `handle.display`，`.lineLimit(1)`）搭配原生 `ToolbarTitleMenu`（与 `HomeTimelineScreen` 一致）；在 iOS 26+ 副标题优先使用 `ToolbarItem(placement: .subtitle)`（避免自定义 `titleView` 屏蔽 `navigationSubtitle`）。
       - *实现兜底优先级（已由工程师拍板）*：若真机/模拟器验证 iOS 26/27 下自定义 `ToolbarItem(placement: .title)` 与 `ToolbarItem(placement: .subtitle)` 或 `ToolbarTitleMenu` 存在排版/附着冲突，**优先保留原生 `ToolbarTitleMenu` 与本地化未读副标题**，省略 `compact` 标题栏里的 20×20 头像，改用纯系统 `.navigationTitle(selectedHandle)` + `.backport.navigationSubtitle(subtitle)` + `ToolbarTitleMenu`（与 `regular` 保持一致）。
     - 在 `regular` 下（iPad / Duo 展开，顶部居中存在 `TabView(.sidebarAdaptable)` 悬浮 Tab 栏）：使用系统 `.navigationTitle(selectedHandle)` + `.backport.navigationSubtitle(subtitle)` + 原生 `ToolbarTitleMenu` 直接附着在左侧系统标题上（不额外加 `.title` 自定义视图去抢顶部空间，也不把账号按钮挤到右侧工具栏）。
     - *`regular` 兜底优先级*：若实际验证在 `regular` + `sidebarAdaptable` 下 `ToolbarTitleMenu` 无法附着到默认左侧标题，则回退为 `ToolbarItem(placement: .topBarLeading)` 的原生 `Menu`（24×24 头像 + handle，不含自定义圆形箭头）。
   - **iPhone Duo 竖向边缘工具栏（iOS 27.1+ 且 `toolbarVerticalEdge != nil`）**：
     - 参照 `ProfileScreen` / `MangaDetailScreen` 约定，省略 `ToolbarItem(placement: .title)` 与 `ToolbarTitleMenu`（防止在 Duo 竖向控件旁额外多出一条横栏）。
     - 在 `ToolbarItem(placement: .primaryAction)` 放置一个紧凑的圆形头像 `Menu` 按钮（28×28 `AvatarView`，当 `otherUnread > 0` 时在右上角叠加 8pt 系统强调色小圆点，带描边防融入背景），提供完整无障碍标签（选中账号 + 未读信息）。
4. **账号菜单内容（`ToolbarTitleMenu` 与 Duo 竖向 `Menu` 共享）**：
   - 遍历 `presenter.state.notifications`，每项使用 `Toggle(isOn:)`（原生勾选态标识当前账号）。
   - 主标题：`item.profile.handle.display`；图标：使用可靠的矢量平台图标 `Image(fontAwesome: item.profile.platformIcon.fontAwesomeIcon)`（避免 `UIMenu` 中异步网络头像加载空白/截断问题）；副标题（当 `item.badge > 0`）：本地化 `notification_unread_count`（如 `"3 unread"` / `"3 条未读"`）。
   - 无账号或仅单账号（`!canSwitchAccount`）时不渲染账号切换菜单。

### 5.2 列表内联 type 筛选条与平滑切换

1. **筛选条可见性与位置（防闪烁状态流）**：
   - 彻底移除 `NotificationScreen` 中原有的 `.safeAreaInset(edge: .top)`、`GeometryReader`、`filterSegmentsHeight`、`topContentInset` 以及 `.toolbar` 内的 `filterSegments`。
   - *账号选择状态流简化（已由工程师拍板）*：参照 `DiscoverScreen.swift`，移除冗余的本地 `@State selectedAccountStableKey` 与 `isSyncingAccountSelection`，账号菜单的选中态直接读取 `presenter.state.selectedAccountKey` 并在点击时直接调用 `presenter.state.setAccount(profile:)`。这样切换账号时不会出现 1–2 帧 `isSyncingAccountSelection == true` 导致的筛选条卸载再重插闪烁；当新账号的 `supportedNotificationFilters` 返回 `count <= 1` 时筛选条自然收起。
   - 抽离纯条件函数：`shouldShowFilterBar = !notificationItems.isEmpty && supportedFilters.count > 1`（**不再受 `canSwitchAccount` 与 `horizontalSizeClass` 限制**）。
   - 仅当 `shouldShowFilterBar` 为真时，通过 `@State private var filterAccessoryView = TimelineHostedAccessoryView()` 构造单个 `UITimelineCollectionViewAccessoryItem(id: "notification_filter_bar", view: filterAccessoryView)` 传入 `UITimelinePagingView` / `UITimelineCollectionView`。
2. **筛选条视觉样式（`NotificationFilterBar`）**：
   - 依据当前列数与时间线模式决定样式：`let style: FlareTabBarStyle = (isMultipleColumn || timelineDisplayMode != .plain) ? .pill : .underline`（与 `StatusDetailScreen` / `ProfileScreen` 保持一致）。
   - **`.pill` 样式（Card 模式或宽屏多列）**：
     - 横向 `ScrollView(.horizontal)`（隐藏滚动条），内含 `HStack(spacing: FlarePillTabMetrics.spacing)`；
     - 每个筛选按钮使用 `.flarePillTabLabel()` + `.flarePillTabRowItem()`（确保 ≥ 44×44pt 触控区域），选中项背景为 `FlarePillTabIndicator()`（配合 `matchedGeometryEffect` 平滑过渡，`reduceMotion` 时关闭位移动画仅淡入淡出）；
     - 水平边距：`isMultipleColumn ? TimelineHorizontalInsets.multiColumnGrid + FlarePillTabMetrics.spacing : FlarePillTabMetrics.edgeInset`，底部留白使胶囊条与首张卡片间距自然均匀。
   - **`.underline` 样式（Plain 单列）**：
     - 横向 `ScrollView(.horizontal)`，文本选中为 `.primary` + `.semibold`、未选中为 `.secondary`，底部 2pt `Color.accentColor` 胶囊下划线，容器底部加 1 条系统 `Divider()`。
   - 交互与无障碍：点击切换时触发轻触反馈（可选）并更新 `selectedFilter`，按钮设置 `.accessibilityAddTraits(isSelected ? .isSelected : [])`。
   - 随列表自然滚动（与 `StatusDetailScreen` 一致）；点击底部「通知」Tab 仍触发原有回顶，处于顶部时双击 Tab 触发下拉刷新。
3. **无闪烁平滑切换（`CollectionViewTimeline.swift` & `TimelinePagingView.swift`）**：
   - `NotificationScreen` 移除 `UITimelinePagingView` 上的 `.id(timelineKey)`。
   - 为 `UITimelinePagingView` 与 `UITimelineCollectionView` 增加透传参数：
     - `contentKey: AnyHashable? = nil`
     - `retainsScrollPositionOnContentSwitch: Bool = true`（默认值 `true` 完全兼容现有 `StatusDetailScreen`、`DiscoverScreen`）
     - `emptyState: TimelineEmptyState = .default`
   - 在 `UITimelineCollectionViewController.update(data:..., contentKey:..., retainsScrollPositionOnContentSwitch:...)` 中：
     - 当 `switchedContent == true` 且 `retainsScrollPositionOnContentSwitch == false` 时，不保留旧的 `retainedOffset`，清零 `minimumVerticalScrollDistance` 与 `pendingEffectiveContentOffsetYAfterSnapshot`，并将列表滚动位置平稳重置到顶部（`-collectionView.restingAdjustedTopInset`），同时重置初始刷新指示器抑制状态。
   - `NotificationScreen` 传入 `contentKey: timelineKey`、`retainsScrollPositionOnContentSwitch: false`，切换账号或 type 时既不销毁重建 Controller / 闪烁筛选条，又保证新列表从顶部开始浏览。

### 5.3 通知条目视觉优化

#### A. 通知顶部动作图标语义色（`StatusTopMessageUIView.swift` & `UIKitAppearance.swift`）
- 在 `StatusUIKitAppearance` 新增布尔属性 `usesSemanticMessageIconTint: Bool = false`（仅 `NotificationScreen` 通过环境值或参数开启为 `true`，确保普通时间线零回归），并纳入 `StatusUIKitAppearance.==` 与 `TimelineUIView.RenderSignature`。
- 新增纯映射 `UiIcon.notificationSemanticTintColor -> UIColor?`（基于系统动态语义色，自动适配深浅色与高对比度）：
  - `.like`, `.heart` → `.systemPink`
  - `.favourite` → `.systemOrange`
  - `.retweet` → `.systemGreen`
  - `.reply`, `.comment`, `.mention`, `.chatMessage` → `.systemBlue`
  - `.follow` → `.systemIndigo`
  - `.quote` → `.systemTeal`
  - `.poll` → `.systemPurple`
  - 其余图标（`.pin`, `.edit`, `.notification`, `.info` 等）→ `nil`（沿用现有次级/主色）。
- 在 `StatusTopMessageUIView.configure(...)` 中，当启用语义色且映射非空时，将 `iconView.tintColor` 设为该语义色；文字颜色保持现有柔和层级，突出图标快速扫读能力而不喧宾夺主。

#### B. 聚合通知视图重构（`UserListUIView.swift`）
`UiTimelineV2.UserList` 仅用于通知页（Bluesky 点赞/转发/关注聚合、XQT 聚合通知与关注、VVO 点赞）。重构其布局，彻底移除 280pt 边框 `UserChipView` 与 1px 实线引用框：

1. **用户区域（`users` 非空时）**：
   - **单用户（`users.count == 1`）**：
     - 直接渲染紧凑的无边框单行用户视图（`UserCompatUIView`，与单用户通知风格一致，可整行点击跳转用户主页），不再套 280pt 固定宽外框。
   - **多用户（`users.count > 1`）**：
     - 渲染紧凑横向可滚动头像条：每个头像为 `AvatarUIView`（基准 32pt，随 `appearance.preferredContentSizeCategory` 按比例缩放并遵循 `appearance.avatarShape`），间距 `8pt`，每个头像独立支持点击跳转对应用户主页，并设置该用户的 `accessibilityLabel`（用户名 + handle）。
     - **避免重复的参与者摘要行**：当 `data.message?.user == nil` 且 `data.message?.type` 为 `Localized`（如 Bluesky 聚合通知，顶部 `StatusTopMessageUIView` 仅显示「赞了你的帖子」而未含人名）时，在头像条下方补一行紧凑摘要（如「Alice、Bob 等 5 人」/ `"Alice, Bob and 3 others"`，单行截断，`.subheadline` 加粗主色）；当顶部 `message` 已包含用户或为 `Raw` 完整句子（如 XQT、VVO）时，**不重复渲染摘要行**。
2. **目标原帖预览（`data.post` 非空时）**：
   - `quoteContainer` 去掉生硬的 `1px` `UIColor.separator` 实线边框，改为：
     - `backgroundColor = .tertiarySystemFill`（在 Card 的 `.secondarySystemGroupedBackground` 与 Plain 的 `.systemBackground` 上均具备自然的深浅色层次）；
     - 极淡细描边：`layer.borderWidth = 1.0 / UIScreen.main.scale`、`UIColor.separator.withAlphaComponent(0.25)`（随 `traitCollectionDidChange` / `registerForTraitChanges` 动态更新）；
     - `layer.cornerRadius = StatusQuoteLayout.cornerRadius`、`layer.cornerCurve = .continuous`。
   - 保留 `StatusUIKitView`（`isQuote: true, forceHideActions: true`）以及完整的手动高度计算（`timelineHeight(for:)`、`prepareForFitting(width:)`）与池化回收（`prepareForPoolRemoval()`、`performLightweightPoolCleanup()`、`performDeferredPoolCleanup()`）。

### 5.4 原生上下文空状态（`ListEmptyUIView.swift` & `CollectionViewTimeline.swift` & `NotificationScreen.swift`）

1. 新增不可变配置值类型 `TimelineEmptyState: Equatable`：
   - `systemImage: String`
   - `title: String`
   - `subtitle: String?`
   - 静态默认 `.default` 保持现有行为（`"questionmark.text.page"` + `list_empty_title`、`subtitle: nil`），所有其他列表零变化。
2. 升级 `ListEmptyUIView`：
   - 当传入自定义 `TimelineEmptyState`（非 `.default`）或统一使用 iOS 17 原生 `UIContentUnavailableView` 时，通过 `UIContentUnavailableConfiguration.empty()` 配置 SF Symbol 图标、标题与副标题文本，获得系统级的排版、深浅色、动态字体与无障碍支持（保留 `.default` 的外观或统一采用 `UIContentUnavailableView` 且视觉保持兼容）。
   - `UITimelineCollectionViewController` 持有 `emptyState: TimelineEmptyState = .default`；当 `emptyState` 变化且当前处于 `.empty` 状态时，重新配置 `Self.emptyID` cell，确保在两个空筛选 Tab 间切换时图标与文案即时更新。
   - 由于 `Self.emptyID` 位于 `sectionAccessories` 下方，筛选条始终停留在顶部可见，下拉刷新在空状态下也持续可用。
3. `NotificationScreen` 的空状态映射（纯函数 `NotificationEmptyState.resolve(hasAccounts:filter:)`）：
   - `hasAccounts == false`：图标 `"bell.slash"`，标题 `notification_empty_no_accounts_title`，副标题 `notification_empty_no_accounts_subtitle`。
   - `.all`（或 `nil`）：图标 `"bell.slash"`，标题 `notification_empty_all_title`，副标题 `notification_empty_all_subtitle`。
   - `.mention`：图标 `"at"`，标题 `notification_empty_mention_title`，副标题 `notification_empty_mention_subtitle`。
   - `.comment`：图标 `"bubble.left.and.bubble.right"`，标题 `notification_empty_comment_title`，副标题 `notification_empty_comment_subtitle`。
   - `.like`：图标 `"heart"`，标题 `notification_empty_like_title`，副标题 `notification_empty_like_subtitle`。

---

## 6. 留给实现者决定的细节（Left to the Builder）

- 具体的 Swift 文件拆分方式（例如将 `NotificationHeaderPresentation`、`NotificationEmptyState`、`NotificationFilterBar` 留在 `NotificationScreen.swift` 还是拆出独立的 `NotificationPresentation.swift` 以便 `iOSTests` 零依赖引用——推荐拆出纯逻辑文件加入 `iOSTests`）。
- 筛选条切换时是否加轻量 `UISelectionFeedbackGenerator` 触感反馈、以及 `matchedGeometryEffect` 命名空间细节。
- 多人头像条的具体最大展示个数（如展示全部可横滑或上限 12 个 + `+N` 气泡）与头像缩放系数微调。
- `regular` 宽屏 + `sidebarAdaptable` 下 `ToolbarTitleMenu` 在真实模拟器上的表现验证（如系统不支持直接附着左侧标题则按 5.1 约定采用 `.topBarLeading` 原生 `Menu`）。
- 本地化字符串的具体中文/英文润色及复数格式（String Catalog plural variation）。

---

## 7. 验证计划（Verification Plan）

1. **单元测试（`iOSTests`）**：
   - `NotificationHeaderPresentation`：覆盖无账号、单账号（0 未读 / N 未读）、多账号（当前账号未读 / 其他账号未读 / 全 0）、Duo 竖向工具栏（`toolbarVerticalEdge != nil`）与常规横栏分支。
   - `NotificationFilterVisibility`：验证单账号多筛选（`canSwitchAccount == false` 且 `supportedFilters.count > 1`）时筛选条可见；无账号或仅 `<= 1` 个筛选时隐藏。
   - `NotificationEmptyState`：覆盖无账号与 4 种 `NotificationFilter` 的图标与文案键映射。
   - `StatusTopMessageSemanticTint`：覆盖各语义图标映射与默认降级。
2. **控制器 / UIKit 布局测试（`TimelineControllerTests`）**：
   - `UserListUIView` 在单用户、多用户、有无原帖引用下的高度计算与复用回收（`prepareForPoolRemoval` / `performDeferredPoolCleanup`）无崩溃、无高度为 0。
   - `UITimelineCollectionViewController` 在 `retainsScrollPositionOnContentSwitch == false` 时切换 `contentKey` 正确回到顶部，且 `emptyState` 变更时刷新空态展示。
3. **编译与真机/模拟器走查**：
   - 运行 `xcodegen`（若修改 `project.yml`），通过 `xcodebuild` 构建 `iOS` 并运行 `iOSTests` 与 `TimelineControllerTests`。
   - 在 iPhone（Compact）、iPad / Duo 展开（Regular）与 Card / Plain 两种时间线外观下核对导航栏、账号切换、筛选条、聚合通知与空状态。
