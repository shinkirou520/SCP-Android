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
