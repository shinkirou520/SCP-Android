/* 阅读页脚本：替代 Wikidot 自带的约 780 KB 脚本，只实现正文会用到的交互。 */
(function () {
  'use strict';
  var root = document.documentElement;
  /* 原版样式下只做交互，不改结构：作者的选择器要照原样匹配 */
  var original = root.classList.contains('original');
  var send = function (message) {
    if (window.scpReader) window.scpReader.postMessage(JSON.stringify(message));
  };
  var $$ = function (selector, scope) { return Array.prototype.slice.call((scope || document).querySelectorAll(selector)); };
  var main = function () { return document.getElementById('page-content') || document.body; };

  /* ---------- 折叠块、标签页 ---------- */
  function directChild(parent, name) {
    for (var i = 0; i < parent.children.length; i++) if (parent.children[i].classList.contains(name)) return parent.children[i];
    return null;
  }
  function setFold(block, open) {
    var folded = directChild(block, 'collapsible-block-folded'), unfolded = directChild(block, 'collapsible-block-unfolded');
    if (!folded || !unfolded) return;
    folded.style.display = open ? 'none' : 'block';
    unfolded.style.display = open ? 'block' : 'none';
    if (open) wake(unfolded);
  }
  function isOpen(block) {
    var unfolded = directChild(block, 'collapsible-block-unfolded');
    return !!unfolded && unfolded.style.display !== 'none';
  }
  function selectTab(set, index) {
    var nav = directChild(set, 'yui-nav'), content = directChild(set, 'yui-content');
    if (!nav || !content) return;
    $$(':scope > li', nav).forEach(function (li, i) { li.classList.toggle('selected', i === index); });
    Array.prototype.forEach.call(content.children, function (panel, i) {
      panel.style.display = i === index ? 'block' : 'none';
      if (i === index) wake(panel);
    });
  }
  /* 标签太多时，把选中的那个滚到看得见的地方 */
  function showTab(set) {
    var nav = directChild(set, 'yui-nav'), chosen = nav && directChild(nav, 'selected');
    if (chosen && chosen.offsetParent) nav.scrollLeft = chosen.offsetLeft - nav.offsetLeft - 24;
  }
  /* 收起的折叠块和没选中的标签页先标上 r-wait，打开时才整理；长文大半内容都在里面 */
  function defer(scope) {
    $$('.collapsible-block-unfolded, .yui-content > div', scope).forEach(function (el) {
      if (el.style.display === 'none' && !el.parentElement.closest('.r-wait')) el.classList.add('r-wait');
    });
  }
  function wake(el) {
    if (!el.classList.contains('r-wait')) return;
    el.classList.remove('r-wait');
    defer(el);
    dress(el);
    if (adapted) adapt(el);
    inner(el);
  }
  function awake(el) { return !el.closest('.r-wait'); }
  /* 展开元素所在的折叠块和标签页，让它可见 */
  function reveal(element, keepLabel) {
    /* 恢复位置时，停在折叠块的标题上不等于要展开它 */
    var start = keepLabel && element.classList.contains('collapsible-block-folded') ? element.parentElement.parentElement : element.parentElement;
    var sets = [];
    for (var node = start; node && node !== document.body; node = node.parentElement) {
      if (node.classList.contains('collapsible-block') && !isOpen(node)) setFold(node, true);
      var content = node.parentElement;
      if (content && content.classList.contains('yui-content')) {
        selectTab(content.parentElement, Array.prototype.indexOf.call(content.children, node));
        sets.push(content.parentElement);
      }
    }
    sets.forEach(showTab);
  }

  /* ---------- 夜间配色 ---------- */
  var probe = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
  function rgba(color) {
    var m = /^rgba?\(([\d.]+)[, ]+([\d.]+)[, ]+([\d.]+)(?:[,/ ]+([\d.]+)(%?))?\)$/.exec(color);
    if (m) return [+m[1], +m[2], +m[3], m[4] === undefined ? 1 : m[5] ? m[4] / 100 : +m[4]];
    if (!color || /^(inherit|initial|unset|currentcolor|transparent|var\()/i.test(color)) return null;
    probe.fillStyle = '#010203'; probe.fillStyle = color;
    var hex = probe.fillStyle;
    if (hex === '#010203') return null;
    if (hex[0] !== '#') return rgba(hex);
    return [parseInt(hex.substr(1, 2), 16), parseInt(hex.substr(3, 2), 16), parseInt(hex.substr(5, 2), 16), 1];
  }
  function hsl(c) {
    var r = c[0] / 255, g = c[1] / 255, b = c[2] / 255, max = Math.max(r, g, b), min = Math.min(r, g, b);
    var l = (max + min) / 2, d = max - min, h = 0, s = 0;
    if (d) {
      s = l > .5 ? d / (2 - max - min) : d / (max + min);
      h = max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
      h *= 60;
    }
    return [h, s * 100, l * 100];
  }
  function out(h, s, l, a) { return 'hsl(' + h.toFixed(0) + ' ' + s.toFixed(0) + '% ' + l.toFixed(0) + '% / ' + a + ')'; }
  function darkText(color) {
    var c = rgba(color); if (!c) return null;
    var v = hsl(c); if (v[2] >= 62) return null;
    return out(v[0], Math.min(v[1], 80), 88 - v[2] * .3, c[3]);
  }
  function darkBack(color) {
    var c = rgba(color); if (!c || c[3] === 0) return null;
    var v = hsl(c); if (v[2] <= 38) return null;
    return out(v[0], Math.min(v[1], 45), v[2] >= 62 ? 11 + (100 - v[2]) * .35 : 32, c[3]);
  }
  function darkLine(color) {
    var c = rgba(color); if (!c || c[3] === 0) return null;
    var v = hsl(c);
    return out(v[0], Math.min(v[1], 60), v[2] < 50 ? 58 - v[2] * .3 : 32, c[3]);
  }
  function mark(el, name, value) {
    if (!value) return;
    el.style.setProperty('--d-' + name, value);
    el.classList.add('d-' + name);
  }
  var adapted = false;
  function adaptForNight() {
    if (adapted) return;
    adapted = true;
    adapt(document.body);
  }
  function adapt(scope) {
    $$('[style], [bgcolor], [color]', scope).forEach(function (el) {
      if (el.closest('.r-head, .r-foot, .d-keep, .r-wait')) return;
      var style = el.style;
      if (/url\(/.test(style.backgroundImage) && !/hidden/.test(style.visibility)) {
        el.classList.add('d-keep');
        var under = rgba(style.backgroundColor);
        if (!under || under[3] < .5) el.classList.add('d-lit');
        return;
      }
      mark(el, 'c', darkText(style.color || el.getAttribute('color')));
      mark(el, 'b', darkBack(style.backgroundColor || el.getAttribute('bgcolor')));
      if (/gradient/.test(style.backgroundImage)) {
        mark(el, 'g', style.backgroundImage.replace(/rgba?\([^)]*\)|#[0-9a-f]{3,8}\b/gi, function (x) { return darkBack(x) || x; }));
      }
      var line = style.borderTopColor || style.borderLeftColor || style.borderBottomColor || style.borderRightColor;
      if (line) mark(el, 'l', darkLine(line));
      /* 透明文字全靠阴影显示（模糊字），阴影要换成浅色而不是去掉 */
      if (style.textShadow) mark(el, 's', /transparent/.test(style.color) ? style.textShadow.replace(/rgba?\([^)]*\)|#[0-9a-f]{3,8}\b|\b[a-z]{3,}\b/gi, function (x) { return darkText(x) || x; }) : 'none');
      if (style.boxShadow && style.boxShadow !== 'none') el.classList.add('d-x');
    });
  }

  /* ---------- 正文整理 ---------- */
  function tidy() {
    $$('.yui-navset').forEach(function (set) {
      var nav = directChild(set, 'yui-nav'); if (!nav) return;
      var selected = Array.prototype.findIndex.call(nav.children, function (li) { return li.classList.contains('selected'); });
      selectTab(set, Math.max(0, selected));
    });
    $$('table', main()).forEach(function (table) {
      if (table.parentElement.closest('table') || table.closest('.code')) return;
      var box = document.createElement('div');
      box.className = 'r-scroll';
      table.replaceWith(box); box.appendChild(table);
    });
    /* 著作信息原本是 CSS :target 弹窗，改成正文末尾的折叠块 */
    $$('.modalcontainer').forEach(function (modal) {
      $$('iframe, hr', modal).forEach(function (el) { el.remove(); });
      var heading = modal.querySelector('h2'); if (heading) heading.remove();
      var block = document.createElement('div');
      block.className = 'collapsible-block licensebox';
      block.innerHTML = '<div class="collapsible-block-folded"><a class="collapsible-block-link" href="javascript:;">著作信息</a></div>' +
        '<div class="collapsible-block-unfolded" style="display:none"><div class="collapsible-block-unfolded-link">' +
        '<a class="collapsible-block-link" href="javascript:;">著作信息</a></div><div class="collapsible-block-content"></div></div>';
      var target = block.querySelector('.collapsible-block-content');
      while (modal.firstChild) target.appendChild(modal.firstChild);
      modal.remove();
      if (target.textContent.trim()) main().appendChild(block);
    });
    $$('.collapsible-block-link').forEach(function (link) { if (!link.textContent.trim()) link.classList.add('r-nolabel'); else if (/^\s*[+＋\-–—▶►▼▷]/.test(link.textContent)) link.classList.add('r-signed'); });
    /* 作者嵌入的 HTML 块给一个可用的高度；没用的框架在 ReaderHtml.kt 里已经去掉 */
    $$('iframe').forEach(function (frame) {
      if (!parseInt(frame.style.height || frame.getAttribute('height'), 10)) frame.classList.add('r-block');
    });
    if (original) return;
    var level = { dark: '#2f9e58', vlam: '#2b77c4', keneq: '#d9a400', ekhi: '#e07b1a', amida: '#c4342d', notice: '#2f9e58', caution: '#2b77c4', warning: '#d9a400', danger: '#e07b1a', critical: '#c4342d', '待观察': '#2f9e58', '需谨慎': '#2b77c4', '警告': '#d9a400', '危险': '#e07b1a', '危急': '#c4342d', '危殆': '#c4342d' };
    $$('.anom-bar .disrupt-class, .anom-bar .risk-class').forEach(function (box) {
      var text = box.querySelector('.class-text');
      var color = text && level[text.textContent.trim().toLowerCase()];
      if (color) { box.classList.add('r-lv'); box.style.setProperty('--lv', color); }
    });
  }

  /* ---------- 识别 SCP 文档的常见结构，只加类名和外框，不动文字 ---------- */
  var infoKey = /^(项目(编号|等级|分级|名称)|項目(編號|等級|分級|名稱)|(收容|扰动|擾動|风险|風險|威胁|威脅|保密|权限|許可|许可)(等级|等級|级别|級別|分级)|Item ?#?|Object Class)/i;
  var leadKey = /^(特殊收容措施|收容措施|描述|說明|说明|附录|附錄|附件|补遗|補遺|事件|实验|實驗|测试|測試|访谈|訪談|采访|採訪|日志|日誌|历史|歷史|更新|前言|结语|結語|注|物品|文件|记录|記錄|发现|發現|背景|概述|摘要|回收)/;
  var metaKey = /^(受访|受訪|采访者|採訪者|访谈者|訪談者|访谈对象|訪談對象|日期|时间|時間|地点|地點|前言|结语|結語|备注|備註|对象|對象|主持|参与|參與|输入|設置|设置|输出|輸入|輸出|结果|結果)/;
  var markLine = /^[<＜〈\[【（(《].{0,24}(记录|記錄|日志|日誌|录音|錄音|录像|錄像|访谈|訪談|播放|开始|開始|结束|結束).{0,12}[>＞〉\]】）)》]$/;
  /* 段首的加粗标签，如“描述：”；冒号可能在标签里，也可能在后面 */
  function labelOf(p) {
    var node = p.firstChild;
    while (node && node.nodeType === 3 && !node.textContent.trim()) node = node.nextSibling;
    if (!node || node.nodeName !== 'STRONG') return null;
    var text = node.textContent.trim(), rest = '';
    for (var next = node.nextSibling; next; next = next.nextSibling) rest += next.textContent;
    rest = rest.trim();
    var inside = /[:：]$/.test(text);
    if (!text || (!inside && !/^[:：]/.test(rest))) return null;
    return { el: node, text: text.replace(/\s*[:：]$/, ''), rest: rest.replace(/^[:：]\s*/, ''), inside: inside };
  }
  function wrap(nodes, name) {
    var box = document.createElement('div');
    box.className = name;
    nodes[0].before(box);
    /* 连同中间的空白一起移动，复制出来的文字和原文一样 */
    for (var last = nodes[nodes.length - 1], node = nodes[0]; node;) {
      var next = node === last ? null : node.nextSibling;
      box.appendChild(node);
      node = next;
    }
    return box;
  }
  function dress(scope) {
    /* 开头连着的空段落只会留下一截空白 */
    for (var lead = scope.firstElementChild; lead && /^(P|BR)$/.test(lead.tagName) && !lead.textContent.trim() && !lead.querySelector(':not(br)'); lead = lead.nextElementSibling) lead.classList.add('r-blank');
    var labels = [], count = {};
    $$('p', scope).filter(awake).forEach(function (p) {
      var outside = 'td, .anom-bar, .licensebox, .content-panel, .scp-image-caption, .footnotes-footer';
      var label = labelOf(p);
      if (label && p.closest(outside)) return;
      if (label) { label.p = p; labels.push(label); count[label.text] = (count[label.text] || 0) + 1; return; }
      if (p.childElementCount > 2) return;
      var line = p.textContent;
      if (line.length < 48 && markLine.test(line.trim()) && !p.closest(outside)) p.classList.add('r-mark');
    });
    var info = [], measures = [];
    labels.forEach(function (label) {
      var p = label.p, inner = !!p.closest('blockquote, div.blockquote, .collapsible-block-content');
      if (infoKey.test(label.text) && label.rest && label.rest.length <= 40 && !p.querySelector('br, img')) { info.push(p); return; }
      if (label.text.length <= 24 && !p.querySelector('br') && metaKey.test(label.text) && (inner || count[label.text] > 1)) { p.classList.add('r-key'); return; }
      /* 编号不同的“附录 049.1”“附录 049.2”各是一个小标题；完全相同又反复出现的是人名 */
      if (/^特殊收容措施|^(描述|說明)$/.test(label.text) || (leadKey.test(label.text) && count[label.text] < 3)) {
        if (label.rest && label.rest.length <= 36 && !/[。！？!?…]$/.test(label.rest) && !p.querySelector('br')) p.classList.add('r-title');
        else if (label.inside) p.classList.add('r-lead');
        if (/收容措施$/.test(label.text)) measures.push(p);
        return;
      }
      if (label.text.length <= 24 && label.rest && (count[label.text] > 1 || inner) && !/[，,。]/.test(label.text) && !(metaKey.test(label.text) && p.querySelector('br'))) p.classList.add(leadKey.test(label.text) ? 'r-key' : 'r-say');
    });
    for (var i = 0; i < info.length;) {
      var group = [info[i++]];
      while (i < info.length && info[i].previousElementSibling === group[group.length - 1]) group.push(info[i++]);
      if (group.length > 1) wrap(group, 'r-info');
    }
    measures.forEach(function (p) {
      var group = [p];
      for (var next = p.nextElementSibling; next && /^(P|UL|OL)$/.test(next.tagName) && !/r-(lead|title)/.test(next.className) && !labelOf(next); next = next.nextElementSibling) group.push(next);
      wrap(group, 'r-proc');
    });
    $$('h1, h2, h3, h4, h5, h6, .r-title', scope).forEach(function (el) { if (!el.closest('[style*="align"], [align], center')) el.classList.add('r-start'); });
    redact(scope);
  }
  /* 涂抹用的方块连成一条。拼成图案的（一段里大半都是方块）不处理 */
  function redact(scope) {
    /* 大多数文章没有方块，先整篇看一眼，不用逐个节点找 */
    if (!/█|■■/.test(scope.textContent)) return;
    var walker = document.createTreeWalker(scope, NodeFilter.SHOW_TEXT), found = [], node;
    while ((node = walker.nextNode())) if (/█|■■/.test(node.data)) found.push(node);
    found.forEach(function (node) {
      var host = node.parentElement;
      if (host.closest('.r-wait, .code, pre, tt, script, style, textarea, svg')) return;
      var block = host.closest('p, td, li, div');
      if (block && block.querySelector('br')) {
        var text = block.textContent.replace(/\s/g, '');
        if (text.length > 30 && text.replace(/[^█■▀▄▌▐░▒▓]/g, '').length > text.length * .6) return;
      }
      node.data.split(/((?:█|■{2})[█■]*)/).forEach(function (part, i) {
        if (!part) return;
        var piece = document.createTextNode(part);
        if (i % 2) { var bar = document.createElement('span'); bar.className = 'r-bar'; bar.appendChild(piece); piece = bar; }
        node.before(piece);
      });
      node.remove();
    });
  }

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
    var text = node.textContent.length, extra = blocksIn(node) + (node.nodeName === 'P' ? 30 : node.nodeName === 'IMG' ? 260 : 0);
    /* 还没打开的部分不占地方 */
    $$('.r-wait', node).forEach(function (hidden) { text -= hidden.textContent.length; extra -= blocksIn(hidden); });
    return node.rGuess = Math.ceil(text / perLine) * 29 + 16 + extra;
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

  /* ---------- 定位一句原文：只比较文字和数字，和 SourceText.squash 的规则一致 ---------- */
  function squash(text) { return text.replace(/[！-～]/g, function (c) { return String.fromCharCode(c.charCodeAt(0) - 0xFEE0); }).replace(/[^\p{L}\p{Nd}]/gu, '').toLowerCase(); }
  function locate(want) {
    var walker = document.createTreeWalker(main(), NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, function (node) {
      if (node.nodeType === 3) return NodeFilter.FILTER_ACCEPT;
      return node.matches('script, style, .collapsible-block-unfolded-link, sup.footnoteref') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP;
    }), nodes = [], starts = [], pieces = [], length = 0, node;
    while ((node = walker.nextNode())) {
      var piece = squash(node.data);
      if (!piece) continue;
      nodes.push(node); starts.push(length); pieces.push(piece); length += piece.length;
    }
    var at = pieces.join('').indexOf(want);
    if (at < 0) return null;
    /* 第 index 个有效字符在哪个文字节点的第几位 */
    var point = function (index) {
      var low = 0, high = nodes.length - 1;
      while (low < high) { var mid = (low + high + 1) >> 1; if (starts[mid] <= index) low = mid; else high = mid - 1; }
      var data = nodes[low].data, left = index - starts[low];
      for (var i = 0; i < data.length; i++) if (squash(data[i]) && left-- === 0) return [nodes[low], i];
      return [nodes[low], 0];
    };
    var first = point(at), last = point(at + want.length - 1), range = document.createRange();
    range.setStart(first[0], first[1]);
    range.setEnd(last[0], last[1] + 1);
    return range;
  }
  function clearQuote() { if (window.CSS && CSS.highlights) CSS.highlights.delete('r-quote'); }
  function showQuote(text) {
    var want = squash(text), range = want && locate(want);
    if (!range) return false;
    /* 展开折叠块时会整理里面的内容，文字节点可能换掉，要重新找一次 */
    var element = range.startContainer.parentElement, label = element.closest('.collapsible-block-folded');
    if (label) reveal(label, true); else reveal({ classList: element.classList, parentElement: element });
    range = locate(want) || range;
    /* 这句话本身没有显示出来（折叠块已展开、标题换成了“收起”等）时，停在它外面那一层 */
    var spot = range;
    for (var up = range.startContainer.parentElement; up && !spot.getClientRects().length; up = up.parentElement) spot = up;
    touched = true; touches++;
    var gap = topInset() + Math.round(window.innerHeight * .2);
    window.scrollTo(0, Math.max(0, spot.getBoundingClientRect().top + window.scrollY - gap));
    settleAt(spot, gap);
    clearQuote();
    if (window.CSS && CSS.highlights) CSS.highlights.set('r-quote', new Highlight(range));
    return true;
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

  /* ---------- 图片尺寸：告诉应用，下次打开直接留好位置 ---------- */
  var sizes = [], sizeTimer = 0;
  document.addEventListener('load', function (event) {
    var img = event.target;
    if (img.nodeName !== 'IMG' || !img.naturalWidth || img.hasAttribute('width')) return;
    sizes.push([img.getAttribute('src'), img.naturalWidth, img.naturalHeight]);
    clearTimeout(sizeTimer);
    sizeTimer = setTimeout(function () { send({ t: 'sizes', list: sizes }); sizes = []; }, 1000);
  }, true);

  /* ---------- 脚注浮窗、点击 ---------- */
  var note = null;
  function hideNote() { if (note) { note.remove(); note = null; } }
  function showNote(id) {
    var source = document.getElementById(id); if (!source) return;
    hideNote();
    note = document.createElement('div');
    note.id = 'r-note';
    var copy = source.cloneNode(true);
    var back = copy.querySelector('a'); if (back) back.remove();
    copy.removeAttribute('id');
    if (copy.firstChild && copy.firstChild.nodeType === 3) copy.firstChild.textContent = copy.firstChild.textContent.replace(/^\s*\.\s*/, '');
    var label = document.createElement('b');
    label.textContent = '注释 ' + id.replace(/^\D+/, '');
    note.appendChild(label); note.appendChild(copy);
    document.body.appendChild(note);
  }
  document.addEventListener('click', function (event) {
    var link = event.target.closest('a'), inNote = note && note.contains(event.target);
    if (link && link.classList.contains('collapsible-block-link')) {
      event.preventDefault();
      var block = link.closest('.collapsible-block'), open = isOpen(block), before = link.getBoundingClientRect().top;
      setFold(block, !open);
      if (!open) measureParts();
      if (open && before < 0) scrollToElement(block, false);
      return;
    }
    var tab = event.target.closest('ul.yui-nav > li');
    if (tab) {
      event.preventDefault();
      var set = tab.closest('.yui-navset');
      selectTab(set, Array.prototype.indexOf.call(tab.parentElement.children, tab));
      showTab(set);
      return;
    }
    /* 成人内容提示：“继续”原本由 Wikidot 的脚本收起提示 */
    var warning = link && /^javascript:/.test(link.getAttribute('href') || '') && link.closest('.choice') && link.closest('#u-adult-warning');
    if (warning) { event.preventDefault(); warning.style.display = 'none'; return; }
    if (link && /^#./.test(link.getAttribute('href') || '')) {
      var target = document.getElementById(decodeURIComponent(link.getAttribute('href').slice(1)));
      event.preventDefault();
      if (target) scrollToElement(target, true);
      return;
    }
    if (link) return;
    if (!inNote && note) { hideNote(); return; }
    clearQuote();
    var image = event.target.closest('img');
    if (image && image.naturalWidth > 80 && !image.closest('.printuser')) { send({ t: 'image', src: image.currentSrc || image.src }); return; }
    if (!inNote && !event.target.closest('button, input, select, textarea, summary, video, audio, [onclick]') && String(window.getSelection()) === '') send({ t: 'tap' });
  });

  /* ---------- Wikidot 接口的最小实现，供正文里的行内脚本调用 ---------- */
  var noop = function () { };
  var silent = new Proxy(noop, { get: function (t, key) { return key === Symbol.toPrimitive ? function () { return ''; } : silent; }, apply: function () { return silent; }, construct: function () { return {}; } });
  window.WIKIDOT = {
    page: {
      utils: { scrollToReference: function (id) { var el = document.getElementById(id); if (!el) return; /^footnote-/.test(id) ? showNote(id) : scrollToElement(el, true); } },
      listeners: {
        userInfo: noop, loginClick: noop,
        foldToc: function () { toggleToc(false); }, unfoldToc: function () { toggleToc(true); }
      }
    },
    modules: silent, render: {}
  };
  function toggleToc(open) {
    var list = document.getElementById('toc-list'); if (list) list.style.display = open ? 'block' : 'none';
    $$('#toc-action-bar a').forEach(function (a, i) { a.style.display = (i === 0) === open ? 'inline' : 'none'; });
  }
  window.YAHOO = silent; /* new YAHOO.widget.TabView(...) 等调用全部忽略，标签页由上面的代码处理 */
  window.OZONE = silent;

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
})();
