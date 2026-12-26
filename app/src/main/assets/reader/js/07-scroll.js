/* 折叠块的标题在展开后会隐藏，改用整个折叠块的位置 */
function target(el) { return el.classList.contains('collapsible-block-link') ? el.closest('.collapsible-block') : el; }
/* 应用直接写在 html 的 style 上，不必算一遍样式 */
function topInset() { return parseFloat(root.style.getPropertyValue('--top')) || 0; }
function readingLine() { return topInset() + 64; }
/* 盯住压在阅读线上的那一段。滚动时不用任何计算，浏览器只在换段时通知一次 */
var currentPart = null, watcher = null;
function watchParts() {
  if (watcher) watcher.disconnect();
  if (!parts.length) return;
  var line = Math.round(readingLine()), rest = Math.max(0, window.innerHeight - line - 1);
  watcher = new IntersectionObserver(function (changes) {
    changes.forEach(function (change) { if (change.isIntersecting) currentPart = change.target; });
  }, { rootMargin: '-' + line + 'px 0px -' + rest + 'px 0px' });
  parts.forEach(function (part) { watcher.observe(part); });
}
function scrollToElement(el, smooth) {
  reveal(el);
  el = target(el);
  var gap = topInset() + 16;
  window.scrollTo({ top: Math.max(0, el.getBoundingClientRect().top + window.scrollY - gap), behavior: smooth ? 'smooth' : 'auto' });
  if (!smooth) settleAt(el, gap);
}
/* 目标附近的段落这时才真正排版，高度和估算有出入，接下来几帧再校正 */
function settleAt(el, top) {
  var tries = 0, y = window.scrollY, moved = touches;
  requestAnimationFrame(function check() {
    if (moved !== touches || Math.abs(window.scrollY - y) > 4000) return;
    var off = el.getBoundingClientRect().top - top;
    if (Math.abs(off) > 1) window.scrollBy(0, off);
    if (++tries < 4) requestAnimationFrame(check);
  });
}
/* ---------- 阅读位置：记住屏幕顶端是第几个段落 ---------- */
var touches = 0, touched = false, restoring = null, blocks = null;
var blockNames = 'p, li, h1, h2, h3, h4, h5, h6, tr, img, .collapsible-block-folded';
function blockList() {
  if (!blocks) { blocks = $$(blockNames, main()); blocks.forEach(function (el, i) { el.rIndex = i; }); }
  return blocks;
}
function firstVisible(list) {
  var sub = null, above = false;
  for (var i = 0; i < list.length; i++) {
    /* 屏幕上方的内层分段整段跳过，读它里面的位置会迫使浏览器排版 */
    var own = list[i].closest('.r-sub');
    if (own !== sub) { sub = own; above = !!own && own.getBoundingClientRect().bottom <= 0; }
    if (above) continue;
    var rect = list[i].getBoundingClientRect();
    if (rect.height && rect.bottom > 0) return list[i].rIndex + ':' + Math.round(rect.top);
  }
  return '';
}
function position() {
  var range = root.scrollHeight - window.innerHeight, list = blockList(), anchor = '';
  if (parts.length) {
    /* 段落自上而下排列，二分找到屏幕顶端那一段，只看它里面的 */
    var low = 0, high = parts.length - 1;
    while (low < high) { var mid = (low + high) >> 1; if (parts[mid].getBoundingClientRect().bottom > 0) high = mid; else low = mid + 1; }
    for (; low < parts.length && !anchor; low++) anchor = firstVisible($$(blockNames, parts[low]));
  } else anchor = firstVisible(list);
  return { t: 'position', fraction: range > 0 ? Math.min(1, Math.max(0, window.scrollY / range)) : 0, anchor: anchor };
}
function restore() {
  if (!restoring || touched) return;
  goTo(restoring);
}
function goTo(place) {
  var saved = (place.anchor || '').split(':'), el = blockList()[+saved[0]];
  if (saved.length === 2 && el) {
    reveal(el, true);
    window.scrollTo(0, el.getBoundingClientRect().top + window.scrollY - +saved[1]);
    if (place.fraction > 0) settleAt(el, +saved[1]);
  } else window.scrollTo(0, place.fraction * (root.scrollHeight - window.innerHeight));
}
/* 滚动时只记时间；停下来以后才算一次位置 */
var waiting = false;
function whenStill() {
  var rest = scrolledAt + 350 - performance.now();
  if (rest > 0) { setTimeout(whenStill, rest); return; }
  waiting = false;
  send(position());
}
window.addEventListener('scroll', function () {
  scrolledAt = performance.now();
  if (!waiting) { waiting = true; setTimeout(whenStill, 350); }
  if (note) hideNote();
}, { passive: true });
window.addEventListener('touchstart', function () { touched = true; touches++; }, { passive: true });
