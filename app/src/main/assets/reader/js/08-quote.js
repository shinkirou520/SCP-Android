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
