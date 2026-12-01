// Shared pieces for the in-app Web surfaces (browser pane and visible-session extractor).

// Full-page HTML over this size is treated as invalid (memory guard for runJavaScriptExt payloads).
export const MAX_WEB_HTML: number = 1500000;

const DOCUMENT_START_SCRIPT: string =
  `(function(){try{window.open=function(){return null;};}catch(e){}` +
  `document.addEventListener('click',function(e){var t=e.target;` +
  `while(t&&t.tagName!=='A'){t=t.parentElement;}` +
  `if(t&&t.getAttribute('target')){t.removeAttribute('target');}},true);` +
  `})();`;

export function documentStartScripts(): ScriptItem[] {
  const item: ScriptItem = { script: DOCUMENT_START_SCRIPT, scriptRules: ['*'] };
  return [item];
}
