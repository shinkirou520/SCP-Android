var root = document.documentElement;
/* 原版样式下只做交互，不改结构：作者的选择器要照原样匹配 */
var original = root.classList.contains('original');
var send = function (message) {
  if (window.scpReader) window.scpReader.postMessage(JSON.stringify(message));
};
var $$ = function (selector, scope) { return Array.prototype.slice.call((scope || document).querySelectorAll(selector)); };
var main = function () { return document.getElementById('page-content') || document.body; };
