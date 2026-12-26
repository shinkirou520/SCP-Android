/* ---------- 图片尺寸：告诉应用，下次打开直接留好位置 ---------- */
var sizes = [], sizeTimer = 0;
document.addEventListener('load', function (event) {
  var img = event.target;
  if (img.nodeName !== 'IMG' || !img.naturalWidth || img.hasAttribute('width')) return;
  sizes.push([img.getAttribute('src'), img.naturalWidth, img.naturalHeight]);
  clearTimeout(sizeTimer);
  sizeTimer = setTimeout(function () { send({ t: 'sizes', list: sizes }); sizes = []; }, 1000);
}, true);
