# 架构概览

单模块（`:app`）Android 应用，代码命名空间 `info.free.scp`，安装包名 `info.free.scp.reader`。只支持 Android 12（API 31）以上，面向手机和平板。

```
MainActivity ─ ScpApp ─ AppScaffold（底栏 / 侧边栏）─ NavDisplay
                                                        │
        各页面 Composable ── ViewModel / produceState ── data/* 仓库 ── Room、Retrofit、偏好
```

## 1. 包结构

源码位于 `app/src/main/java/info/free/scp/`。

| 包 | 内容 |
| --- | --- |
| 顶层 | `MainActivity`（唯一的 Activity，处理启动画面和外部链接）、`ScpApplication`、`Startup`（冷启动工作）、`ScpWidgetProvider` |
| `ui/nav` | `Route` 与 `Tab`、每个标签页一条返回栈的 `Navigator`、宽屏双栏 `ListDetailScene` |
| `ui/reader` | 阅读页：`ReaderScreen`、`ReaderWebView`、`ReaderHtml`、栏、面板、评论、长图、Wikidot 登录 |
| `ui/home`、`browse`、`library`、`tag`、`user` | 首页，目录/搜索/榜单/随机，书架，标签，我的/设置/本地数据/草稿/发现 |
| `ui/common`、`ui/theme` | 共用组件、弹窗、文档操作；配色、字体、形状 |
| `data/catalog` | 目录、标签、上下篇、标题和正文搜索。SQL 集中在 `CatalogSql` |
| `data/detail` | 正文（本地优先）、评论 |
| `data/reading` | 收藏、已读、待读、历史、阅读位置 |
| `data/feed`、`discover`、`draft` | 最近更新和榜单、游戏和传送门、草稿 |
| `data/update`、`backup` | 数据 Release 下载与合并、个人数据备份与恢复 |
| `data/settings` | `AppSettings`：界面与阅读设置，`StateFlow` 是唯一数据源 |
| `db`、`bean`、`service`、`util` | Room 数据库、实体与 DTO、网络客户端、工具 |

## 2. 启动

`ScpApplication` 只启动 `Startup.run`，恢复备份、安装或更新目录库都在 IO 线程进行，界面先显示。仓库在 `Startup.await()` 之后才打开数据库，避免和文件替换抢时间。首帧之后主线程空闲时预建一个 WebView（`WebViewPool`）。

Activity 自己处理旋转、分屏、折叠和日夜切换（见 Manifest 的 `configChanges`），所以阅读中的 WebView 不会重建。

## 3. 导航与自适应布局

- 使用 Navigation 3。`Navigator` 为首页、目录、书架、我的各保存一条返回栈，进程被杀后可恢复。
- 宽度 ≥ 600dp 用侧边栏，否则用底栏；手机上只有标签页根部显示底栏。
- 宽度 ≥ 840dp 时，`Route.pane` 为 `LIST` 的页面在左侧占 380dp，阅读页在右侧。放大阅读页只是把列表收窄到 0，不重建页面。
- 新页面：在 `Routes.kt` 加 `Route`，在 `ScpApp.kt` 注册，再决定它的 `pane`。
- 外部入口：中分站链接（需在系统设置里允许打开）、其他应用分享来的文字、桌面小部件，都经 `MainActivity` 转成 `Route.Reader`。

## 4. 阅读页

- `ReaderWebView` 自己滚动并铺满屏幕，Compose 的栏盖在上面，长文滚动不触发正文布局。
- `ReaderHtml.compose` 拼出整页 HTML，颜色、字号、行距、栏高写成 CSS 变量。样式和脚本在 `assets/reader/`，由 `shouldInterceptRequest` 在 `/__reader/` 下提供。页面 origin 是中分站，因此相对链接和图片正常。
- 脚本通过 `addWebMessageListener("scpReader")` 发消息，只接受该 origin 的主框架。调整排版时只改 CSS 变量，不重新加载。
- 应用动作用 `scp-reader://` 链接（标签、上下篇），其余链接由 `readerLinkTarget` 判断是打开文档还是交给浏览器。
- `frame.css` 是应用自己的部分（页眉、页尾、浮窗），`reader.css` 是统一样式。原版样式不加载 `reader.css`，改用原站页面里的 `<style>`（`AuthorStyles` 取回并缓存），并搭出 Wikidot 的外层结构；`reader.js` 此时只做交互，不改结构。
- `reader.js` 给项目信息、收容措施、对话、涂抹等结构加类名，只包裹，不改文字。长文切成若干 `.r-sec`，屏幕外的由 `content-visibility` 跳过排版，空闲时再逐段量出实际高度，进度才准确。
- `ArticleLoader` 在内存里保留最近几篇和处理好的正文，并预取下一篇。图片、字体、样式表经 `ReaderResources` 走 `MediaCache`，和图片查看器共用一份磁盘缓存。
- 性能数据和测量方法见[阅读页性能](reader-performance.md)。
- 两栏随滚动收起和展开的规则在 `ReadingBarsPolicy`，进度换算在 `ReadingScroll`，都是纯逻辑，有测试。
- 阅读位置存为“比例|时间|锚点”，换字号或换设备宽度后仍能回到原段落。
- 渲染进程被系统回收时重新加载当前文章，应用不会跟着崩溃。
- 网页模式直接打开原站，原站页面由 WebView 自动加深。

## 5. 数据流

- **目录**：内置库可离线使用，见[数据库](database.md)。旧目录库没有 `scp_page`、`scp_tag` 表时自动退回只用 `scps`。
- **正文**：先查本地正文库，没有就由 `SitePage` 解析中文站的页面，标题、标签和作者样式一起取到。只有中文站返回 404 才算“页面不存在”；页面在但正文为空（成人内容警告页等）时提示改用网页模式。
- **正文搜索**：把正文库按 rowid 切片并行扫描，边扫边出结果。不建索引，不占额外空间。
- **评论**：直接解析中分站讨论区，需要登录 Wikidot。登录在应用内网页完成，Cookie 存在 `credentials` 偏好，不进入备份。
- **最近更新、榜单**：`FeedRepository` 解析中文站的列表页，只能联网获取。

### 用到的中文站页面

应用没有自己的后端，也不使用原项目的接口。中文站改版时，要改的是 `SitePage`、`FeedParser`、`CommentParser` 和 `AuthorStyle.parse`。

| 页面 | 用途 |
| --- | --- |
| `/{文章}` | 正文、标题、标签、作者样式、讨论区入口 |
| `/most-recently-created-cn`、`/most-recently-created-translated` | 首页最近原创、最近翻译，最近更新 |
| `/top-rated-pages` 及其分类 | 榜单 |

离线数据包仍来自 SCP-Spider 的数据发布，见[构建与发布](build-and-release.md)。

## 6. 主题

配色、字体和形状都在 `ui/theme/Theme.kt`，页面只用 `MaterialTheme` 取色。日夜模式通过 `UiModeManager.setApplicationNightMode` 设置，启动画面、小部件之外的所有界面一起切换。可选跟随壁纸取色。

`res/values*/colors.xml` 只供启动画面、图标和小部件使用。

## 7. 弹窗选型

组件在 `ui/common/Dialogs.kt`。

| 场景 | 组件 |
| --- | --- |
| 确认，尤其是删除、清空、覆盖 | `ScpConfirmDialog(destructive = true)` |
| 输入文字 | `ScpInputDialog` |
| 从列表里选一个去执行 | `ScpActionSheet` |
| 按钮旁的短菜单 | `ScpDropdownMenu` + `ScpMenuItem` |
| 操作后的反馈 | `LocalSnackbar`；要离开应用时用 Toast |

## 8. 偏好文件

| 文件 | 内容 |
| --- | --- |
| `read_settings` | `AppSettings` 的全部设置。`detail_text_size`、`detail_hanz_type`、`hide_finished_article` 沿用旧版的键和格式 |
| `reading_positions` | 阅读位置 |
| `level` | 代号、职业、编号、积分 |
| `app` | 旧版遗留，只用来迁移登录信息 |
| `credentials` | Wikidot 登录信息，不备份 |
| `data_updates` | 数据更新状态、仅 Wi-Fi 下载 |
