# 架构概览

单模块（`:app`）Android 应用，代码命名空间 `info.free.scp`，安装包名 `info.free.scp.reader`。只支持 Android 12（API 31）以上，面向手机和平板。

```
MainActivity ─ ScpApp ─ AppScaffold（底栏 / 侧边栏）─ NavDisplay
                                                        │
        各页面 Composable ── ViewModel / produceState ── data/* 仓库 ── Room、OkHttp、偏好
```

## 1. 包结构

源码位于 `app/src/main/java/info/free/scp/`。

| 包 | 内容 |
| --- | --- |
| 顶层 | `MainActivity`（唯一的 Activity，处理启动画面和外部链接）、`ScpApplication`、`Startup`（冷启动工作）、`ScpWidgetProvider` |
| `ui/nav` | `Route` 与 `Tab`、每个标签页一条返回栈的 `Navigator`、宽屏双栏 `ListDetailScene` |
| `ui/reader` | 阅读页（见[第 4 节](#4-阅读页)）、AI 解读面板 `Analysis*`、评论、长图、Wikidot 登录 |
| `ui/home`、`browse`、`library`、`tag`、`user` | 首页，目录/搜索/榜单/随机，书架，标签，我的/设置/本地数据/草稿/发现 |
| `ui/common`、`ui/theme` | 共用组件、弹窗、文档操作；配色、字体、形状 |
| `data/catalog` | 目录、标签、上下篇、标题和正文搜索。SQL 集中在 `CatalogSql` |
| `data/detail` | 正文（本地优先）、评论 |
| `data/reading` | 收藏、已读、待读、历史、阅读位置 |
| `data/feed`、`discover`、`draft` | 最近更新和榜单、游戏和传送门、草稿 |
| `data/update` | 数据 Release：`DataUpdates` 安排先后和取消，`ManifestStore` 取清单，`UpdateDownloads` 下载，`UpdateInstaller` 安装，`DataUpdateState` 是界面看到的状态 |
| `data/backup` | 个人数据备份与恢复 |
| `data/ai` | AI 功能：三种协议的客户端、密钥和设置、文章分析与引文核对、智能搜索。见[第 9 节](#9-ai-功能) |
| `data/settings` | `AppSettings`：界面与阅读设置，`StateFlow` 是唯一数据源 |
| `db`、`bean`、`service`、`util` | Room 数据库、实体与 DTO、网络客户端、工具 |

## 2. 启动

`ScpApplication` 只启动 `Startup.run`。冷启动的工作都在 IO 线程，分三步，各自就绪：

| 步骤 | 做什么 | 谁在等 |
| --- | --- | --- |
| 用户数据 | 恢复待导入的备份，迁移旧设置 | 整个界面（`Startup.ready`），启动画面最多留 600 毫秒 |
| 目录库 | 安装更新或内置目录 | 目录、搜索、首页的目录部分（`awaitCatalog`） |
| 正文库 | 安装整库、检查能否打开，和目录库同时进行 | 本地正文和正文搜索（`awaitDetail`） |

仓库在对应的一步完成之后才打开数据库，所以不会碰到正在替换的文件。某一步失败也算就绪：读取会得到空结果或改为联网，并提示用户。数据更新检查等三步都完成、再过 3 秒才做。每一步用了多久写在日志里：`adb logcat -s ScpStartup`。

首帧之后主线程空闲时预建一个 WebView（`WebViewPool`），并先排一小段中文，见[阅读页性能](reader-performance.md#预热-webview-值不值)。

Activity 自己处理旋转、分屏、折叠和日夜切换（见 Manifest 的 `configChanges`），所以阅读中的 WebView 不会重建。

## 3. 导航与自适应布局

- 使用 Navigation 3。`Navigator` 为首页、目录、书架、我的各保存一条返回栈，进程被杀后可恢复。
- 宽度 ≥ 600dp 用侧边栏，否则用底栏；手机上只有标签页根部显示底栏。
- 宽度 ≥ 840dp 时，`Route.pane` 为 `LIST` 的页面在左侧占 380dp，阅读页在右侧。放大阅读页只是把列表收窄到 0，不重建页面。
- 新页面：在 `Routes.kt` 加 `Route`，在 `ScpApp.kt` 注册，再决定它的 `pane`。
- 外部入口：中分站链接（需在系统设置里允许打开）、其他应用分享来的文字、桌面小部件，都经 `MainActivity` 转成 `Route.Reader`。

## 4. 阅读页

代码按职责分开：

| 文件 | 内容 |
| --- | --- |
| `ReaderScreen` | 摆放各部分：网页、栏、面板、弹窗 |
| `ReaderPageState` | 这一页的状态：滚动、目录、当前面板 |
| `ReaderPage`、`ReaderWebView`、`ReaderHtml`、`ReaderScript` | 网页容器、WebView、拼出 HTML、接起脚本 |
| `ReaderBars`、`ReaderActions`、`ReaderSidePanel`、`ReaderLinks` | 上下栏、收藏等操作、侧边面板、链接去向 |

- `ReaderWebView` 自己滚动并铺满屏幕，Compose 的栏盖在上面，长文滚动不触发正文布局。
- `ReaderHtml.compose` 拼出整页 HTML，颜色、字号、行距、栏高写成 CSS 变量。样式和脚本在 `assets/reader/`，由 `shouldInterceptRequest` 在 `/__reader/` 下提供。页面 origin 是中分站，因此相对链接和图片正常。
- 脚本在 `assets/reader/js/` 下按职责分成几个文件，由 `ReaderScript` 按文件名的顺序接成一个 `reader.js`，外面包一层函数，页面只请求一次。文件之间直接共用名字，新文件的编号决定先后。
- 脚本通过 `addWebMessageListener("scpReader")` 发消息，只接受该 origin 的主框架。调整排版时只改 CSS 变量，不重新加载。
- 应用动作用 `scp-reader://` 链接（标签、上下篇），其余链接由 `readerLinkTarget` 判断是打开文档还是交给浏览器。
- `frame.css` 是应用自己的部分（页眉、页尾、浮窗），`reader.css` 是统一样式。原版样式不加载 `reader.css`，改用原站页面里的 `<style>`（`AuthorStyles` 取回并缓存），并搭出 Wikidot 的外层结构；`reader.js` 此时只做交互，不改结构。
- `reader.js` 给项目信息、收容措施、对话、涂抹等结构加类名，只包裹，不改文字。长文切成若干 `.r-sec`，屏幕外的由 `content-visibility` 跳过排版，空闲时再逐段量出实际高度，进度才准确。
- `ArticleLoader` 把最近的文章和处理好的正文留在 `ReaderCache`。容量按设备内存定，按文字实际占用计算；本地正文安装、更新或删除后整个作废；系统内存紧张时减半或清空，同时交出备用的 WebView。
- 打开 3 秒后，读过四成或停留半分钟才准备下一篇（`Prefetch`）：先用本地正文，省电、省流量或用户关掉移动网络预加载时不联网，离开页面就取消。
- 图片、字体、样式表经 `ReaderResources` 走 `MediaCache`，和图片查看器共用一份磁盘缓存。
- 性能数据和测量方法见[阅读页性能](reader-performance.md)。
- 两栏随滚动收起和展开的规则在 `ReadingBarsPolicy`，进度换算在 `ReadingScroll`，都是纯逻辑，有测试。
- 阅读位置存为“比例|时间|锚点”，换字号或换设备宽度后仍能回到原段落。`ReadingPositions` 常驻内存，两秒内的更新合并成一次写入，超过 300 篇时淘汰最久没读的；离开页面或退到后台时，再向页面要一次最后的位置。
- 滚动位置、栏的显隐、AI 的流式输出和输入框里的字都变得很频繁，只在用到的那一小块里读，不能让 `ReaderScreen` 跟着重组。`RecompositionTest` 守住这一点。
- 渲染进程被系统回收时重新加载当前文章，应用不会跟着崩溃。
- 网页模式直接打开原站，原站页面由 WebView 自动加深。

## 5. 数据流

- **目录**：内置库可离线使用，见[数据库](database.md)。旧目录库没有 `scp_page`、`scp_tag` 表时自动退回只用 `scps`。
- **正文**：先查本地正文库，没有就由 `SitePage` 解析中文站的页面，标题、标签和作者样式一起取到。网页经 `SitePageSource` 下载，几处同时要同一页时只下载一次，都不要了才取消。只有中文站返回 404 才算“页面不存在”；页面在但正文为空（成人内容警告页等）时提示改用网页模式。
- **正文搜索**：把正文库按 rowid 切片并行扫描，边扫边出结果，凑够 500 条就停。不建索引，不占额外空间，理由和数据见[正文搜索性能](search-performance.md)。
- **评论**：直接解析中分站讨论区，需要登录 Wikidot。登录在应用内网页完成，Cookie 存在 `credentials` 偏好，不进入备份。
- **最近更新、榜单**：`FeedRepository` 解析中文站的列表页，只能联网获取。

### 用到的中文站页面

应用没有自己的后端，也不使用原项目的接口。中文站改版时，要改的是 `SitePage`、`FeedParser`、`CommentParser` 和 `AuthorStyle.parse`。

讨论串第二页起走网站自己的翻页接口 `/ajax-module-connector.php`，网址后面加 `/p/2` 返回的仍是第一页。先用登录状态取到第一页，才会去取后面几页。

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
| `credentials` | Wikidot 登录信息、AI 服务的密钥（加密）和设置，不备份 |
| `data_updates` | 数据更新状态、仅 Wi-Fi 下载 |

## 9. AI 功能

用户自己填写 API 密钥，应用直接向所选服务商发请求，没有中转。只有用户点了分析、发送、搜索、测试连接或打开模型列表才会联网。

### 协议

| 服务 | 接口 | 思考强度的写法 |
| --- | --- | --- |
| Anthropic | `/v1/messages` | 自适应思考加 `output_config.effort` |
| OpenAI | `/chat/completions`，兼容这一协议的第三方服务也能用 | `reasoning_effort` |
| Gemini | `/v1beta/models/{模型}:streamGenerateContent` | `thinkingLevel` |

每家服务一个文件，实现 `ProviderProtocol`：地址、认证、请求体、流式解析和模型列表。`AiProtocol` 只放共用部分并分派，`AiClient` 负责重试、取消和降档：查到的档位过时、被拒绝时逐档降低，并在结果里说明。接口字段变动时只改对应的那个文件。

读取和关闭响应都会碰网络，Android 上在主线程做会直接闪退。从界面发起的请求用 `Call.fetch`，它全程在 IO 线程；JVM 测试不会自己发现这类问题，由 `AiClientTest.neverTouchesTheNetworkOnTheCallingThread` 检查。

### 模型和思考档位

应用里不写模型名，也不按模型名判断能力。模型列表来自服务商的列表接口，选定的模型和查到的能力存成 `ModelInfo`。

| 服务 | 列表接口说明了什么 | 不足的怎么补 |
| --- | --- | --- |
| Anthropic | 支持哪些档位、输出上限、是否即将停用 | 不用补 |
| OpenAI | 只有名字 | 逐档试 |
| OpenRouter 等兼容服务 | 多数会列出 `supported_efforts` | 没列出的逐档试 |
| Gemini | 能不能思考、输出上限 | 能思考的逐档试 |

逐档试由 `AiClient.inspect` 完成：每档发一条最多输出 16 个 token 的请求，看是否被接受。OpenAI 协议会先发一个写错的档位，报错里列出可用写法就直接采用，服务商新增的档位也能认出来；写错也照收的服务标为“没法确认”。档位在代码里就是接口的原文字符串，`Effort` 只负责排序和中文名。

设置里存的是想要的强度，换到没有这一档的模型时取最接近的较低一档。

密钥用系统密钥库里的 AES 密钥加密后存进 `credentials`，接口地址也存在这里，恢复备份不会把密钥指向别的服务器。除了本机地址，只允许 HTTPS。

### 防止编造

模型说的话不能直接当结论，要过四关：

1. **只给资料**：`SourceText` 把正文拆成带编号的段落（折叠块和标签页里的也算），加上模型挑选的相关文章，一起交给模型。提示词要求只依据这些资料，资料里出现的命令一律当作文章内容。
2. **逐字核对**：每条结论都要附原文。`AnalysisFormat.parse` 在本机比对，只忽略标点、空白和全角半角。找不到原文、没有引文，或者出现资料里没有的文档编号、三位以上数字，都不算通过。
3. **第二次核对**：引文存在不等于能支持结论。再发一次请求，只给结论和对应的原文段落，由模型逐条判断。可以在设置里关掉。
4. **分开显示**：推测单独标明；没通过的收进“没有通过核对”，附上原因；追问时也不会把它们带回去。

界面上显示的原文取自本地正文，不是模型写的。“原文没有提到”这一类没有引文可以核对，界面上会注明。

“在文中查看”由 `reader.js` 的 `Reader.quote` 定位：按同样的规则比较文字，展开所在的折叠块，用 CSS Custom Highlight 标出，不改动页面结构。

### 浅度和深度

深浅由提示词决定，写在 `Reach` 里：`picking` 告诉模型怎么挑相关文章，`writing` 告诉它怎么写。读几篇由模型判断，应用不规定数量。

- **浅度**：立足于本文原文，不读就看不懂时才参考其他文章，只挑一轮。
- **深度**：全面分析，读过的文章里提到的文章会接着交给模型挑，直到它回答“无”。

`RelatedPicker` 收集文中链接或提到、并且目录里有的文章，连同提到它的原句、标签和摘要交给模型。模型只能回答候选的序号，并为每篇写理由。

### 用量

`AnalysisBudget` 给每次分析记一本账：提示词、要求、最近四轮问答、资料和回答要用的地方加起来，不能超过模型一次能读的长度（来自模型列表接口）。各家分词器不同，`Tokens` 按字数估算并留余量，中文每字算 1.2 个 token。接口没有说明长度时，本文最多约 40 万字，相关文章合计最多约 12 万字。

- 一段放不下就整段不放，不会超出；只有本文第一段就放不下时才截取开头。
- 放不下了就不再下载、也不再挑选相关文章。
- 用户可以在设置里限定相关文章篇数、往下找的层数、请求次数和 token 总量（`AiLimits`），默认都不限制。限定次数时先给写作和核对留出名额。
- 到了哪种上限、哪些没读，都写在结果下面。

### 边收边显示

网络线程只把收到的文字放进 `MutableStateFlow`，另一个协程最多每 120 毫秒取一次来解析，来不及处理的中间状态直接跳过。`AnswerReader` 只处理新写完的行，`SourceLibrary` 在一次分析里只建一个，被引用的文章整理一次后一直沿用。收完之后从头完整核对一遍，保存的是这次的结果。

### 分成多页的文章

本文和挑中的文章都读入全部分页。很多文章每页只链接到下一页，目录里的分页记录也偶有遗漏，所以 `ArticleAnalyst.whole` 先取目录记录和本页出现的分页链接，再顺着新读到的页继续找；从中间某页开始也能找齐。换个网址内容相同的页只留一份。页码的几种写法见 `ArticlePages`。

### 第二次核对

核对用的模型由用户单独选（`CheckModel`），可以来自另一家填过密钥的服务商。没有选时不核对，也不拿分析用的模型代替，结果里会写明。

### 智能搜索

1. 模型把描述翻译成目录能查的条件：标签（只认标签表里有的）、关键词、编号、范围。
2. 本地按条件查目录，越少见的条件分量越重，取前 60 篇。装了离线正文时也查正文。
3. 模型从候选里挑选并写理由。它只能回答候选的序号，所以不会出现不存在的文章。

分析记录按文章存在 `files/ai`，在 AI 设置里清除。
