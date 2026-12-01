// Weibo renders its detail page in JS behind a visitor gate, so the raw HTML
// is a shell and container guessing from it is unreliable. The text probe runs
// inside the rendered page to read the post body; the chrome-line filter then
// runs here on the returned text so nav / hot list / video controls never
// become article text. When no post container exists the caller must treat the
// run as failed rather than snapshot the whole page.
const CHROME_EXACT: string[] = [
  '登录', '注册', '推荐', '热门推荐', '热门榜单', '微博热搜', '我的', '热搜',
  '文娱', '社会', '科技', '生活', '体育', 'ACG', '同城', '返回', '公开', '/',
  'Video Player is loading.', 'Loaded: 0%', 'This is a modal window.',
  'Beginning of dialog window. Escape will cancel and close the window.',
  'End of dialog window.', '按住画面可移动小窗'
];
const CHROME_PREFIX: string[] = [
  'Current Time ', 'Duration ', 'TextColor ', 'Opacity ', 'Caption Area ',
  'Font Size ', '抱歉，该昵称目前不存在'
];
// A real post carries at least one letter/digit/CJK char. A quote-only or
// punctuation-only string is page chrome (e.g. a visit-gated quote
// placeholder) and must never be written as the article.
const MEANINGFUL_CHAR_REG: RegExp = new RegExp('[\\u4e00-\\u9fa5A-Za-z0-9]');
// Quote pairs Weibo wraps the whole post body in (the page hides them via CSS).
const QUOTE_PAIRS: string[][] = [
  ['"', '"'],
  ['\u201c', '\u201d'],
  ['\u2018', '\u2019'],
  ["'", "'"],
  ['\u300c', '\u300d'],
  ['\u300e', '\u300f']
];

export function isMeaningfulPostText(text: string): boolean {
  return MEANINGFUL_CHAR_REG.test(text);
}

export function weiboPostTextScript(): string {
  return `(function(){
    var sels=['[node-type="feed_list_content_full"]','[node-type="feed_list_content"]',
      '[class*="detail_wbtext"]','[class*="wbpro-feed-content"]','[class*="WB_text"]',
      '.WB_text','[class*="weibo-text"]','.weibo-text'];
    function ok(s){var m=s.match(/[\\u4e00-\\u9fa5A-Za-z0-9]/g);return !!m&&m.length>0;}
    // innerText needs layout (empty before render); textContent is
    // the reliable fallback. Same-selector longest wins; selectors are ranked
    // so the post container short-circuits before the comment list.
    function longest(sel){
      var nodes=document.querySelectorAll(sel),best='';
      for(var j=0;j<nodes.length;j++){
        var n=nodes[j];
        var t=((n.innerText||'')+'');
        if(t.trim().length===0)t=((n.textContent||'')+'');
        t=t.trim();
        if(ok(t)&&t.length>best.length)best=t;
      }
      return best;
    }
    for(var i=0;i<sels.length;i++){
      var v=longest(sels[i]);
      if(v.length>0)return v;
    }
    return '';
  })()`;
}

export function cleanWeiboPostText(text: string): string {
  if (text.length === 0) {
    return '';
  }
  const decoded = decodeLiteralBreaks(text);
  const normalized = decoded.split('\r\n').join('\n').split('\r').join('\n');
  const lines = normalized.split('\n');
  const kept: string[] = [];
  let lastBlank = false;
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (line.length === 0) {
      // Keep one blank line as a paragraph break; collapse runs of blanks.
      if (kept.length > 0 && !lastBlank) {
        kept.push('');
        lastBlank = true;
      }
      continue;
    }
    if (isChromeLine(line)) {
      continue;
    }
    kept.push(line);
    lastBlank = false;
  }
  while (kept.length > 0 && kept[kept.length - 1] === '') {
    kept.pop();
  }
  const joined = stripWrappingQuotes(kept.join('\n'));
  return isMeaningfulPostText(joined) ? joined : '';
}

// The rendered container sometimes yields a JSON-ish string: line breaks are
// the two literal chars "\n" and the whole body is wrapped in a pair of quotes
// (the page hides those quotes visually). Decode the former so the reader can
// paragraph on them.
function decodeLiteralBreaks(text: string): string {
  return text.split('\\r\\n').join('\n')
    .split('\\n').join('\n')
    .split('\\r').join('\n')
    .split('\\t').join(' ');
}

// Strip only a matching quote pair that wraps the entire body. A quote that
// merely sat inside the text (or at just one end) is left untouched.
function stripWrappingQuotes(text: string): string {
  let current = text.trim();
  let changed = true;
  while (changed && current.length >= 2) {
    changed = false;
    for (let i = 0; i < QUOTE_PAIRS.length; i++) {
      const open = QUOTE_PAIRS[i][0];
      const close = QUOTE_PAIRS[i][1];
      if (current.startsWith(open) && current.endsWith(close)) {
        current = current.substring(open.length, current.length - close.length).trim();
        changed = true;
        break;
      }
    }
  }
  return current;
}

function isChromeLine(line: string): boolean {
  for (let i = 0; i < CHROME_EXACT.length; i++) {
    if (line === CHROME_EXACT[i]) {
      return true;
    }
  }
  for (let i = 0; i < CHROME_PREFIX.length; i++) {
    if (line.indexOf(CHROME_PREFIX[i]) === 0) {
      return true;
    }
  }
  return false;
}
