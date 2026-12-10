// Shared pieces for the in-app Web surfaces (browser pane and visible-session extractor).

// Full-page HTML over this size is treated as invalid (memory guard for runJavaScriptExt payloads).
export const MAX_WEB_HTML: number = 1500000;

const DOCUMENT_START_SCRIPT: string =
  `(function(){try{window.open=function(){return null;};}catch(e){}` +
  `document.addEventListener('click',function(e){var t=e.target;` +
  `while(t&&t.tagName!=='A'){t=t.parentElement;}` +
  `if(t&&t.getAttribute('target')){t.removeAttribute('target');}},true);` +
  `})();`;

// Production douyin capture (spike-proven), two hydration channels by page
// form factor: PC-form UAs client-jump to the www page which hydrates via
// /aweme/v1/web/aweme/detail/ (a_bogus/msToken signed, responseType='json'
// makes responseText throw InvalidStateError — fallback JSON.stringify);
// mobile-form UAs (phone/tablet) render the douyin_ug share app in place and
// hydrate the same work via the same-origin /web/api/v2/aweme/iteminfo/ (or
// slidesinfo for gallery posts) — www URLs 302 to m.douyin.com there, so the
// www channel never fires. Keep-first: the opening page load is the
// page-blocking hydration of the visited work; later same-endpoint calls
// (related/prefetch) must not poison the slot, while SPA forward-nav staleness
// only ever surfaces as a stale temp page — write-back stays guarded by the
// URL identity gate. keep() requires an aweme_id in the payload: empty and
// guard responses (JSON.stringify('') is '""') must not occupy the slot.
// Mobile-form pages carry no www XHR at all — the SSR fallback in
// douyinStateScript covers them.
const DOUYIN_CAPTURE_SCRIPT: string =
  `(function(){` +
  `var SLOT='__FP_DY_DETAIL';` +
  `function hit(u){if(typeof u!=='string'){return false;}` +
  `return u.indexOf('/aweme/v1/web/aweme/detail/')>=0||` +
  `u.indexOf('/web/api/v2/aweme/iteminfo/')>=0||` +
  `u.indexOf('/web/api/v2/aweme/slidesinfo/')>=0;}` +
  `function keep(t){if(typeof t==='string'&&t.indexOf('"aweme_id"')>=0&&!window[SLOT]){window[SLOT]=t;}}` +
  `try{var oo=XMLHttpRequest.prototype.open;var os=XMLHttpRequest.prototype.send;` +
  `XMLHttpRequest.prototype.open=function(m,u){this.__fpU=(typeof u==='string')?u:'';` +
  `return oo.apply(this,arguments);};` +
  `XMLHttpRequest.prototype.send=function(){var x=this;` +
  `if(x.__fpU&&hit(x.__fpU)){x.addEventListener('load',function(){var t='';` +
  `try{t=x.responseText;}catch(e){try{t=x.response?JSON.stringify(x.response):'';}catch(e2){t='';}}` +
  `keep(t);});}` +
  `return os.apply(this,arguments);};}catch(e){}` +
  `try{var of=window.fetch;` +
  `if(of){window.fetch=function(i){var u=(typeof i==='string')?i:((i&&i.url)?i.url:'');` +
  `var p=of.apply(this,arguments);` +
  `if(u&&hit(u)){p.then(function(r){try{r.clone().text().then(function(t){keep(t);});}catch(e){}})` +
  `.catch(function(){});}` +
  `return p;};}}catch(e){}})();`;

export function documentStartScripts(): ScriptItem[] {
  const neutralizer: ScriptItem = { script: DOCUMENT_START_SCRIPT, scriptRules: ['*'] };
  const douyinCapture: ScriptItem = { script: DOUYIN_CAPTURE_SCRIPT, scriptRules: ['*'] };
  return [neutralizer, douyinCapture];
}
