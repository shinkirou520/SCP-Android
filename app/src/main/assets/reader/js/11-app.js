/* ---------- 应用调用的接口 ---------- */
window.Reader = {
  style: function (vars, night, serif) {
    Object.keys(vars).forEach(function (key) { root.style.setProperty('--' + key, vars[key]); });
    root.classList.toggle('night', night);
    root.classList.toggle('serif', serif);
    if (night && !original) adaptForNight();
    watchParts();
    measureParts();
  },
  toc: function () { return JSON.stringify(toc()); },
  go: function (index) { if (headings[index]) scrollToElement(headings[index], false); },
  restore: function (fraction, anchor) { restoring = { fraction: fraction, anchor: anchor }; restore(); },
  quote: function (text) { return showQuote(text); },
  /* 滚动后还没来得及发出去的位置；没有时为空。离开页面时问一次 */
  where: function () { return waiting && !whole ? JSON.stringify(position()) : ''; },
  top: function () { touched = true; touches++; window.scrollTo({ top: 0, behavior: window.scrollY < 12000 ? 'smooth' : 'auto' }); },
  expandAll: function () { $$('.collapsible-block').forEach(function (block) { setFold(block, true); }); measureParts(); },
  /* 截长图前把全部段落和图片都排出来；返回还没加载完的图片数。结束后回到原来读到的地方 */
  whole: function (on) {
    if (on && !whole) before = position();
    whole = on;
    $$('.r-sec, .r-sub').forEach(function (part) { part.style.contentVisibility = on ? 'visible' : ''; });
    if (!on) { if (before) goTo(before); before = null; measureParts(); return 0; }
    return $$('img', main()).filter(function (img) { img.loading = 'eager'; return img.checkVisibility() && !img.complete; }).length;
  },
  text: function () { return main().innerText; }
};
document.addEventListener('DOMContentLoaded', function () {
  try {
    tidy();
    if (!original) {
      defer(main());
      dress(main());
      if (root.classList.contains('night')) adaptForNight();
      partition();
    }
  } finally {
    root.classList.remove('r-boot'); /* 整理出错也要把正文显示出来 */
  }
  watchParts();
  if (window.__restore) { restoring = window.__restore; restore(); }
  send({ t: 'ready' });
  measureParts();
  var width = window.innerWidth;
  window.addEventListener('resize', function () {
    watchParts();
    if (window.innerWidth !== width) { width = window.innerWidth; measureParts(); }
  });
});
window.addEventListener('load', function () { restore(); });
