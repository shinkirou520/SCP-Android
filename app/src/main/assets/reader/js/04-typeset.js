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
  /* 收起的部分整块跳过，打开时再处理 */
  var walker = document.createTreeWalker(scope, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, function (node) {
    if (node.nodeType === 3) return NodeFilter.FILTER_ACCEPT;
    return node.classList.contains('r-wait') ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP;
  }), found = [], node;
  while ((node = walker.nextNode())) if (node.data.indexOf('█') >= 0 || node.data.indexOf('■■') >= 0) found.push(node);
  found.forEach(function (node) {
    var host = node.parentElement;
    if (host.closest('.code, pre, tt, script, style, textarea, svg')) return;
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
