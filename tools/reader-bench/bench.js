// 阅读页基准：在 Chromium 里加载应用实际拼出的 HTML，量首屏、滚动和内存，或者截图。用法见 README.md。
'use strict';
const { chromium } = require('playwright');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const args = Object.fromEntries(process.argv.slice(2).filter(a => a.startsWith('--')).map(a => a.slice(2).split(/=(.*)/s)));
const names = process.argv.slice(2).filter(a => !a.startsWith('--'));
const html = args.html;
const assets = args.assets || path.join(__dirname, '../../app/src/main/assets/reader');
// 和应用里的 ReaderScript 一样，把 js/ 下的几个文件接成一个；旧版本只有一个 reader.js
const script = () => {
  const folder = path.join(assets, 'js');
  if (!fs.existsSync(folder)) return fs.readFileSync(path.join(assets, 'reader.js'));
  return "(function () {\n'use strict';\n" + fs.readdirSync(folder).sort().map(name => fs.readFileSync(path.join(folder, name), 'utf8')).join('') + '})();\n';
};
const net = args.net || path.join(html, '../net');
const runs = +(args.runs || 3);
fs.mkdirSync(net, { recursive: true });

const DEVICES = {
  phone: { width: 412, height: 915, dpr: 2.625, cpu: 4 },
  tablet: { width: 900, height: 800, dpr: 2, cpu: 4 },
};
const SITE = 'https://scp-wiki-cn.wikidot.com/';

/** 外部资源第一次从网络取并存下来，之后都从磁盘回放，前后两次测量的条件才一样。 */
async function route(context, name, page, warm) {
  await context.route('**/*', async r => {
    const url = r.request().url();
    if (url === SITE + '__reader') return r.fulfill({ contentType: 'text/html; charset=utf-8', body: warm });
    if (url === SITE + name) return r.fulfill({ contentType: 'text/html; charset=utf-8', body: page });
    if (url.includes('/__reader/')) {
      const file = path.join(assets, url.split('/').pop());
      return r.fulfill(file.endsWith('js') ? { body: script(), contentType: 'text/javascript' } : { body: fs.readFileSync(file), contentType: 'text/css' });
    }
    if (!/^https?:/.test(url)) return r.continue();
    const file = path.join(net, crypto.createHash('sha1').update(url).digest('hex'));
    if (!fs.existsSync(file)) {
      try {
        const answer = await r.fetch({ timeout: 15000 });
        fs.writeFileSync(file + '.json', JSON.stringify({ url, status: answer.status(), type: answer.headers()['content-type'] || '' }));
        fs.writeFileSync(file, await answer.body());
      } catch { fs.writeFileSync(file + '.json', JSON.stringify({ url, status: 504, type: '' })); fs.writeFileSync(file, ''); }
    }
    const meta = JSON.parse(fs.readFileSync(file + '.json'));
    return r.fulfill({ status: meta.status, contentType: meta.type, body: fs.readFileSync(file), headers: { 'access-control-allow-origin': '*' } }).catch(() => { });
  });
  await context.addInitScript(() => {
    window.__messages = [];
    window.scpReader = { postMessage: m => { m = JSON.parse(m); m.at = performance.now(); window.__messages.push(m); } };
  });
}

/** [warm]：先在同一个标签页里打开这段 HTML，模拟应用预热过的 WebView。 */
async function open(browser, name, mode, device, throttle, warm) {
  const d = DEVICES[device];
  const context = await browser.newContext({ viewport: { width: d.width, height: d.height }, deviceScaleFactor: throttle ? d.dpr : +(args.dpr || 1), hasTouch: true, isMobile: true });
  await route(context, name, fs.readFileSync(path.join(html, `${name}-${mode}.html`), 'utf8'), warm);
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  const cdp = await context.newCDPSession(page);
  if (throttle) await cdp.send('Emulation.setCPUThrottlingRate', { rate: d.cpu });
  await cdp.send('Performance.enable');
  if (warm) await page.goto(SITE + '__reader', { waitUntil: 'load' });
  await page.goto(SITE + name, { waitUntil: 'load', timeout: 60000 }).catch(e => errors.push(e.message.slice(0, 90)));
  return { context, page, cdp, errors };
}

const metrics = async cdp => Object.fromEntries((await cdp.send('Performance.getMetrics')).metrics.map(m => [m.name, m.value]));
const median = list => list.slice().sort((a, b) => a - b)[Math.floor(list.length / 2)];

async function trace(cdp, work) {
  const events = [];
  const collect = e => events.push(...e.value);
  cdp.on('Tracing.dataCollected', collect);
  await cdp.send('Tracing.start', { transferMode: 'ReportEvents', categories: 'devtools.timeline,devtools.timeline.frame,disabled-by-default-devtools.timeline,cc,benchmark,viz' });
  await work();
  const done = new Promise(r => cdp.once('Tracing.tracingComplete', r));
  await cdp.send('Tracing.end');
  await done;
  cdp.off('Tracing.dataCollected', collect);
  return events;
}

/** 连续快速滑动：统计主线程各阶段耗时、光栅化耗时和掉帧。 */
async function scroll(cdp, page) {
  const events = await trace(cdp, async () => {
    for (let i = 0; i < 4; i++) {
      await cdp.send('Input.synthesizeScrollGesture', { x: 200, y: 600, yDistance: -6000, speed: 9000, gestureSourceType: 'mouse' });
    }
    await page.waitForTimeout(200);
  });
  const sum = (...n) => events.filter(e => e.ph === 'X' && n.includes(e.name)).reduce((t, e) => t + e.dur, 0) / 1000;
  const tasks = events.filter(e => e.ph === 'X' && e.name === 'RunTask').map(e => e.dur / 1000);
  const frames = events.filter(e => e.name === 'PipelineReporter' && e.args?.frame_reporter)
    .map(e => e.args.frame_reporter).filter(f => f.scroll_state !== 'SCROLL_NONE' && f.state !== 'STATE_NO_UPDATE_DESIRED');
  return {
    y: await page.evaluate(() => Math.round(scrollY)),
    frames: frames.length, dropped: frames.filter(f => f.state === 'STATE_DROPPED').length,
    blank: frames.filter(f => f.has_missing_content).length,
    style: sum('UpdateLayoutTree'), layout: sum('Layout'), paint: sum('PrePaint', 'Paint', 'Layerize', 'Commit'),
    raster: sum('RasterTask'), script: sum('FunctionCall', 'TimerFire', 'FireAnimationFrame'),
    long: tasks.filter(t => t > 50).length, worst: Math.max(0, ...tasks),
  };
}

/** 渲染进程的常驻内存，MB。 */
async function memory(browser) {
  const cdp = await browser.newBrowserCDPSession();
  const { processInfo } = await cdp.send('SystemInfo.getProcessInfo');
  const sizes = processInfo.filter(p => p.type === 'renderer').map(p => {
    try { return +/^Pss:\s+(\d+)/m.exec(fs.readFileSync(`/proc/${p.id}/smaps_rollup`, 'utf8'))[1] / 1024; } catch { return 0; }
  });
  return Math.max(0, ...sizes);
}

async function measure(name, mode, device) {
  const samples = [], warm = args.warm !== undefined && fs.readFileSync(path.join(html, '_warm.html'), 'utf8');
  for (let i = 0; i < runs + 1; i++) {
    const browser = await chromium.launch({ channel: 'chromium' }); // headless shell 不走合成器，滚动数据不准
    const { context, page, cdp } = await open(browser, name, mode, device, true, warm);
    await page.waitForFunction(() => performance.getEntriesByName('first-contentful-paint').length, null, { timeout: 10000 }).catch(() => { });
    const timing = await page.evaluate(() => ({
      fcp: performance.getEntriesByName('first-contentful-paint')[0]?.startTime || 0,
      ready: window.__messages.find(m => m.t === 'ready')?.at || 0,
      nodes: document.getElementsByTagName('*').length,
      requests: performance.getEntriesByType('resource').filter(e => e.initiatorType === 'img').length,
    }));
    if (args.settle) await page.waitForTimeout(+args.settle);
    const before = await metrics(cdp);
    const moved = args.load !== undefined ? {} : await scroll(cdp, page);
    const sample = {
      ...timing, loadLayout: before.LayoutDuration * 1000, loadStyle: before.RecalcStyleDuration * 1000,
      loadScript: before.ScriptDuration * 1000, ...moved, heap: before.JSHeapUsedSize / 1048576, pss: await memory(browser),
    };
    if (i) samples.push(sample); // 第一遍只用来填资源缓存
    await browser.close();
  }
  return Object.fromEntries(Object.keys(samples[0]).map(k => [k, +median(samples.map(s => s[k])).toFixed(k === 'heap' ? 1 : 0)]));
}

module.exports = { args, names, open };
if (require.main === module) (async () => {
  const modes = (args.mode || 'day').split(','), devices = (args.device || 'phone').split(',');
  if (args.shots) {
    fs.mkdirSync(args.shots, { recursive: true });
    const browser = await chromium.launch();
    const jobs = names.flatMap(n => modes.flatMap(m => devices.map(d => [n, m, d])));
    await Promise.all(Array.from({ length: 3 }, async () => {
      for (let job; (job = jobs.shift());) {
        const [spec, mode, device] = job, [name, at] = spec.split('@');
        const { context, page, errors } = await open(browser, name, mode, device, false);
        if (at) await page.evaluate(q => {
          const number = +q;
          const el = Number.isNaN(number) ? document.querySelector(q) : null;
          window.scrollTo(0, el ? el.getBoundingClientRect().top + scrollY - 90 : number);
        }, at);
        await page.waitForTimeout(700);
        const label = at ? '-' + at.replace(/[^\w]+/g, '_') : '';
        await page.screenshot({ path: path.join(args.shots, `${name}${label}-${mode}-${device}.png`) });
        const over = await page.evaluate(() => document.documentElement.scrollWidth - innerWidth);
        if (errors.length || over > 0) console.log(spec, mode, device, 'overflow', over, errors.slice(0, 3));
        await context.close();
      }
    }));
    await browser.close();
    return;
  }
  const table = {};
  for (const name of names) for (const mode of modes) for (const device of devices) {
    const row = await measure(name, mode, device);
    table[`${name} ${mode} ${device}`] = row;
    console.log(JSON.stringify({ name, mode, device, ...row }));
  }
  if (args.out) fs.writeFileSync(args.out, JSON.stringify(table, null, 1));
})();
