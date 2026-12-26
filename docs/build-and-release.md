# 构建与安装

## 环境

| 项 | 要求 |
| --- | --- |
| JDK | 17 或更高，推荐 21 |
| Android SDK | `platforms;android-37.2`（Compose 1.13 要求 compileSdk 37.1 以上） |
| Gradle | 使用仓库自带的 wrapper |

`local.properties` 写 `sdk.dir=<Android SDK 路径>`，除此之外不需要任何私有文件。用 Android Studio 打开时会自动生成。

## 命令

```bash
./gradlew :app:assembleRelease                        # 自用安装包，开启 R8 和资源压缩
./gradlew :app:installDebug                           # 调试包，可与正式包共存
./gradlew :app:testDebugUnitTest :app:lintDebug       # 测试和 lint
./gradlew :app:testDebugUnitTest --tests '*ScreensTest' -Pscreenshots  # 主要页面截图
```

安装包在 `app/build/outputs/apk/release/app-release.apk`，只含 `arm64-v8a` 和 `x86_64`。截图在 `app/build/screenshots/`。

日常使用请装 release 包，debug 包没有经过 R8，滚动和启动都明显更慢。

依赖和插件的版本都在 `gradle/libs.versions.toml`，`app/build.gradle` 只引用名字。仓库地址集中在 `settings.gradle`。

## 自动检查

`.github/workflows/check.yml` 在推送和 Pull Request 时跑单元测试、lint 和 release 构建，三项各自独立，失败时可以下载报告。不需要任何密钥，因此那里构建的 release 包用的是临时的 debug 签名，只用来确认能编译，不保存安装包。

## 签名

没有配置密钥时，release 包用本机的 debug 密钥签名，可以直接安装，版本号带 `-local`（在“我的 → 关于”里能看到）。换一台电脑构建，签名就不同，无法覆盖安装。要长期使用，先生成一个自己的密钥并备份好：

```bash
keytool -genkeypair -v -keystore scp.jks -alias scp -keyalg RSA -keysize 4096 -validity 36500
```

再在仓库根目录写 `keystore.properties`。两个文件都已被 Git 忽略。

```properties
storeFile=scp.jks
storePassword=……
keyAlias=scp
keyPassword=……
```

要把安装包发给别人时加上 `-Pdistribution`，没有配置密钥就会停下，不会误发 debug 签名的包：

```bash
./gradlew :app:assembleRelease -Pdistribution
```

## 从原版迁移数据

安装包名是 `info.free.scp.reader`，与原版 `info.free.scp` 并存。在原版“我的 → 本地数据”里创建备份，再在本应用同一位置恢复，收藏、已读、待读、历史、草稿和积分都会过来。离线正文需要重新下载。

## 版本与内置目录

版本号在 `app/build.gradle`。要换内置目录，同时替换 `assets/scp_category_v2.db` 和由它的 `spider_meta` 生成的 `assets/scp_category_v2.meta.json`，已安装的应用下次冷启动时按导出时间升级。

## 数据 Release

- App 优先从 R2 获取清单（`https://scp-data.zhufree.fun/latest/manifest.json`）和资产（`https://scp-data.zhufree.fun/<release_tag>/<name>`）。连接、响应或校验失败时回退到 [GitHub Release](https://github.com/zhufree/SCP-Spider/releases/latest/download/manifest.json)。GitHub 的资源重定向限同仓库带标签的清单及 `release-assets.githubusercontent.com`、`objects.githubusercontent.com` 两个资源域名。全程使用 HTTPS。
- 每次发布先上传两边的同一套 `db-YYYYMMDD-N` 资产，再同步更新两边的固定清单并清除 R2 旧清单缓存。App 直接采用有效的 R2 清单，能否发现新版本取决于两个入口同步发布。资产 `release_tag` 须等于清单的 `tag`，复用正文块时保留其原始 `part_export_id`。
- 清单上限 64 KiB，目录和正文块的压缩包与原始库分别限 50 MiB、200 MiB。压缩包和原始库均校验大小与 SHA-256。安装正文块需原始大小的三倍加 50 MiB 可用空间。
- `parts_version` 描述分块规则，独立于 `manifest_version` 和 `contract_version`。版本 2 使用 `scp-en`（英文 SCP）、`tales-cn`（中文故事）、`scp-cn`（中文 SCP）、`creative`（英文故事与其他创作）和 `library`（资料、竞赛与国际分部）。Android 按清单提供的顺序逐块安装，跳过本地 `parts_version` 和 `content_digest` 均匹配的块。重试只补仍需安装的块，取消时完成已经开始的合并事务。

## 游戏与传送门数据

`remote/discover/discover.json` 是两个页面共用的版本 1 清单。Gradle 直接将此文件打包为 `assets/discover.json`。线上清单位于 `https://scp-data.zhufree.fun/app/discover.json`，图片位于同域的 `/app/images/`。

更新 `remote/discover/` 时，新图片的文件名加上内容摘要，更新 JSON 中的图片地址，并提升 `updated_at`。在仓库根目录用 Wrangler 先上传新图片，再上传 JSON。`R2_BUCKET` 填该域名对应的桶名，`IMAGE_NAME` 填新图片文件名，`IMAGE_TYPE` 填与该文件格式一致的 MIME 类型：`.png` 填 `image/png`，`.jpg`/`.jpeg` 填 `image/jpeg`，`.webp` 填 `image/webp`，`.gif` 填 `image/gif`，其他格式填对应的 `image/*` 类型。上传多张图片时，逐张设置 `IMAGE_NAME` 和 `IMAGE_TYPE`。[Wrangler R2 命令参考](https://developers.cloudflare.com/r2/reference/wrangler-commands/)

```bash
wrangler r2 object put "$R2_BUCKET/app/images/$IMAGE_NAME" --remote \
  --file "remote/discover/images/$IMAGE_NAME" --content-type "$IMAGE_TYPE" \
  --cache-control "public, max-age=31536000, immutable"
wrangler r2 object put "$R2_BUCKET/app/discover.json" --remote \
  --file remote/discover/discover.json --content-type application/json \
  --cache-control no-cache
```

## 图标

启动图标是自适应图标（`mipmap-anydpi/ic_launcher.xml`），支持系统主题图标。前景 `drawable-nodpi/ic_launcher_foreground.png` 由 `tools/make_adaptive_icon.py` 从原图生成。
