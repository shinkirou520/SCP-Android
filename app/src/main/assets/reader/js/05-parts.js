/* ---------- 分段：长文只排版屏幕附近的几段 ---------- */
var parts = [];
var idle = window.requestIdleCallback || function (work) { setTimeout(function () { work({ timeRemaining: function () { return 8; } }); }, 60); };
function isFloat(el) { return /block-(left|right)|float(left|right)/.test(el.className) || /left|right/.test(el.style.cssFloat); }
function partition() {
  setLineLength();
  var host = main();
  for (var only = host; only;) {
    host = only; only = null;
    var total = guess(host);
    for (var i = 0; i < host.children.length; i++) {
      var child = host.children[i];
      if (child.tagName === 'DIV' && !child.hasAttribute('style') && /^(list-pages-(box|item))?$/.test(child.className) && guess(child) > total * .8) only = child;
    }
  }
  if (guess(host) < 5000) return;
  parts = group(host, 'r-sec');
  if (parts.length < 3) { parts.forEach(function (part) { part.className = 'r-flat'; }); parts = []; }
}
/* 估算排版后的高度：对话每句一段，字少也很高，所以要把段落数算进去 */
var perLine = 24;
function setLineLength() {
  perLine = Math.max(16, Math.min(window.innerWidth - 40, parseFloat(root.style.getPropertyValue('--mw')) || 720) / 16);
}
function guess(node) {
  if (node.rGuess !== undefined) return node.rGuess;
  var sum = tally(node);
  return node.rGuess = Math.ceil(sum[0] / perLine) * 29 + 16 + sum[1];
}
/* 字数，和段落、图片额外占的高度。收起的部分不占地方，整块跳过；里面没有收起的部分时直接问浏览器 */
function tally(node) {
  var text = 0, extra = node.nodeName === 'P' ? 30 : node.nodeName === 'IMG' ? 260 : 0;
  if (!node.querySelector('.r-wait')) return [node.textContent.length, extra + blocksIn(node)];
  for (var child = node.firstChild; child; child = child.nextSibling) {
    if (child.nodeType === 3) text += child.length;
    else if (child.nodeType === 1 && !child.classList.contains('r-wait')) { var part = tally(child); text += part[0]; extra += part[1]; }
  }
  return [text, extra];
}
function blocksIn(node) { return node.getElementsByTagName('p').length * 30 + node.getElementsByTagName('img').length * 260; }
/* 把 host 的子元素按大约一屏半一组包起来。特别长的引用框、标签页、折叠块在内部再分一层 */
function group(host, name) {
  var made = [], box = null, height = 0, afterFloat = 1e9, floating = new Set();
  $$('.block-right, .block-left, .floatright, .floatleft', host).forEach(function (el) {
    while (el.parentElement !== host) el = el.parentElement;
    floating.add(el);
  });
  var close = function () { if (box) box.style.setProperty('--h', Math.round(height) + 'px'); box = null; height = 0; };
  Array.prototype.slice.call(host.childNodes).forEach(function (node) {
    var size = 0;
    if (node.nodeType === 1) {
      var full = guess(node);
      if (full > 3000) inner(node);
      var folded = node.classList.contains('collapsible-block') && !isOpen(node);
      size = node.style.display === 'none' || /^(SCRIPT|STYLE|LINK)$/.test(node.tagName) ? 0 : folded ? 64 : full;
      /* 浮动图片旁边的文字必须和图片在同一段里才能环绕 */
      var fresh = afterFloat > 900 && (height > 1400 || (height > 500 && /^(H[1-6]|HR)$/.test(node.tagName)));
      if (fresh && node.tagName !== 'BR') close();
      afterFloat = !folded && (floating.has(node) || isFloat(node)) ? 0 : afterFloat + size;
    }
    if (!box) { box = document.createElement('div'); box.className = name; node.before(box); made.push(box); }
    /* 普通的移动会把里面的框架拆掉重建；新的 WebView 可以原样搬过去 */
    if (box.moveBefore && node.nodeType === 1 && (node.nodeName === 'IFRAME' || node.getElementsByTagName('iframe').length)) box.moveBefore(node, null);
    else box.appendChild(node);
    height += size;
  });
  close();
  return made;
}
function inner(node) {
  if (!/^(DIV|BLOCKQUOTE)$/.test(node.tagName) || /flex|grid|column|absolute/.test(node.getAttribute('style') || '')) return;
  var direct = node.classList.contains('yui-navset') || node.classList.contains('yui-content') || node.classList.contains('collapsible-block') || node.classList.contains('collapsible-block-unfolded');
  if (!direct && node.children.length > 5) { group(node, 'r-sub'); return; }
  Array.prototype.slice.call(node.children).forEach(function (child) { if (guess(child) > 3000) inner(child); });
}
/* 空闲时逐段量出真实高度，进度条和滚动条就准了；一次只量一两段，不挡滚动 */
var measuring = 0, scrolledAt = -1000, whole = false, before = null;
function measureParts() {
  var run = ++measuring, next = 0;
  /* 先里后外：外层的高度由里层的高度加起来 */
  var list = [];
  parts.forEach(function (part) { $$('.r-sub', part).reverse().forEach(function (sub) { list.push(sub); }); list.push(part); });
  if (!parts.length) list = $$('.r-sub', main()).reverse();
  if (!list.length || whole) return;
  idle(function step(deadline) {
    /* 正在滚动就让路，停稳了再接着量 */
    if (performance.now() - scrolledAt < 300) { setTimeout(function () { idle(step); }, 300); return; }
    while (run === measuring && next < list.length) {
      var part = list[next++];
      if (part.classList.contains('r-sub') && !part.offsetParent) continue; /* 折叠着的不用量 */
      part.style.contentVisibility = 'visible';
      var height = part.offsetHeight;
      part.style.contentVisibility = '';
      if (height) part.style.setProperty('--h', height + 'px');
      if (deadline.timeRemaining() < 6) break;
    }
    if (run === measuring && next < list.length) idle(step);
  });
}
