// Weibo renders its detail page in JS behind a visitor gate, so the raw HTML
// is a shell and container guessing from it is unreliable. The probe runs
// inside the rendered page: it picks the post text container first, collects
// pictures from the surrounding post card (ancestors first, the container
// itself as fallback for variants that nest the picture grid in it), resolves
// the video cover from the player area, and never climbs past the post card,
// so comment and recommendation frames cannot contribute. The chrome-line
// filter then runs here on the returned text. When no post container exists
// the caller must treat the run as failed rather than snapshot the whole page.
import { ArticleBlock, ArticleDocument } from '../model/Article';
import { PlatformKind, platformKindTag } from './PlatformLink';
import { decodeBridgeIfEscaped } from './WebBridge';

const TEXT_IMAGES_SEPARATOR: string = '\u001F';
const IMAGE_SEPARATOR: string = '\u001E';
const MAX_WEIBO_IMAGES: number = 100;
const CHROME_EXACT: string[] = [
  '登录', '注册', '推荐', '热门推荐', '热门榜单', '微博热搜', '我的', '热搜',
  '文娱', '社会', '科技', '生活', '体育', 'ACG', '同城', '返回', '公开', '/',
  'Video Player is loading.', 'Loaded: 0%', 'This is a modal window.',
  'Beginning of dialog window. Escape will cancel and close the window.',
  'End of dialog window.', '按住画面可移动小窗', '播放视频'
];
const CHROME_PREFIX: string[] = [
  'Current Time ', 'Duration ', 'TextColor ', 'Opacity ', 'Caption Area ',
  'Font Size ', '抱歉，该昵称目前不存在'
];
// The wbpro variant nests the whole player inside the text container, so its
// overlay rides along the post text: the duration stamp and the view counter
// arrive as standalone lines and must be dropped before paragraph assembly.
const CHROME_DURATION_REG: RegExp = new RegExp('^\\d{1,2}(:\\d{2}){1,2}(\\.\\d+)?$');
const CHROME_VIEWCOUNT_REG: RegExp = new RegExp('^\\d[\\d,]*(\\.\\d+)?[万亿wW]?次(观看|播放)$');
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

export class WeiboPostBody {
  text: string = '';
  images: string[] = [];
  // The script appends poster+duration segments only when the post card owns
  // a <video> element; hasVideo drives the video block in weiboPostDocument.
  hasVideo: boolean = false;
  videoPoster: string = '';
  videoDuration: number = 0;
}

export function weiboPostBodyScript(): string {
  return `(function(){
    var sels=['[node-type="feed_list_content_full"]','[node-type="feed_list_content"]',
      '[class*="detail_wbtext"]','[class*="wbpro-feed-content"]','[class*="WB_text"]',
      '.WB_text','[class*="weibo-text"]','.weibo-text'];
    function ok(s){var m=s.match(/[\\u4e00-\\u9fa5A-Za-z0-9]/g);return !!m&&m.length>0;}
    // innerText needs layout (empty before render); textContent is
    // the reliable fallback. Same-selector longest wins; selectors are ranked
    // so the post container short-circuits before the comment list.
    function textOf(n){
      var t=((n.innerText||'')+'');
      if(t.trim().length===0)t=((n.textContent||'')+'');
      return t.trim();
    }
    function nodeFor(sel){
      var nodes=document.querySelectorAll(sel),best=null,bestLen=0;
      for(var j=0;j<nodes.length;j++){
        var n=nodes[j];
        var t=textOf(n);
        if(ok(t)&&t.length>bestLen){best=n;bestLen=t.length;}
      }
      return best;
    }
    var node=null;
    for(var i=0;i<sels.length;i++){
      node=nodeFor(sels[i]);
      if(node)break;
    }
    if(!node)return '';
    // Pictures live in a sibling container of the text node on most variants
    // (m.weibo.cn: .woo-picture/.weibo-media; weibo.com: .picture/media-prev),
    // but the wbpro variant nests the picture grid inside the text container —
    // the two-phase collection below covers both shapes.
    function isPic(img){
      var names=((img.getAttribute('class')||'')+' '+(img.getAttribute('id')||'')).toLowerCase();
      if(/(^|[\\s_-])(emoji|emoticon|avatar|portrait|qrcode|player|video|cover)([\\s_-]|$)/.test(names))return false;
      var src=((img.getAttribute('src')||'')+' '+((img.getAttribute('data-src')||'')+'')).toLowerCase();
      // h5.sinaimg.cn serves Weibo UI assets (vip badges, timeline card
      // decorations); post media lives on wx*/ww* subdomains only.
      if(src.indexOf('h5.sinaimg.cn')>=0)return false;
      return src.indexOf('sinaimg.cn')>=0;
    }
    // The post card bounds every climb: beyond it live recommendation and
    // comment panels whose media must never join the post (wbpro cards are
    // <article class="woo-panel-main">).
    function isCard(el){
      return el.tagName==='ARTICLE'||
        String(el.getAttribute('class')||'').indexOf('woo-panel-main')>=0;
    }
    function collect(el,skipInside){
      var out=[],seen={};
      if(!el)return out;
      var imgs=el.querySelectorAll('img');
      for(var k=0;k<imgs.length;k++){
        var img=imgs[k];
        if(!isPic(img))continue;
        // In the outside-node phase, inline imgs inside the text container
        // (link icons, inline emoji) are text decorations; skipping them
        // also keeps the climb from stopping at the text node before it
        // reaches the sibling picture area. The inside-node fallback drops
        // the skip so variants that nest the picture grid in the text
        // container keep their real pictures.
        if(skipInside&&node.contains(img))continue;
        var src=((img.getAttribute('src')||'')+'').trim();
        if(src.length===0)src=((img.getAttribute('data-src')||'')+'').trim();
        if(src.length===0||seen[src])continue;
        seen[src]=1;
        out.push(src);
      }
      return out;
    }
    // Phase 1 climbs the text container's ancestors (sibling picture areas)
    // with the inline exclusion on and stops at the post card; phase 2 falls
    // back to the text container itself for variants that nest the picture
    // grid there, letting isPic filter decorations on its own.
    var images=[],holder=node;
    var nodeText=textOf(node);
    for(var d=0;d<4&&holder;d++){
      if(d>0&&textOf(holder).length>nodeText.length*3+200)break;
      images=collect(holder,true);
      if(images.length>0)break;
      if(isCard(holder))break;
      holder=holder.parentElement;
    }
    if(images.length===0)images=collect(node,false);
    // A video post owns a <video> element in the same card. Weibo's player
    // often leaves the poster attribute empty (the cover is a plain img in
    // the player area), so resolve the cover from the rendered image when
    // the attribute is missing.
    function videoOf(el){
      if(!el)return null;
      var vids=el.querySelectorAll('video');
      if(vids.length===0)return null;
      var v=vids[0];
      var dur=parseFloat(v.duration);
      if(isNaN(dur)||dur<0)dur=parseFloat(v.getAttribute('duration')||'0')||0;
      return {el:v,poster:((v.getAttribute('poster')||'')+'').trim(),dur:dur};
    }
    // Cover lookup walks up from the <video> only (≤5 levels, same text
    // guard as the other climbs), so cover-named classes elsewhere in the
    // card cannot leak in. Candidate classes are checked with the opposite
    // bias of isPic: cover/poster-named classes mark the cover here.
    // Candidates must be post media on sinaimg (never h5 UI assets — a vip
    // badge as fallback cover is worse than an empty one). The wbpro variant
    // nests the whole player inside the text container, so the text-container
    // exclusion must not apply here — the player-area bounds and the class
    // gates are the only filters.
    function coverImgOf(v){
      var p=v.parentElement;
      for(var d3=0;d3<5&&p;p=p.parentElement,d3++){
        if(d3>0&&textOf(p).length>nodeText.length*3+200)break;
        var imgs=p.querySelectorAll('img');
        var fallback='';
        for(var k=0;k<imgs.length;k++){
          var img=imgs[k];
          var names=((img.getAttribute('class')||'')+' '+(img.getAttribute('id')||'')).toLowerCase();
          if(/(^|[\\s_-])(emoji|emoticon|avatar|portrait|qrcode)([\\s_-]|$)/.test(names))continue;
          var src=((img.getAttribute('src')||'')+'').trim();
          if(src.length===0)src=((img.getAttribute('data-src')||'')+'').trim();
          if(src.indexOf('http://')!==0&&src.indexOf('https://')!==0&&src.indexOf('//')!==0)continue;
          var low=src.toLowerCase();
          if(low.indexOf('sinaimg.cn')<0||low.indexOf('h5.sinaimg.cn')>=0)continue;
          if(names.indexOf('cover')>=0||names.indexOf('poster')>=0)return src;
          if(!fallback)fallback=src;
        }
        if(fallback)return fallback;
        if(isCard(p))break;
      }
      return '';
    }
    var video=null,vh=node;
    for(var d2=0;d2<4&&!video&&vh;d2++){
      if(d2>0&&textOf(vh).length>nodeText.length*3+200)break;
      video=videoOf(vh);
      if(!video&&isCard(vh))break;
      vh=vh.parentElement;
    }
    if(video&&video.poster.length===0)video.poster=coverImgOf(video.el);
    var out=textOf(node)+String.fromCharCode(31)+images.join(String.fromCharCode(30));
    if(video)out+=String.fromCharCode(31)+video.poster+String.fromCharCode(31)+Math.max(0,Math.round(video.dur));
    return out;
  })()`;
}

// runJavaScriptExt hands back a JSON-escaped string: the control-character
// separators arrive as the literal "\u001F"/"\u001E" text, quotes as \" and
// newlines as \n. The shared bridge decoder handles that one level. The
// script returns "text \u001F images [\u001F poster \u001F duration]" — the
// poster/duration tail exists only for video posts.
export function parseWeiboPostBody(raw: string): WeiboPostBody {
  const body = new WeiboPostBody();
  if (raw.length === 0) {
    return body;
  }
  const decoded = decodeBridgeIfEscaped(raw);
  const unwrapped = stripBridgeWrapper(decoded);
  const segments = unwrapped.split(TEXT_IMAGES_SEPARATOR);
  body.text = segments.length > 0 ? segments[0] : '';
  const imagePart = segments.length > 1 ? segments[1] : '';
  if (imagePart.length > 0) {
    const seen = new Set<string>();
    const parts = imagePart.split(IMAGE_SEPARATOR);
    for (let i = 0; i < parts.length; i++) {
      const url = normalizeWeiboImageUrl(trimImagePart(parts[i]));
      if (url.length === 0 || seen.has(url)) {
        continue;
      }
      seen.add(url);
      body.images.push(url);
    }
  }
  if (segments.length >= 3) {
    body.hasVideo = true;
    body.videoPoster = normalizeWeiboImageUrl(trimImagePart(segments[2]));
    if (segments.length >= 4) {
      body.videoDuration = weiboDurationValueOf(segments[3]);
    }
  }
  return body;
}

// The duration segment is a decimal string ("61.4"); garbage clamps to 0.
function weiboDurationValueOf(part: string): number {
  const trimmed = part.trim();
  if (trimmed.length === 0) {
    return 0;
  }
  const value = parseFloat(trimmed);
  return isNaN(value) || value < 0 ? 0 : Math.round(value);
}

// The bridge occasionally hands the whole return value back as one JSON string:
// the post text then starts with the opening quote and the last image carries
// the closing one. Strip that wrapper before splitting so the final image URL
// is not poisoned with a trailing quote (all size fallbacks 404 on it).
function stripBridgeWrapper(input: string): string {
  if (input.length >= 2 && input.charAt(0) === '"' && input.charAt(input.length - 1) === '"') {
    return input.substring(1, input.length - 1);
  }
  return input;
}

// A URL part pasted through the bridge should never keep surrounding quotes or
// line whitespace; a trailing quote made the last Weibo picture unloadable.
function trimImagePart(input: string): string {
  let start = 0;
  let end = input.length;
  while (start < end && isImagePartEdge(input.charAt(start))) {
    start = start + 1;
  }
  while (end > start && isImagePartEdge(input.charAt(end - 1))) {
    end = end - 1;
  }
  return input.substring(start, end);
}

function isImagePartEdge(ch: string): boolean {
  return ch === '"' || ch === '\'' || ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r';
}

export function normalizeWeiboImageUrl(raw: string): string {
  let url = raw.trim();
  if (url.length === 0) {
    return '';
  }
  if (url.substring(0, 2) === '//') {
    url = `https:${url}`;
  } else if (url.substring(0, 7).toLowerCase() === 'http://') {
    url = `https://${url.substring(7)}`;
  }
  if (url.indexOf('.gif') >= 0) {
    return url;
  }
  return url.split('/orj360/').join('/mw2000/');
}

// Sinaimg size variants (orj360/large/mw2000) and wx* sibling subdomains all
// serve the same file, so the cover resolves to the same basename even when
// the collected URL differs in size path or host. Compare by basename after
// normalizeWeiboImageUrl has collapsed the upgrade paths.
function imageBasenameOf(url: string): string {
  let path = url;
  const query = path.indexOf('?');
  if (query >= 0) {
    path = path.substring(0, query);
  }
  const hash = path.indexOf('#');
  if (hash >= 0) {
    path = path.substring(0, hash);
  }
  const slash = path.lastIndexOf('/');
  return (slash >= 0 ? path.substring(slash + 1) : path).toLowerCase();
}

// The video block's play page is the post URL itself (appUriOf derives the
// weibo app uri from it); without one the card cannot open, so it is skipped.
export function weiboPostDocument(raw: string, pageUrl: string = ''): ArticleDocument {
  const body = parseWeiboPostBody(raw);
  const cleaned = cleanWeiboPostText(body.text);
  const document = ArticleDocument.fromPlainText(cleaned);
  const willRenderVideo = body.hasVideo && pageUrl.length > 0;
  // The cover was resolved from the player area, which the content-picture
  // climb may also reach: drop the content image that is the cover itself so
  // the video card does not duplicate it as a standalone picture above.
  // Only when the video block will exist — without a play page the image
  // stays as a content picture instead of being dropped with no replacement.
  const coverName = willRenderVideo && body.videoPoster.length > 0 ?
    imageBasenameOf(body.videoPoster) : '';
  for (let i = 0; i < body.images.length && i < MAX_WEIBO_IMAGES; i++) {
    if (coverName.length > 0 && imageBasenameOf(body.images[i]) === coverName) {
      continue;
    }
    document.blocks.push(ArticleBlock.image(body.images[i], '', 0, 0));
  }
  if (willRenderVideo) {
    document.blocks.push(ArticleBlock.video(platformKindTag(PlatformKind.WEIBO),
      pageUrl, '', body.videoPoster, firstLineOf(cleaned), body.videoDuration));
  }
  return document;
}

function firstLineOf(text: string): string {
  const lineBreak = text.indexOf('\n');
  const line = lineBreak >= 0 ? text.substring(0, lineBreak) : text;
  return line.trim();
}

export function cleanWeiboPostText(text: string): string {
  if (text.length === 0) {
    return '';
  }
  const decoded = decodeLiteralBreaks(text);
  // Zero-width spaces and the BOM sneak between glyphs and poison search and
  // highlight; the zero-width joiner stays (emoji sequences depend on it).
  const zeroStripped = decoded.split('\u200B').join('').split('\uFEFF').join('');
  const normalized = zeroStripped.split('\r\n').join('\n').split('\r').join('\n');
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
  if (CHROME_DURATION_REG.test(line) || CHROME_VIEWCOUNT_REG.test(line)) {
    return true;
  }
  return false;
}
