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
