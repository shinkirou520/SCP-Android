# 阅读页基准与检查

在 Chromium 里加载应用实际拼出的 HTML，量性能、截图、检查功能。需要 Node 和 Playwright（带 Chromium）。电脑上的数字只用来比较改动前后，不代表手机。

## 准备

1. 建一个样本目录，放入 `文章名.html`（中文站页面原样保存，例如 `curl -L https://scp-wiki-cn.wikidot.com/scp-173 -o scp-173.html`）。样本是别人的文章，不要提交。
2. 导出 HTML：

   ```
   ./gradlew :app:testDebugUnitTest --tests '*ReaderExportTest' -PreaderSamples=样本目录
   ```

   结果在 `样本目录/html/`，每篇有 `-day`、`-night`、`-original`；`timing.csv` 是繁简转换和拼接的耗时。

## 使用

```
node bench.js --html=样本目录/html --runs=3 --mode=day,night --out=结果.json scp-7000 scp-173
node bench.js --html=样本目录/html --shots=截图目录 --mode=day --device=phone,tablet scp-173 scp-049@2600 scp-4000@.r-say
node check.js --html=样本目录/html --mode=night --device=phone scp-7000 scp-5000
```

- `--assets=目录` 换用另一份样式和脚本，用来量旧版本。脚本按 `js/` 目录拼接，没有这个目录时用 `reader.js`。
- `--net=目录` 存放图片等外部资源。第一次从网络取，之后都从磁盘回放，前后两次的条件才相同。
- `文章名@位置`：滚动到像素或选择器处再截图。
- `--load`：只测打开，不滚动；快很多，适合加大 `--runs`。首屏数据波动大，至少测 7 次。
- `--warm`：先打开应用预热用的那一小段（`html/_warm.html`），再打开文章，接近应用里的情形。
- `--settle=毫秒`：打开后等一会儿再滚动，默认立刻滚动。
- `bench.js` 用 4 倍 CPU 降速。测量时不要同时跑别的程序。
- `check.js` 检查：文字与原文一致、不撑宽也不裁切、目录跳转、阅读位置恢复、页内查找，并列出对比度低于 2.5 的文字。
