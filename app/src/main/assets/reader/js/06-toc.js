/* ---------- 目录 ---------- */
var headings = [];
function toc() {
  if (!headings.length) {
    var labels = {};
    $$('p > strong:first-child', main()).forEach(function (el) { var t = el.textContent.trim(); labels[t] = (labels[t] || 0) + 1; });
    $$('h1, h2, h3, h4, h5, h6, p > strong:first-child, .collapsible-block-folded > a', main()).forEach(function (el) {
      if (el.closest('#toc, .licensebox, .content-panel, .anom-bar, .r-head, .r-foot')) return;
      var text = el.textContent.trim().replace(/\s+/g, ' ');
      if (!text && el.classList.contains('r-nolabel')) text = '更多信息';
      if (!/[\p{L}\p{N}]/u.test(text)) return;
      var tag = el.tagName, level;
      if (tag === 'STRONG') {
        /* SCP 文档大多不用标题，而是“描述：”这样的加粗段首 */
        var before = el.previousSibling;
        if (before && before.textContent.trim()) return;
        var after = el.nextSibling && el.nextSibling.textContent.trim();
        if (!/[:：]$/.test(text) && !/^[:：]/.test(after || '')) return;
        /* 反复出现的多半是对话里的人名 */
        if (text.length > 24 || (!infoKey.test(text) && !leadKey.test(text) && (labels[text] > 1 || el.closest('blockquote, td, .collapsible-block-content')))) return;
        level = 2;
      } else level = tag === 'A' ? 3 : Math.min(3, +tag[1]);
      el.rLevel = level;
      el.rText = text.replace(/[:：]$/, '').replace(/^[+▶►‡\-–—\s]+/, '').slice(0, 60) || text.slice(0, 60);
      headings.push(el);
    });
  }
  var here = currentPart ? parts.indexOf(currentPart) : -1, line = readingLine(), current = -1;
  headings.forEach(function (el, i) {
    var part = here < 0 ? -1 : parts.indexOf(el.closest('.r-sec'));
    if (part > here) return;
    /* 前面几段一定已经读过；只有当前这一段需要量位置，不会把屏幕外的段落都排版一遍 */
    if (part >= 0 && part < here) { if (!el.closest('.collapsible-block-unfolded[style*="none"]')) current = i; return; }
    var rect = target(el).getBoundingClientRect();
    if (rect.height && rect.top <= line) current = i;
  });
  return headings.map(function (el, i) { return { text: el.rText, level: el.rLevel, i: i, current: i === current }; });
}
