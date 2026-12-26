# SCP Android

SCP 基金会中文站的第三方 Android 阅读客户端，为自用的手机和平板重做。需要 Android 12 以上。[SCP 基金会中文站](http://scp-wiki-cn.wikidot.com)

## 功能

- 手机单栏、平板双栏：左边列表，右边阅读。日夜主题跟随系统，也可跟随壁纸取色。
- 按分类、标签、榜单浏览，按编号、标题或正文搜索，随机阅读。
- 在线或离线阅读。可调字号、行距、字体和行宽，有目录、页内查找、看图、简繁转换，自动记住阅读位置。
- AI 功能（需要自己的 API 密钥，支持 Anthropic、OpenAI、Gemini 的接口，思考强度可调）：用一句话描述找文章；解读正在读的文章，每条结论都附原文，在本机核对，点一下就能跳到原处。
- 收藏夹、已读、待读、历史、草稿都保存在本地，支持备份与恢复，可导入原版的备份。
- 登录 Wikidot 后可看评论。支持长图分享、桌面小部件，以及从其他应用打开中分站链接。

## 构建

装好 JDK 17 以上和 `android-37.2` SDK Platform，在 `local.properties` 里写 `sdk.dir`，然后：

```bash
./gradlew :app:assembleRelease
```

安装包在 `app/build/outputs/apk/release/app-release.apk`。签名和迁移原版数据见[构建与安装](docs/build-and-release.md)。

## 数据库与数据来源

- **目录库** `scp_category_v2.db` 随 APK 内置，可在「我的 → 本地数据」的「数据更新」中安装新版目录。
- **正文库** `scp_detail_v2.db` 可在「我的 → 本地数据」的「正文分块」中全部下载或按块安装。
- **用户库** `scp_info.db` 保存收藏、已读、待读、浏览历史和草稿。
- SCP-Spider 从中文站抓取目录和正文，将更新清单、目录库和正文块放在同一个数据 Release 中。[最新数据 Release](https://github.com/zhufree/SCP-Spider/releases/latest) · [数据发布契约](docs/build-and-release.md#数据-release)

## 文档索引

| 文档 | 内容 |
| --- | --- |
| [架构](docs/architecture.md) | 包结构、导航、阅读页、数据流 |
| [阅读页性能](docs/reader-performance.md) | 渲染改动前后的数据和测量方法 |
| [正文搜索性能](docs/search-performance.md) | 搜索耗时，以及为什么不建索引 |
| [优化报告](docs/optimization-report.md) | 2026 年 12 月的改动、数据和待真机验证的项目 |
| [数据库](docs/database.md) | 表结构、迁移和数据来源 |
| [构建与安装](docs/build-and-release.md) | 环境、签名、数据迁移、数据 Release |
| [开发约定](docs/contributing.md) | 代码与测试约定 |

## 许可

SCP 中文站文档使用 CC BY-SA 3.0 许可。应用代码使用 MIT 许可。[LICENSE](LICENSE)
