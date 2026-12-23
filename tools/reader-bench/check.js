// 检查阅读页脚本没有改坏东西：文字不变、不撑宽、进度稳定、目录跳转、页内查找、阅读位置恢复。用法见 README.md。
'use strict';
const { chromium } = require('playwright');
const { args, names, open } = require('./bench.js');

(async () => {
  const browser = await chromium.launch({ channel: 'chromium' });
  let bad = 0;
  const devices = (args.device || 'phone').split(','), jobs = names.flatMap(n => (args.mode || 'day').split(',').flatMap(m => devices.map(d => [n, m, d])));
  await Promise.all(Array.from({ length: 4 }, async () => {
    for (let job; (job = jobs.shift());) {
      const [name, mode, device] = job;
      const { context, page, errors } = await open(browser, name, mode, device, false);
      const result = await page.evaluate(async () => {
        const problems = [], frame = () => new Promise(r => requestAnimationFrame(r)), wait = ms => new Promise(r => setTimeout(r, ms));
        const main = document.querySelector('#page-content');
        const raw = new DOMParser().parseFromString(await (await fetch(location.href)).text(), 'text/html').querySelector('#page-content');
        raw.querySelectorAll('script, style').forEach(e => e.remove());
        const now = main.cloneNode(true); now.querySelectorAll('script, style').forEach(e => e.remove());
        // 著作信息弹窗原本就挪到文末，不参与比较；其余一字不差，空白也一样
        [now, raw].forEach(e => e.querySelectorAll('.modalcontainer, .licensebox:has(> .collapsible-block-unfolded), iframe').forEach(x => x.remove()));
        if (now.textContent.replace(/\s+/g, ' ').trim() !== raw.textContent.replace(/\s+/g, ' ').trim()) problems.push('文字有变化');
        // 看不清的文字：和实际背景的对比度不足 2.5
        const canvas = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
        const rgba = c => { canvas.clearRect(0, 0, 1, 1); canvas.fillStyle = c; canvas.fillRect(0, 0, 1, 1); const d = canvas.getImageData(0, 0, 1, 1).data; return [d[0], d[1], d[2], d[3] / 255]; };
        const lum = c => c.slice(0, 3).map(v => (v /= 255) <= .03928 ? v / 12.92 : ((v + .055) / 1.055) ** 2.4).reduce((t, v, i) => t + v * [.2126, .7152, .0722][i], 0);
        const seen = new Map();
        const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
        while (walker.nextNode()) {
          const host = walker.currentNode.parentElement;
          if (!walker.currentNode.data.trim() || !host.checkVisibility() || host.closest('.r-bar, script, style') || parseFloat(getComputedStyle(host).fontSize) < 5) continue;
          let back = null;
          for (let e = host; e && !back; e = e.parentElement) { const s = getComputedStyle(e); const c = rgba(s.backgroundColor); if (c[3] > .5) back = c; else if (/url|gradient/.test(s.backgroundImage)) break; }
          if (!back) continue;
          const a = lum(rgba(getComputedStyle(host).color)), b = lum(back), ratio = (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
          if (ratio < 2.5) { const key = getComputedStyle(host).color + ' 在 ' + back.slice(0, 3); seen.set(key, (seen.get(key) || '') + walker.currentNode.data.trim().slice(0, 12) + '/'); }
        }
        const faint = [...seen].map(([k, v]) => `${k} “${v.slice(0, 40)}”`);
        const early = document.documentElement.scrollHeight;
        await wait(2500);
        const exact = document.documentElement.scrollHeight;
        if (document.documentElement.scrollWidth > innerWidth) problems.push('撑宽了 ' + document.documentElement.scrollWidth);
        const cut = [...main.querySelectorAll('p, img, blockquote, table, div')].filter(e => e.checkVisibility() && e.offsetWidth > 8 && e.offsetHeight > 8 && e.getBoundingClientRect().right > innerWidth + 1 && !e.closest('.r-scroll, .code, .yui-nav, .table-responsive'));
        if (cut.length) problems.push('右侧被裁 ' + cut.length + ' 处：' + cut.slice(0, 2).map(e => e.tagName + '.' + e.className + '[' + (e.getAttribute('style') || '').slice(0, 60) + ']').join(' '));
        const parts = document.querySelectorAll('.r-sec');
        const toc = JSON.parse(Reader.toc()); let worst = 0;
        for (const item of toc.filter((_, i) => i % Math.ceil(toc.length / 12) === 0)) {
          Reader.go(item.i); for (let i = 0; i < 6; i++) await frame(); await wait(900);
          const list = JSON.parse(Reader.toc()), at = list.find(x => x.current);
          if (at && at.i !== item.i && scrollY < document.documentElement.scrollHeight - innerHeight - 5) worst = Math.max(worst, Math.abs(at.i - item.i));
        }
        if (worst > 1) problems.push('跳转后目录高亮差 ' + worst);
        // 位置：滚到一处，记下，跳走，再恢复
        for (const f of [.2, .55, .85]) {
          scrollTo(0, f * (document.documentElement.scrollHeight - innerHeight)); await wait(700);
          const saved = window.__messages.filter(m => m.t === 'position').pop();
          if (!saved) { if (scrollY > 0) problems.push('没有位置消息'); continue; }
          const probe = () => { for (let y = 200; y < innerHeight; y += 40) { const e = document.elementFromPoint(innerWidth / 2, y); if (e && e.closest('p, li, td, h1, h2, h3')) return e.closest('p, li, td, h1, h2, h3'); } };
          const el = probe(), top = el && el.getBoundingClientRect().top;
          scrollTo(0, 0); await wait(100);
          Reader.restore(saved.fraction, saved.anchor); for (let i = 0; i < 8; i++) await frame();
          if (el && Math.abs(el.getBoundingClientRect().top - top) > 3) problems.push(`恢复位置偏差 ${Math.round(el.getBoundingClientRect().top - top)}px@${f}`);
        }
        // 查找：正文后段的一句
        const ps = [...main.querySelectorAll('.r-sec:last-child p')].filter(p => p.checkVisibility() && p.offsetHeight && [...p.querySelectorAll('*')].every(e => parseFloat(getComputedStyle(e).fontSize) > 4) && p.textContent.length > 20 && !p.querySelector('.r-bar'));
        if (ps.length) { scrollTo(0, 0); await frame(); if (!window.find(ps[ps.length - 1].textContent.trim().slice(2, 12))) problems.push('查找不到末尾文字'); else { await frame(); await frame(); const hit = getSelection().getRangeAt(0).getBoundingClientRect(); if (hit.bottom < 0 || hit.top > innerHeight) problems.push('查找没有滚动过去'); } }
        // 折叠块和标签页展开时才整理，全部展开后文字也要一致
        Reader.expandAll();
        const full = main.cloneNode(true);
        full.querySelectorAll('script, style, iframe, .modalcontainer, .licensebox:has(> .collapsible-block-unfolded)').forEach(e => e.remove());
        if (full.textContent.replace(/\s+/g, ' ').trim() !== raw.textContent.replace(/\s+/g, ' ').trim()) problems.push('展开后文字有变化');
        await wait(300);
        if (document.documentElement.scrollWidth > innerWidth) problems.push('展开后撑宽');
        return { problems, faint, parts: parts.length, toc: toc.length, early, exact };
      }).catch(e => ({ problems: [e.message.split('\n')[0]] }));
      result.problems.push(...errors.map(e => '脚本：' + e.slice(0, 80)));
      if (result.problems.length) bad++;
      console.log(`${name} ${mode} ${device} 段 ${result.parts} 目录 ${result.toc} 高 ${result.early}→${result.exact} ${result.problems.join('；') || '通过'}`);
      if (result.faint?.length) console.log('  对比度低：' + result.faint.slice(0, 5).join('  '));
      await context.close();
    }
  }));
  await browser.close();
  process.exitCode = bad ? 1 : 0;
})();
