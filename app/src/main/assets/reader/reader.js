/* 阅读页脚本：替代 Wikidot 自带的约 780 KB 脚本，只实现正文会用到的交互。 */
(function () {
  'use strict';
  var root = document.documentElement;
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
  }
  function isOpen(block) {
    var unfolded = directChild(block, 'collapsible-block-unfolded');
    return !!unfolded && unfolded.style.display !== 'none';
  }
  function selectTab(set, index) {
    var nav = directChild(set, 'yui-nav'), content = directChild(set, 'yui-content');
    if (!nav || !content) return;
    $$(':scope > li', nav).forEach(function (li, i) { li.classList.toggle('selected', i === index); });
    Array.prototype.forEach.call(content.children, function (panel, i) { panel.style.display = i === index ? 'block' : 'none'; });
    var chosen = nav.children[index];
    if (chosen) nav.scrollLeft = chosen.offsetLeft - nav.offsetLeft - 24;
  }
  /* 展开元素所在的折叠块和标签页，让它可见 */
  function reveal(element) {
    for (var node = element.parentElement; node && node !== document.body; node = node.parentElement) {
      if (node.classList.contains('collapsible-block') && !isOpen(node)) setFold(node, true);
      var content = node.parentElement;
      if (content && content.classList.contains('yui-content')) {
        selectTab(content.parentElement, Array.prototype.indexOf.call(content.children, node));
      }
    }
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
    $$('[style], [bgcolor], [color]', document.body).forEach(function (el) {
      if (el.closest('.r-head, .r-foot, .d-keep')) return;
      var style = el.style;
      if (/url\(/.test(style.backgroundImage) && !/hidden/.test(style.visibility)) { el.classList.add('d-keep'); return; }
      mark(el, 'c', darkText(style.color || el.getAttribute('color')));
      mark(el, 'b', darkBack(style.backgroundColor || el.getAttribute('bgcolor')));
      if (/gradient/.test(style.backgroundImage)) {
        mark(el, 'g', style.backgroundImage.replace(/rgba?\([^)]*\)|#[0-9a-f]{3,8}\b/gi, function (x) { return darkBack(x) || x; }));
      }
      var line = style.borderTopColor || style.borderLeftColor || style.borderBottomColor || style.borderRightColor;
      if (line) mark(el, 'l', darkLine(line));
      if (style.textShadow) el.classList.add('d-s');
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
      $$('iframe', modal).forEach(function (frame) { frame.remove(); });
      $$('hr', modal).forEach(function (hr) { hr.remove(); });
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
    $$('.collapsible-block-link').forEach(function (link) { if (!link.textContent.trim()) link.textContent = '更多信息'; });
    /* 跨站框架、返回按钮等功能框架在应用里没有意义；作者嵌入的 HTML 块给一个可用的高度 */
    $$('iframe').forEach(function (frame) {
      var src = frame.getAttribute('src') || '';
      if (!src || /interwiki|styleframe|backmodule|credit(%3A|:)|resize-iframe|translation(%3A|:)|licensing/i.test(src)) { frame.remove(); return; }
      var tall = parseInt(frame.style.height || frame.getAttribute('height'), 10);
      if (!tall) frame.classList.add('r-block');
      frame.loading = 'lazy';
    });
    var level = { dark: '#2f9e58', vlam: '#2b77c4', keneq: '#d9a400', ekhi: '#e07b1a', amida: '#c4342d', notice: '#2f9e58', caution: '#2b77c4', warning: '#d9a400', danger: '#e07b1a', critical: '#c4342d', '待观察': '#2f9e58', '需谨慎': '#2b77c4', '警告': '#d9a400', '危险': '#e07b1a', '危急': '#c4342d', '危殆': '#c4342d' };
    $$('.anom-bar .disrupt-class, .anom-bar .risk-class').forEach(function (box) {
      var text = box.querySelector('.class-text');
      var color = text && level[text.textContent.trim().toLowerCase()];
      if (color) { box.classList.add('r-lv'); box.style.setProperty('--lv', color); }
    });
    $$('img', main()).forEach(function (img, i) { img.decoding = 'async'; if (i > 2) img.loading = 'lazy'; });
  }

  /* ---------- 目录 ---------- */
  var headings = [];
  var sections = /^(项目(编号|等级|分级|名称)|特殊收容措施|收容措施|描述|說明|说明|附录|附錄|附件|补遗|補遺|事件|实验|實驗|访谈|訪談|采访|日志|日誌|历史|歷史|更新|前言|结语|注|物品|文件|记录|記錄)/;
  function toc() {
    headings = [];
    var labels = {};
    $$('p > strong:first-child', main()).forEach(function (el) { var t = el.textContent.trim(); labels[t] = (labels[t] || 0) + 1; });
    $$('h1, h2, h3, h4, h5, h6, p > strong:first-child, .collapsible-block-folded > a', main()).forEach(function (el) {
      if (el.closest('#toc, .licensebox, .content-panel, .anom-bar, .r-head, .r-foot')) return;
      var text = el.textContent.trim().replace(/\s+/g, ' ');
      if (!text) return;
      var tag = el.tagName, level;
      if (tag === 'STRONG') {
        /* SCP 文档大多不用标题，而是“描述：”这样的加粗段首 */
        var before = el.previousSibling;
        if (before && before.textContent.trim()) return;
        var after = el.nextSibling && el.nextSibling.textContent.trim();
        if (!/[:：]$/.test(text) && !/^[:：]/.test(after || '')) return;
        /* 反复出现的多半是对话里的人名 */
        if (text.length > 24 || (!sections.test(text) && (labels[text] > 1 || el.closest('blockquote, td, .collapsible-block-content')))) return;
        level = 2;
      } else level = tag === 'A' ? 3 : Math.min(3, +tag[1]);
      headings.push(el);
      headings[headings.length - 1].rLevel = level;
      headings[headings.length - 1].rText = text.replace(/[:：]$/, '').replace(/^[+▶►‡\-–—\s]+/, '').slice(0, 60) || text.slice(0, 60);
    });
    var top = window.scrollY + 120, current = -1;
    return headings.map(function (el, i) {
      var rect = el.getBoundingClientRect();
      if (rect.height && rect.top + window.scrollY <= top) current = i;
      return { text: el.rText, level: el.rLevel, i: i };
    }).map(function (item) { item.current = item.i === current; return item; });
  }
  function scrollToElement(el, smooth) {
    reveal(el);
    var top = parseFloat(getComputedStyle(root).getPropertyValue('--top')) || 0;
    window.scrollTo({ top: Math.max(0, el.getBoundingClientRect().top + window.scrollY - top - 16), behavior: smooth ? 'smooth' : 'auto' });
  }

  /* ---------- 阅读位置：记住屏幕顶端是第几个段落 ---------- */
  var touched = false, restoring = null, blocks = null;
  function blockList() { return blocks || (blocks = $$('p, li, h1, h2, h3, h4, h5, h6, tr, img, .collapsible-block-folded', main())); }
  function position() {
    var range = root.scrollHeight - window.innerHeight;
    var list = blockList(), anchor = '';
    for (var i = 0; i < list.length; i++) {
      var rect = list[i].getBoundingClientRect();
      if (rect.height && rect.bottom > 0) { anchor = i + ':' + Math.round(rect.top); break; }
    }
    return { t: 'position', fraction: range > 0 ? Math.min(1, Math.max(0, window.scrollY / range)) : 0, anchor: anchor };
  }
  function restore() {
    if (!restoring || touched) return;
    var parts = (restoring.anchor || '').split(':'), el = blockList()[+parts[0]];
    if (parts.length === 2 && el) {
      reveal(el);
      window.scrollTo(0, el.getBoundingClientRect().top + window.scrollY - +parts[1]);
    } else window.scrollTo(0, restoring.fraction * (root.scrollHeight - window.innerHeight));
  }
  var settle;
  window.addEventListener('scroll', function () {
    clearTimeout(settle);
    settle = setTimeout(function () { send(position()); }, 350);
    hideNote();
  }, { passive: true });
  window.addEventListener('touchstart', function () { touched = true; }, { passive: true });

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
      if (open && before < 0) scrollToElement(block, false);
      return;
    }
    var tab = event.target.closest('ul.yui-nav > li');
    if (tab) {
      event.preventDefault();
      selectTab(tab.closest('.yui-navset'), Array.prototype.indexOf.call(tab.parentElement.children, tab));
      return;
    }
    if (link && /^#./.test(link.getAttribute('href') || '')) {
      var target = document.getElementById(decodeURIComponent(link.getAttribute('href').slice(1)));
      event.preventDefault();
      if (target) scrollToElement(target, true);
      return;
    }
    if (link) return;
    if (!inNote && note) { hideNote(); return; }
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
      if (night) adaptForNight();
    },
    toc: function () { return JSON.stringify(toc()); },
    go: function (index) { if (headings[index]) scrollToElement(headings[index], false); },
    restore: function (fraction, anchor) { restoring = { fraction: fraction, anchor: anchor }; restore(); },
    top: function () { touched = true; window.scrollTo({ top: 0, behavior: window.scrollY < 12000 ? 'smooth' : 'auto' }); },
    expandAll: function () { $$('.collapsible-block').forEach(function (block) { setFold(block, true); }); },
    text: function () { return main().innerText; }
  };

  document.addEventListener('DOMContentLoaded', function () {
    tidy();
    if (root.classList.contains('night')) adaptForNight();
    if (window.__restore) { restoring = window.__restore; restore(); }
    send({ t: 'ready' });
  });
  window.addEventListener('load', function () { restore(); });
})();
