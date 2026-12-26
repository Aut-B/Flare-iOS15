# Android & Desktop 通知页 Material 3 Expressive 重构设计文档

## 1. 背景与目标

Android 端 [NotificationScreen.kt](../../../app/src/main/java/dev/dimension/flare/ui/screen/home/NotificationScreen.kt) 此前仍沿用旧式 M3 控件：多账号将下划线 `SecondaryScrollableTabRow` 直接塞进 `FlareTopAppBar`，`type` 筛选使用静态不可滚动的 `FilterChip`（宽屏时与账号 Tab 挤在同一行），空状态使用通用文件图标；共享 `compose-ui` 层的 [UiTimelineComponent.kt](../../../compose-ui/src/commonMain/kotlin/dev/dimension/flare/ui/component/status/UiTimelineComponent.kt) 中聚合通知 `UserListContent` 使用 `256dp` 横滑卡片与 `1dp` 实线边框引用框，`TopMessageComponent` 动作图标全为单色灰。

本次调整在不改动 Kotlin 共享 Presenter 的前提下，使 Android 通知页对齐 Flare 已有的 Material 3 Expressive 体系（并同步打磨 Android 与 Desktop 共享的通知条目渲染）。

## 2. 方案演进与决策

- **初版方案 A（已实机试跑后精简）**：`FlareLargeFlexibleTopAppBar` + 右上角头像胶囊弹 `ModalBottomSheet`。实机评估认为大标题与用户名占用过多首屏高度。
- **最终方案（采纳）**：
  1. **紧凑顶栏 + 与首页一致的自适应账号切换规则**：回归与 `HomeTimelineScreen` 一致的紧凑 `FlareTopAppBar`（滚动策略跟随 `bottomBarBehavior`）：
     - 账号数量较少时（手机 `<= 3`、宽屏 `<= 6`）：顶栏直接展示可横滑的 M3E 形变 `ToggleButton` 账号胶囊（未选 `12dp` 圆角 → 选中形变为全圆角 + `secondaryContainer` 高亮，带头像与未读 `Badge`）；
     - 账号数量较多时（手机 `> 3`、宽屏 `> 6`）：参考 iOS `NotificationAccountsMenu` 与首页 `HomeTabDropdown`，自动收拢为紧凑胶囊触发器 + `FlareDropdownMenu` 下拉菜单（含各账号头像、未读数与勾选态）；
     - 单账号时：紧凑显示「通知」标题（有未读时附带小徽标）。
  2. **Connected `ToggleButton` 类型筛选组**：统一置于列表顶部（`StaggeredGridItemSpan.FullLine`），使用 `ButtonGroupDefaults.ConnectedSpaceBetween` 首/中/尾形变圆角 + 图标 + `labelLargeEmphasized`（手机 ≤ 2 项等宽、多项可横滑、宽屏不强行拉满），切换账号或筛选自动回顶。
  3. **上下文 M3E 空状态**：按无账号 / 全部 / 提及 / 评论 / 喜欢展示 `secondaryContainer` 圆角图标容器 + `titleMediumEmphasized` 标题 + 说明 + `FilledTonalButton` 刷新按钮。
  4. **Android & Desktop 共享通知条目打磨（`compose-ui`）**：
     - `UserListContent`：单人直接无框展示 `CommonStatusHeaderComponent`；多人展示可点紧凑头像条 + 非重复汇总文案（`notification_actor_summary_one_other` / `notification_actor_summary_others`）；引用帖改为柔和 `cardAlt` 填充圆角容器，去掉 `1dp` 实线边框。
     - `TopMessageComponent`：通过 opt-in `LocalUseSemanticNotificationIcons` 在 Android 与 Desktop 通知页启用点赞/转发/提及/关注/投票语义色（不影响普通时间线）。

## 3. 验证策略

- `NotificationScreenPolicyTest`：验证紧凑/宽屏账号下拉阈值边界。
- `NotificationScreenContentTest`（Android 仪器化 Compose UI 测试）：覆盖少账号内联切换、多账号下拉菜单展开与切换、单账号标题与 Connected 筛选交互、上下文空状态与刷新按钮、聚合 `UserListContent` 多人头像点击与汇总文案。
- `:desktopApp:compileKotlin`：验证共享 `compose-ui` 与 Desktop 通知页编译通过。
