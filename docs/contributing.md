# 开发约定

## 代码

- 页面通过 `data/*` 的仓库读写数据，不直接碰 DAO 和 `SharedPreferences`。
- 页面用 `MaterialTheme` 取色，优先复用 `ui/common` 的组件。改动后同时看手机、平板、日间、夜间四种截图。[架构](architecture.md)
- 界面只有中文，文案直接写在代码里。系统需要引用的（应用名、小部件）放 `strings.xml`。
- 修改偏好键或类型时兼容已有值。
- 修改 Room 表结构时，提升版本、提供 `Migration`、提交 `app/schemas/` 下的 JSON，并更新[数据库文档](database.md)。改备份格式时要能恢复旧备份。
- 目录查询写在 `CatalogSql`，用内置库实测（`CatalogSqlTest`）。

## 测试

JVM 测试在 `app/src/test`。

- `ScreensTest` 用真实的应用和内置目录走一遍手机与平板布局，可以输出截图。JVM 上的 WebView 没有内容。
- 改动阅读页脚本或样式、长图、登录、备份恢复、小部件时，还要在真机上看一遍。

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleRelease   # 改了依赖、资源或 R8 规则时
```

推送后 GitHub Actions 会把这三项再跑一遍，见[自动检查](build-and-release.md#自动检查)。

提交信息用 `feat:`、`fix:`、`refactor:`、`docs:` 前缀，一次提交只做一件事。

## 数据与内容

目录与正文由 SCP-Spider 从 SCP 基金会中文站抓取，本仓库只携带内置目录库。[数据 Release](build-and-release.md#数据-release)

站点内容使用 CC BY-SA 3.0 许可，应用代码使用 MIT 许可。[LICENSE](../LICENSE)
