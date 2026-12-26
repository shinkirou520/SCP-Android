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
