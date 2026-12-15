import { ArticleBlock, ArticleBlockType, ArticleDocument, ArticleLink } from '../../model/Article';
import { Limits } from '../../common/Constants';
import { domainOf, resolveHttpUrl } from '../../common/UrlUtil';
import { platformKindTag, platformVideoOf } from '../../common/PlatformLink';

const LINE_BREAK_MARKER: string = '\uE000';
const LINK_OPEN: string = '\uE010';
const LINK_URL_END: string = '\uE011';
const LINK_CLOSE: string = '\uE012';
const MAX_LINKS_PER_BLOCK: number = 100;
const MAX_IMAGES_PER_ARTICLE: number = 100;
const MAX_VIDEOS_PER_ARTICLE: number = 100;
// WeChat articles embed Tencent video players under v.qq.com (two path
// shapes); the iframe / poster-<img> wrappers are the only video carriers
// there, so they are recognized by host rather than by platform kind.
const RE_QQ_VIDEO_PAGE: RegExp = new RegExp('^https?://v\\.qq\\.com/(?:txp/)?iframe/player\\.html', 'i');
const RE_QQ_VIDEO_VID: RegExp = new RegExp('[?&]vid=([^&]+)', 'i');
const MIN_IMAGE_EDGE: number = 64;
const IMAGE_DECOR_TOKENS: string[] = [
  'emoji', 'emoticon', 'avatar', 'qrcode', 'pixel', 'tracking', 'video', 'player', 'cover',
  'vip', 'tag', 'icon', 'identity', 'badge', 'logo', 'level', 'expert', 'medal', 'honor',
  'collect', 'heart', 'renew', 'read'
];
// Hosts that only serve site chrome (badges, level icons, avatars, ads). Real
// CSDN article images live on i-blog./img-blog. subdomains, so an exact host
// match here never touches them.
const SITE_UI_ASSET_HOSTS: string[] = [
  'csdnimg.cn', 'i-operation.csdnimg.cn', 'img-home.csdnimg.cn', 'profile-avatar.csdnimg.cn'
];
// When a container candidate only wraps a slightly longer sibling (page title,
// author block, toolbar), prefer the inner real-content container. 300 chars
// covers CSDN's title+author+toolbar chrome (~191) without swallowing pages
// whose outer candidate holds the actual article.
const WRAPPER_TEXT_SLACK: number = 300;
// A leading <ul>/<ol> whose text is short is a tag/category nav, not a body
// list. Longer leading lists are treated as real content.
const LEADING_LIST_MAX_TEXT: number = 160;
const RE_BLOCK_TAG_OPEN: RegExp = new RegExp(
  '<\\s*(div|p|h[1-6]|ul|ol|section|article|table|blockquote|pre)\\b', 'i'
);
const RE_MEDIA_OPEN: RegExp = new RegExp('<\\s*(img|video|iframe|picture|source|svg)\\b', 'i');
// Leading blocks whose name marks them as site chrome (table of contents /
// catalog). Dropped only at the start of the container.
const LEADING_CHROME_TOKENS: string[] = [
  'toc', 'catalog', 'catalogue', 'directory', 'mulu',
  'article-header', 'article-info', 'article-bar', 'article-type', 'blog-info', 'info-box'
];
const MIN_CONTAINER_SCORE: number = 200;
// Weibo posts are routinely shorter than a normal article container, and the
// surrounding nav / hot list / comment frame dwarfs the body ratio, so the
// generic 50%-of-body gate can never accept them. The marker is explicit
// (node-type / dedicated class), so a low text floor is safe here.
const WEIBO_POST_MIN_SCORE: number = 1;
const KNOWN_TAGS: string[] = [
  'html', 'body', 'head', 'title', 'meta', 'link', 'script', 'style', 'noscript',
  'svg', 'iframe', 'template', 'canvas', 'nav', 'header', 'footer', 'aside', 'form',
  'button', 'select', 'option', 'optgroup', 'textarea', 'input', 'label', 'fieldset',
  'legend', 'article', 'main', 'section', 'div', 'span', 'p', 'br', 'hr', 'blockquote',
  'pre', 'code', 'ul', 'ol', 'li', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'table',
  'thead', 'tbody', 'tfoot', 'tr', 'td', 'th', 'caption', 'colgroup', 'col',
  'figure', 'figcaption', 'img', 'picture', 'source', 'video', 'audio', 'track',
  'a', 'strong', 'em', 'b', 'i', 'u', 's', 'small', 'sub', 'sup', 'mark', 'del',
  'ins', 'dl', 'dt', 'dd', 'address', 'details', 'summary', 'time', 'abbr', 'cite',
  'q', 'ruby', 'rt', 'rp', 'bdi', 'bdo', 'wbr', 'area', 'map', 'object', 'param',
  'embed', 'font', 'center', 'big', 'tt', 'strike', 'acronym'
];
const META_NAME_PATTERN: string =
  '(class|id)\\s*=\\s*["\\\']([^"\\\']*(post-meta|entry-meta|article-meta|meta-info|metadata|byline|author|dateline|post-header|entry-header|post-info|entry-info|post-tags|entry-tags|tag-list)[^"\\\']*)["\\\']';
// Names are matched token by token so words like "downloads", "uploads" or
// "unavailable" do not get removed by a bare "ads"/"nav" substring.
// 'appbanner' covers zhihu's CamelCase AppBanner download card, which 'banner'
// cannot reach: the CamelCase name has no separator to split a piece from.
const JUNK_NAME_PIECES: string[] = [
  'comment', 'comments', 'share', 'related', 'recommend', 'advert', 'ads',
  'banner', 'appbanner', 'cookie', 'breadcrumb', 'social', 'sidebar', 'subscribe', 'toolbar',
  'nav', 'navigation', 'menu', 'footer', 'baseline', 'metadata', 'compat',
  'byline', 'author', 'dateline'
];
const JUNK_NAME_EXACT: string[] = [
  'post-meta', 'entry-meta', 'article-meta', 'meta-info', 'post-header',
  'entry-header', 'post-info', 'entry-info', 'post-tags', 'entry-tags',
  'tag-list', 'article-list'
];
const STRONG_TEASER_NAMES: string[] = ['teaser', 'recommend', 'related', 'promo'];
const WEAK_TEASER_NAMES: string[] = ['card', 'summary'];
const TITLE_SITE_SEPARATORS: string[] = [
  ' - ', ' | ', ' · ', ' — ', ' – ', '｜', '|', '·', '—', '–'
];

// Hoisted: these run once per block (or once per tag) and compiling them inside
// the scanner dominates extraction time on long documents.
const TOKEN_REG: RegExp = new RegExp('<[a-zA-Z/!?][^>]*>|[^<]+|<', 'g');
const HREF_REG: RegExp = new RegExp("href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", 'i');
const NUMERIC_ENTITY_REG: RegExp = new RegExp('&#(x?[0-9a-fA-F]+);', 'g');
const TRAILING_WS_REG: RegExp = new RegExp('[ \\t]+$', 'g');
const WS_RUN_REG: RegExp = new RegExp('\\s+', 'g');
const TAG_STRIP_REG: RegExp = new RegExp('<[a-zA-Z/!?][^>]*>', 'g');
const BR_REG: RegExp = new RegExp('<br\\s*/?>', 'gi');
const BLOCK_END_REG: RegExp = new RegExp('</(p|div|li|h[1-6]|blockquote|pre)>', 'gi');
const INLINE_WS_REG: RegExp = new RegExp('[ \\t\\r]+', 'g');
const BLANK_RUN_REG: RegExp = new RegExp('\\n\\s*\\n+', 'g');
const JUNK_ATTR_REG: RegExp = new RegExp('(class|id)\\s*=\\s*["\\\']([^"\\\']*)["\\\']', 'gi');
const NAME_SPLIT_REG: RegExp = new RegExp('[\\s]+');
const PIECE_SPLIT_REG: RegExp = new RegExp('[-_]+');
const META_NAME_REG: RegExp = new RegExp(META_NAME_PATTERN, 'i');
const META_LINE_PUNCT_REG: RegExp = new RegExp('[。！？.!?]');
const DIGIT_REG: RegExp = new RegExp('[0-9]');
// Container scan opener shared by the Weibo post picker and the generic
// candidate picker. Stateful ('g'), so every user resets lastIndex first.
const DIV_SECTION_OPEN_REG: RegExp = new RegExp('<(div|section)\\b[^>]*>', 'gi');
const WEIBO_POST_ATTR_REG: RegExp = new RegExp(
  '(node-type\\s*=\\s*["\\\'][^"\\\']*feed_list_content)|(class\\s*=\\s*["\\\'][^"\\\']*(weibo-text|wb_text))',
  'i'
);
const TAG_TOKEN_CACHE: Map<string, RegExp> = new Map<string, RegExp>();
const ATTR_CACHE: Map<string, RegExp> = new Map<string, RegExp>();

const ENTITY_PAIRS: string[][] = [
  ['&nbsp;', ' '],
  ['&mdash;', '\u2014'],
  ['&ndash;', '\u2013'],
  ['&hellip;', '\u2026'],
  ['&rsquo;', '\u2019'],
  ['&lsquo;', '\u2018'],
  ['&rdquo;', '\u201D'],
  ['&ldquo;', '\u201C'],
  ['&laquo;', '\u00AB'],
  ['&raquo;', '\u00BB'],
  ['&middot;', '\u00B7'],
  ['&bull;', '\u2022'],
  ['&copy;', '\u00A9'],
  ['&reg;', '\u00AE'],
  ['&trade;', '\u2122'],
  ['&deg;', '\u00B0'],
  ['&times;', '\u00D7'],
  ['&divide;', '\u00F7'],
  ['&frac12;', '\u00BD'],
  ['&euro;', '\u20AC'],
  ['&pound;', '\u00A3'],
  ['&yen;', '\u00A5'],
  ['&lt;', '<'],
  ['&gt;', '>'],
  ['&quot;', '"'],
  ['&apos;', '\''],
  ['&#39;', '\''],
  ['&amp;', '&']
];

class EntityPatternTable {
  readonly patterns: RegExp[] = [];

  constructor() {
    for (let i = 0; i < ENTITY_PAIRS.length; i++) {
      this.patterns.push(new RegExp(ENTITY_PAIRS[i][0], 'g'));
    }
  }
}

const ENTITY_PATTERNS: RegExp[] = new EntityPatternTable().patterns;

function tagTokenReg(tagName: string): RegExp {
  const cached = TAG_TOKEN_CACHE.get(tagName);
  if (cached !== undefined) {
    cached.lastIndex = 0;
    return cached;
  }
  const reg = new RegExp('<' + tagName + '\\b[^>]*>|<\\/' + tagName + '\\s*>', 'gi');
  TAG_TOKEN_CACHE.set(tagName, reg);
  return reg;
}

class ElementRange {
  start: number = 0;
  end: number = 0;

  static of(start: number, end: number): ElementRange {
    const range = new ElementRange();
    range.start = start;
    range.end = end;
    return range;
  }
}

function attrValueOf(token: string, name: string): string {
  let reg = ATTR_CACHE.get(name);
  if (reg === undefined) {
    reg = new RegExp('(?:^|\\s)' + name + '\\s*=\\s*(?:"([^"]*)"|\'([^\']*)\'|([^\\s>]+))', 'i');
    ATTR_CACHE.set(name, reg);
  }
  reg.lastIndex = 0;
  const match = reg.exec(token);
  if (match === null) {
    return '';
  }
  let value = '';
  if (typeof match[1] === 'string' && match[1].length > 0) {
    value = match[1];
  } else if (typeof match[2] === 'string' && match[2].length > 0) {
    value = match[2];
  } else if (typeof match[3] === 'string') {
    value = match[3];
  }
  return decodeEntities(value).trim();
}

function imageEdgeOf(token: string, name: string): number {
  const raw = attrValueOf(token, name).toLowerCase().split('px').join('');
  const value = parseInt(raw, 10);
  return isNaN(value) || value < 0 ? 0 : value;
}

function bestSrcsetUrl(srcset: string): string {
  const candidates = srcset.split(',');
  let firstUrl = '';
  let bestUrl = '';
  let bestWidth = -1;
  for (let i = 0; i < candidates.length; i++) {
    const candidate = candidates[i].trim();
    if (candidate.length === 0) {
      continue;
    }
    let candidateUrl = candidate;
    let descriptor = '';
    const space = candidate.indexOf(' ');
    if (space > 0) {
      candidateUrl = candidate.substring(0, space).trim();
      descriptor = candidate.substring(space + 1).trim();
    }
    if (candidateUrl.length === 0) {
      continue;
    }
    if (firstUrl.length === 0) {
      firstUrl = candidateUrl;
    }
    if (descriptor.length > 1 && descriptor.charAt(descriptor.length - 1).toLowerCase() === 'w') {
      const width = parseInt(descriptor.substring(0, descriptor.length - 1), 10);
      if (!isNaN(width) && width > bestWidth) {
        bestWidth = width;
        bestUrl = candidateUrl;
      }
    }
  }
  return bestUrl.length > 0 ? bestUrl : firstUrl;
}

function isDecorativeImage(token: string): boolean {
  const names = `${attrValueOf(token, 'class')} ${attrValueOf(token, 'id')}`.toLowerCase();
  if (names.trim().length === 0) {
    return false;
  }
  const chunks = names.split(NAME_SPLIT_REG);
  for (let i = 0; i < chunks.length; i++) {
    const pieces = chunks[i].split(PIECE_SPLIT_REG);
    for (let j = 0; j < pieces.length; j++) {
      for (let k = 0; k < IMAGE_DECOR_TOKENS.length; k++) {
        if (pieces[j] === IMAGE_DECOR_TOKENS[k]) {
          return true;
        }
      }
    }
  }
  return false;
}

function isSiteUiAssetUrl(url: string): boolean {
  const host = domainOf(url);
  if (host.length === 0) {
    return false;
  }
  return SITE_UI_ASSET_HOSTS.indexOf(host) >= 0;
}

function isSpaceChar(ch: string): boolean {
  return ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r';
}

function leadingTagName(openTag: string): string {
  if (openTag.charAt(1) === '!') {
    return '!doctype';
  }
  let start = openTag.charAt(1) === '/' ? 2 : 1;
  while (start < openTag.length && isSpaceChar(openTag.charAt(start))) {
    start = start + 1;
  }
  let end = start;
  while (end < openTag.length) {
    const ch = openTag.charAt(end);
    if (isSpaceChar(ch) || ch === '/' || ch === '>') {
      break;
    }
    end = end + 1;
  }
  return openTag.substring(start, end).toLowerCase();
}

// True when any class/id chunk, or any hyphen/underscore piece of one, is in
// `tokens`. Whole-chunk matching lets multi-word names like `article-header`
// match without also matching the bare `header` piece used by real body divs.
function attrsHaveAnyToken(openTag: string, tokens: string[]): boolean {
  const attr = JUNK_ATTR_REG;
  attr.lastIndex = 0;
  let match = attr.exec(openTag);
  while (match !== null) {
    const chunks = match[2].toLowerCase().split(NAME_SPLIT_REG);
    for (let i = 0; i < chunks.length; i++) {
      const chunk = chunks[i];
      if (chunk.length > 0 && tokens.indexOf(chunk) >= 0) {
        return true;
      }
      const pieces = chunk.split(PIECE_SPLIT_REG);
      for (let j = 0; j < pieces.length; j++) {
        if (pieces[j].length > 0 && tokens.indexOf(pieces[j]) >= 0) {
          return true;
        }
      }
    }
    match = attr.exec(openTag);
  }
  return false;
}

function isQqVideoPlayer(pageUrl: string): boolean {
  return RE_QQ_VIDEO_PAGE.test(pageUrl);
}

function qqVideoIdOf(pageUrl: string): string {
  const match = RE_QQ_VIDEO_VID.exec(pageUrl);
  return match === null ? '' : match[1];
}

// The duration attribute is a decimal string ("61.4"); garbage clamps to 0.
function videoDurationOf(token: string): number {
  const raw = attrValueOf(token, 'duration');
  if (raw.length === 0) {
    return 0;
  }
  const value = parseFloat(raw);
  return isNaN(value) || value < 0 ? 0 : Math.round(value);
}

class ArticleRange {
  start: number = 0;
  openEnd: number = 0;
  closeStart: number = 0;
  end: number = 0;

  static of(start: number, openEnd: number, closeStart: number, end: number): ArticleRange {
    const range = new ArticleRange();
    range.start = start;
    range.openEnd = openEnd;
    range.closeStart = closeStart;
    range.end = end;
    return range;
  }
}

class ContainerCandidate {
  html: string = '';
  score: number = 0;
  semantic: boolean = false;

  static of(html: string, score: number, semantic: boolean): ContainerCandidate {
    const candidate = new ContainerCandidate();
    candidate.html = html;
    candidate.score = score;
    candidate.semantic = semantic;
    return candidate;
  }
}

class BlockContext {
  tag: string = 'body';
  type: number = ArticleBlockType.PARAGRAPH;
  level: number = 0;

  static of(tag: string, type: number, level: number): BlockContext {
    const context = new BlockContext();
    context.tag = tag;
    context.type = type;
    context.level = level;
    return context;
  }
}

class TextRange {
  start: number = 0;
  end: number = 0;

  static of(start: number, end: number): TextRange {
    const range = new TextRange();
    range.start = start;
    range.end = end;
    return range;
  }
}

class LinkParseResult {
  text: string = '';
  links: ArticleLink[] = [];
}

function isLinkSpace(ch: string): boolean {
  return ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r';
}

function trimLinkRange(text: string, start: number, end: number): TextRange {
  let from = start;
  let to = end;
  while (from < to && isLinkSpace(text.charAt(from))) {
    from = from + 1;
  }
  while (to > from && isLinkSpace(text.charAt(to - 1))) {
    to = to - 1;
  }
  return TextRange.of(from, to);
}

function parseLinks(input: string): LinkParseResult {
  const result = new LinkParseResult();
  let output = '';
  let pendingUrl = '';
  let start = -1;
  let index = 0;
  while (index < input.length) {
    const ch = input.charAt(index);
    if (ch === LINK_OPEN) {
      const urlEnd = input.indexOf(LINK_URL_END, index + 1);
      if (urlEnd < 0) {
        index = index + 1;
        continue;
      }
      if (start < 0) {
        let decoded = '';
        try {
          decoded = decodeURIComponent(input.substring(index + 1, urlEnd));
        } catch (error) {
          decoded = '';
        }
        if (decoded.length > 0) {
          pendingUrl = decoded;
          start = output.length;
        }
      }
      index = urlEnd + 1;
      continue;
    }
    if (ch === LINK_CLOSE) {
      if (start >= 0) {
        const range = trimLinkRange(output, start, output.length);
        if (range.end > range.start && result.links.length < MAX_LINKS_PER_BLOCK) {
          result.links.push(ArticleLink.of(range.start, range.end, pendingUrl));
        }
      }
      start = -1;
      pendingUrl = '';
      index = index + 1;
      continue;
    }
    output = output + ch;
    index = index + 1;
  }
  if (start >= 0) {
    const range = trimLinkRange(output, start, output.length);
    if (range.end > range.start && result.links.length < MAX_LINKS_PER_BLOCK) {
      result.links.push(ArticleLink.of(range.start, range.end, pendingUrl));
    }
  }
  result.text = output;
  return result;
}

function trimParsedText(parsed: LinkParseResult): LinkParseResult {
  const text = parsed.text;
  let from = 0;
  let to = text.length;
  while (from < to && isLinkSpace(text.charAt(from))) {
    from = from + 1;
  }
  while (to > from && isLinkSpace(text.charAt(to - 1))) {
    to = to - 1;
  }
  if (from === 0 && to === text.length) {
    return parsed;
  }
  const trimmed = new LinkParseResult();
  trimmed.text = text.substring(from, to);
  for (let i = 0; i < parsed.links.length; i++) {
    const link = parsed.links[i];
    const start = Math.max(0, link.start - from);
    const end = Math.min(to, link.end) - from;
    if (end > start && start < trimmed.text.length) {
      trimmed.links.push(ArticleLink.of(start, end, link.url));
    }
  }
  return trimmed;
}

function decodeEntities(input: string): string {
  if (input.indexOf('&') < 0) {
    return input;
  }
  let text = input;
  const numeric = NUMERIC_ENTITY_REG;
  numeric.lastIndex = 0;
  let result = '';
  let last = 0;
  let match = numeric.exec(text);
  while (match !== null) {
    result = result + text.substring(last, match.index);
    const value = match[1];
    const code = value.charAt(0) === 'x' || value.charAt(0) === 'X'
      ? parseInt(value.substring(1), 16)
      : parseInt(value, 10);
    if (!isNaN(code) && code > 0 && code <= 0x10FFFF) {
      if (code > 0xFFFF) {
        const adjusted = code - 0x10000;
        result = result + String.fromCharCode(0xD800 + (adjusted >> 10));
        result = result + String.fromCharCode(0xDC00 + (adjusted & 0x3FF));
      } else {
        result = result + String.fromCharCode(code);
      }
    } else {
      result = result + match[0];
    }
    last = match.index + match[0].length;
    match = numeric.exec(text);
  }
  result = result + text.substring(last);
  text = result;
  for (let i = 0; i < ENTITY_PATTERNS.length; i++) {
    if (text.indexOf(ENTITY_PAIRS[i][0]) >= 0) {
      text = text.replace(ENTITY_PATTERNS[i], ENTITY_PAIRS[i][1]);
    }
  }
  return text;
}

function cleanBlockText(input: string, isCode: boolean): string {
  let text = decodeEntities(input);
  if (isCode) {
    text = text.split('\r\n').join('\n').split('\r').join('\n');
    const lines = text.split('\n');
    const trimmed: string[] = [];
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i].replace(TRAILING_WS_REG, '');
      if (trimmed.length === 0 && line.trim().length === 0) {
        continue;
      }
      trimmed.push(line);
    }
    while (trimmed.length > 0 && trimmed[trimmed.length - 1].trim().length === 0) {
      trimmed.pop();
    }
    const kept: string[] = [];
    let blanks = 0;
    for (let i = 0; i < trimmed.length; i++) {
      if (trimmed[i].trim().length === 0) {
        blanks = blanks + 1;
        if (blanks <= 1) {
          kept.push('');
        }
      } else {
        blanks = 0;
        kept.push(trimmed[i]);
      }
    }
    return kept.join('\n').trim();
  }
  text = text.split('\r\n').join('\n').split('\r').join('\n');
  text = text.replace(WS_RUN_REG, ' ').trim();
  const pieces = text.split(LINE_BREAK_MARKER);
  const lines: string[] = [];
  for (let i = 0; i < pieces.length; i++) {
    const line = pieces[i].trim();
    if (line.length === 0 && lines.length === 0) {
      continue;
    }
    lines.push(line);
  }
  while (lines.length > 0 && lines[lines.length - 1].length === 0) {
    lines.pop();
  }
  return lines.join('\n');
}

function strippedTextLength(html: string): number {
  return html.replace(TAG_STRIP_REG, ' ').trim().length;
}

// Whitespace-collapsed text length. Raw strippedTextLength is inflated by the
// whitespace inside heavy markup (katex spans, pretty-printed HTML), which made
// a wrapper look far bigger than its inner body and defeated inner-preference.
function normalizedTextLength(html: string): number {
  return html.replace(TAG_STRIP_REG, ' ').replace(WS_RUN_REG, ' ').trim().length;
}

function plainTextOf(html: string): string {
  let text = html;
  text = text.replace(BR_REG, '\n');
  text = text.replace(BLOCK_END_REG, '\n');
  text = text.replace(TAG_STRIP_REG, ' ');
  text = decodeEntities(text);
  text = text.replace(INLINE_WS_REG, ' ');
  text = text.replace(BLANK_RUN_REG, '\n\n');
  return text.trim();
}

function normalizeTitle(text: string): string {
  return text.split(' ').join('').split('\u3000').join('').split('\n').join('').toLowerCase();
}

function hasCjk(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code >= 0x4E00 && code <= 0x9FFF) {
      return true;
    }
  }
  return false;
}

function stripSiteSuffix(text: string): string {
  let cut = -1;
  for (let i = 0; i < TITLE_SITE_SEPARATORS.length; i++) {
    const index = text.indexOf(TITLE_SITE_SEPARATORS[i]);
    if (index > 0 && (cut < 0 || index < cut)) {
      cut = index;
    }
  }
  return cut > 0 ? text.substring(0, cut).trim() : text;
}

// Subset of the noise tags whose raw content is code or chrome, never
// article text. Only these get the truncation tail-cut below: cutting a
// text-bearing tag (nav/form/textarea...) on a sloppy unclosed tag would
// eat real content.
const CODE_NOISE_TAGS: string[] = [
  'head', 'script', 'style', 'noscript', 'svg', 'iframe', 'template', 'canvas', 'video'
];

class CodeNoisePatternTable {
  readonly openers: RegExp[] = [];
  readonly closers: RegExp[] = [];

  constructor() {
    for (let i = 0; i < CODE_NOISE_TAGS.length; i++) {
      const tag = CODE_NOISE_TAGS[i];
      this.openers.push(new RegExp('<' + tag + '\\b[^>]*>', 'gi'));
      this.closers.push(new RegExp('</' + tag + '\\s*>', 'gi'));
    }
  }
}

// Hoisted with explicit lastIndex resets: cutUnterminatedNoise runs on the
// hot extraction path and rebuilding 16 RegExp per call dominates its cost.
const CODE_NOISE_PATTERNS: CodeNoisePatternTable = new CodeNoisePatternTable();

// Drops everything from the first unterminated code-noise opener (or
// comment) onward. A fetch truncated mid-document leaves such an opener and
// its raw content would leak into the article as text — WeChat's
// __INLINE_SCRIPT__ block did exactly that. Complete pairs are left alone,
// so call this after the paired strips: only stragglers remain.
export function cutUnterminatedNoise(html: string): string {
  let cut = -1;
  const commentOpen = html.indexOf('<!--');
  if (commentOpen >= 0 && html.indexOf('-->', commentOpen) < 0) {
    cut = commentOpen;
  }
  for (let i = 0; i < CODE_NOISE_TAGS.length; i++) {
    const openReg = CODE_NOISE_PATTERNS.openers[i];
    const closeReg = CODE_NOISE_PATTERNS.closers[i];
    openReg.lastIndex = 0;
    let match = openReg.exec(html);
    while (match !== null) {
      // Self-closing foreign elements (<svg/>) carry no content to leak.
      if (!match[0].endsWith('/>')) {
        closeReg.lastIndex = match.index + match[0].length;
        if (closeReg.exec(html) === null) {
          if (cut < 0 || match.index < cut) {
            cut = match.index;
          }
          break;
        }
      }
      match = openReg.exec(html);
    }
  }
  return cut >= 0 ? html.substring(0, cut) : html;
}

class BlockScanner {
  private source: string = '';
  private baseUrl: string = '';
  private blocks: ArticleBlock[] = [];
  private buffer: string = '';
  private linkOpen: boolean = false;
  private images: number = 0;
  private pictureDepth: number = 0;
  private pictureUrl: string = '';
  private pictureAlt: string = '';
  private pictureWidth: number = 0;
  private pictureHeight: number = 0;
  private imageUrls: Set<string> = new Set<string>();
  private iframeDepth: number = 0;
  private videoDepth: number = 0;
  private videos: number = 0;
  private videoKeys: Set<string> = new Set<string>();
  private stack: BlockContext[] = [BlockContext.of('body', ArticleBlockType.PARAGRAPH, 0)];

  constructor(source: string, baseUrl: string = '') {
    this.source = source;
    this.baseUrl = baseUrl;
  }

  scan(): ArticleBlock[] {
    const token = TOKEN_REG;
    token.lastIndex = 0;
    let match = token.exec(this.source);
    while (match !== null) {
      const piece = match[0];
      if (piece.length > 1 && piece.charAt(0) === '<') {
        this.handleTag(piece);
      } else if (this.iframeDepth === 0 && this.videoDepth === 0) {
        this.buffer = this.buffer + piece;
      }
      match = token.exec(this.source);
    }
    // A truncated document can end inside <picture>; still emit its image.
    this.flushPicture();
    this.flush();
    return this.blocks;
  }

  private current(): BlockContext {
    if (this.stack.length === 0) {
      return BlockContext.of('body', ArticleBlockType.PARAGRAPH, 0);
    }
    return this.stack[this.stack.length - 1];
  }

  private flush(): void {
    if (this.linkOpen) {
      this.buffer = this.buffer + LINK_CLOSE;
      this.linkOpen = false;
    }
    const context = this.current();
    const cleaned = cleanBlockText(this.buffer, context.type === ArticleBlockType.CODE);
    this.buffer = '';
    if (cleaned.length === 0) {
      return;
    }
    if (context.type === ArticleBlockType.CODE) {
      this.blocks.push(ArticleBlock.of(context.type, context.level, cleaned));
      return;
    }
    const parsed = trimParsedText(parseLinks(cleaned));
    if (parsed.text.length === 0) {
      return;
    }
    const resolved: ArticleLink[] = [];
    for (let i = 0; i < parsed.links.length; i++) {
      const link = parsed.links[i];
      const url = resolveHttpUrl(this.baseUrl, link.url);
      if (url.length > 0) {
        resolved.push(ArticleLink.of(link.start, link.end, url));
      }
    }
    this.blocks.push(ArticleBlock.of(context.type, context.level, parsed.text, resolved));
  }

  private handleTag(token: string): void {
    if (token.length < 2) {
      return;
    }
    if (token.charAt(1) === '!') {
      return;
    }
    if (token.charAt(1) === '?') {
      return;
    }
    const tag = this.tagNameOf(token);
    // Inside <iframe>/<video> only the container's own nesting matters: the
    // fallback text and inner poster <img> must never leak as content.
    if (this.iframeDepth > 0) {
      this.trackSkipTag('iframe', tag, token);
      return;
    }
    if (this.videoDepth > 0) {
      this.trackSkipTag('video', tag, token);
      return;
    }
    if (tag.length === 0 || !this.isKnownTag(tag)) {
      this.buffer = this.buffer + token;
      return;
    }
    if (token.substring(0, 2) === '</') {
      this.handleClose(tag);
    } else {
      this.handleOpen(tag, token);
    }
  }

  private trackSkipTag(owner: string, tag: string, token: string): void {
    if (tag !== owner) {
      return;
    }
    if (token.substring(0, 2) === '</') {
      if (owner === 'iframe') {
        this.iframeDepth = this.iframeDepth - 1;
      } else {
        this.videoDepth = this.videoDepth - 1;
      }
      return;
    }
    if (!token.endsWith('/>')) {
      if (owner === 'iframe') {
        this.iframeDepth = this.iframeDepth + 1;
      } else {
        this.videoDepth = this.videoDepth + 1;
      }
    }
  }

  private hrefOf(token: string): string {
    const reg = HREF_REG;
    const match = reg.exec(token);
    if (match === null) {
      return '';
    }
    let value = '';
    if (typeof match[1] === 'string' && match[1].length > 0) {
      value = match[1];
    } else if (typeof match[2] === 'string' && match[2].length > 0) {
      value = match[2];
    } else if (typeof match[3] === 'string') {
      value = match[3];
    }
    return decodeEntities(value).trim();
  }

  private isKnownTag(tag: string): boolean {
    return KNOWN_TAGS.indexOf(tag) >= 0;
  }

  private emitImage(image: ArticleBlock | undefined): void {
    if (image === undefined || this.images >= MAX_IMAGES_PER_ARTICLE) {
      return;
    }
    const key = this.imageKeyOf(image.imageUrl);
    if (image.imageUrl.length === 0 || this.imageUrls.has(key)) {
      return;
    }
    this.imageUrls.add(key);
    this.blocks.push(image);
    this.images = this.images + 1;
  }

  private emitVideo(video: ArticleBlock | undefined): void {
    if (video === undefined || this.videos >= MAX_VIDEOS_PER_ARTICLE) {
      return;
    }
    const key = `${video.videoPageUrl}|${video.videoVid}`;
    if (this.videoKeys.has(key)) {
      return;
    }
    this.videoKeys.add(key);
    this.blocks.push(video);
    this.videos = this.videos + 1;
  }

  // A derivable play page makes the media a video block: a recognized
  // platform video URL, or WeChat's Tencent player (kept as an
  // unknown-platform card). Anything else is dropped.
  private videoOfPlayPage(pageUrl: string, cover: string): ArticleBlock | undefined {
    const recognized = platformVideoOf(pageUrl);
    if (recognized !== undefined) {
      return ArticleBlock.video(platformKindTag(recognized.kind), recognized.playPageUrl,
        recognized.vid, cover, '', 0);
    }
    if (isQqVideoPlayer(pageUrl)) {
      return ArticleBlock.video('', pageUrl, qqVideoIdOf(pageUrl), cover, '', 0);
    }
    return undefined;
  }

  // An <iframe> is a video when its play page is derivable: a recognized
  // platform video URL, or WeChat's Tencent player (kept as unknown-platform
  // card). Anything else is dropped but its content still skipped.
  private videoOfIframe(token: string): ArticleBlock | undefined {
    const src = resolveHttpUrl(this.baseUrl, attrValueOf(token, 'src'));
    const dataSrc = resolveHttpUrl(this.baseUrl, attrValueOf(token, 'data-src'));
    const pageUrl = src.length > 0 ? src : dataSrc;
    if (pageUrl.length === 0) {
      return undefined;
    }
    return this.videoOfPlayPage(pageUrl, resolveHttpUrl(this.baseUrl, attrValueOf(token, 'data-cover')));
  }

  // A bare <video> is the player itself. When the hosting page is a platform
  // video page (douyin share, weibo tv, bilibili watch), the page URL is the
  // play page and the element's poster/duration attributes are the card
  // fields. Anywhere else (media file embeds) it stays dropped.
  private videoOfBareVideo(token: string): ArticleBlock | undefined {
    const recognized = platformVideoOf(this.baseUrl);
    if (recognized === undefined) {
      return undefined;
    }
    const cover = resolveHttpUrl(this.baseUrl, attrValueOf(token, 'poster'));
    return ArticleBlock.video(platformKindTag(recognized.kind), recognized.playPageUrl,
      recognized.vid, cover, '', videoDurationOf(token));
  }

  // WeChat's poster <img> whose data-src points at a player page. Normal
  // lazy-load images (data-src is an image URL) fall straight through.
  private videoOfPosterImage(token: string): ArticleBlock | undefined {
    const dataSrc = attrValueOf(token, 'data-src');
    if (dataSrc.length === 0) {
      return undefined;
    }
    const pageUrl = resolveHttpUrl(this.baseUrl, dataSrc);
    if (pageUrl.length === 0) {
      return undefined;
    }
    const cover = resolveHttpUrl(this.baseUrl, attrValueOf(token, 'data-cover'));
    const poster = resolveHttpUrl(this.baseUrl, attrValueOf(token, 'src'));
    return this.videoOfPlayPage(pageUrl, cover.length > 0 ? cover : poster);
  }

  // OSS image services append a transform after '@' (B站: @264w_264h_1e_1c)
  // and can repeat the same visual as .webp/.avif plus the bare source. Key on
  // the base address so the reader does not show the same picture three times.
  private imageKeyOf(url: string): string {
    const slash = url.lastIndexOf('/');
    if (slash < 0) {
      return url;
    }
    const at = url.indexOf('@', slash + 1);
    if (at < 0) {
      return url;
    }
    const query = url.indexOf('?');
    if (query >= 0 && query < at) {
      return url;
    }
    return url.substring(0, at);
  }

  // A <picture> offers several format variants of one visual; emit only one
  // block. The <img> is the rendered fallback and the most compatible format,
  // so it wins when usable; a valid <source srcset> covers purely responsive
  // markup whose <img> carries no address.
  private absorbPicture(image: ArticleBlock | undefined): void {
    if (image === undefined || image.imageUrl.length === 0) {
      return;
    }
    this.pictureUrl = image.imageUrl;
    this.pictureAlt = image.imageAlt;
    this.pictureWidth = image.imageWidth;
    this.pictureHeight = image.imageHeight;
  }

  private flushPicture(): void {
    if (this.pictureUrl.length > 0) {
      this.emitImage(ArticleBlock.image(this.pictureUrl, this.pictureAlt,
        this.pictureWidth, this.pictureHeight));
    }
    this.pictureUrl = '';
    this.pictureAlt = '';
    this.pictureWidth = 0;
    this.pictureHeight = 0;
  }

  private imageOf(token: string): ArticleBlock | undefined {    if (this.images >= MAX_IMAGES_PER_ARTICLE || isDecorativeImage(token)) {
      return undefined;
    }
    const width = imageEdgeOf(token, 'width');
    const height = imageEdgeOf(token, 'height');
    if ((width > 0 && width < MIN_IMAGE_EDGE) || (height > 0 && height < MIN_IMAGE_EDGE)) {
      return undefined;
    }
    const candidates: string[] = [
      attrValueOf(token, 'data-src'),
      attrValueOf(token, 'data-original'),
      attrValueOf(token, 'data-actualsrc'),
      bestSrcsetUrl(attrValueOf(token, 'srcset')),
      attrValueOf(token, 'src')
    ];
    let url = '';
    for (let i = 0; i < candidates.length; i++) {
      if (candidates[i].length === 0) {
        continue;
      }
      const resolved = resolveHttpUrl(this.baseUrl, candidates[i]);
      if (resolved.length > 0) {
        url = resolved;
        break;
      }
    }
    if (url.length === 0 || isSiteUiAssetUrl(url)) {
      return undefined;
    }
    return ArticleBlock.image(url, attrValueOf(token, 'alt'), width, height);
  }

  private tagNameOf(token: string): string {
    let start = token.charAt(1) === '/' ? 2 : 1;
    while (start < token.length &&
      (token.charAt(start) === ' ' || token.charAt(start) === '\t' ||
        token.charAt(start) === '\n' || token.charAt(start) === '\r')) {
      start = start + 1;
    }
    let end = start;
    while (end < token.length) {
      const ch = token.charAt(end);
      if (ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r' || ch === '/' || ch === '>') {
        break;
      }
      end = end + 1;
    }
    return token.substring(start, end).toLowerCase();
  }

  private handleOpen(tag: string, token: string): void {
    if (this.current().type === ArticleBlockType.CODE) {
      if (tag === 'br') {
        this.buffer = this.buffer + '\n';
      }
      return;
    }
    if (tag === 'a') {
      if (!this.linkOpen) {
        const href = this.hrefOf(token);
        if (href.length > 0) {
          let encoded = '';
          try {
            encoded = encodeURIComponent(href);
          } catch (error) {
            encoded = '';
          }
          if (encoded.length > 0) {
            this.buffer = this.buffer + LINK_OPEN + encoded + LINK_URL_END;
            this.linkOpen = true;
          }
        }
      }
      return;
    }
    if (tag === 'br') {
      this.buffer = this.buffer + LINE_BREAK_MARKER;
      return;
    }
    if (tag === 'img') {
      this.flush();
      // WeChat renders embedded video as a poster <img> whose data-src is the
      // player page: it becomes a video card, never a picture.
      const posterVideo = this.videoOfPosterImage(token);
      if (posterVideo !== undefined) {
        this.emitVideo(posterVideo);
        return;
      }
      if (this.pictureDepth > 0) {
        this.absorbPicture(this.imageOf(token));
      } else {
        this.emitImage(this.imageOf(token));
      }
      return;
    }
    if (tag === 'iframe') {
      this.flush();
      this.emitVideo(this.videoOfIframe(token));
      if (!token.endsWith('/>')) {
        this.iframeDepth = this.iframeDepth + 1;
      }
      return;
    }
    if (tag === 'video') {
      // A bare <video> carries a media file, not a play page: it becomes a
      // video card only when the page itself is the play page (see
      // videoOfBareVideo); its fallback text is skipped via videoDepth.
      this.flush();
      this.emitVideo(this.videoOfBareVideo(token));
      if (!token.endsWith('/>')) {
        this.videoDepth = this.videoDepth + 1;
      }
      return;
    }
    if (tag === 'picture') {
      this.flush();
      this.pictureDepth = this.pictureDepth + 1;
      this.pictureUrl = '';
      this.pictureAlt = '';
      this.pictureWidth = 0;
      this.pictureHeight = 0;
      return;
    }
    if (tag === 'source') {
      if (this.pictureDepth > 0) {
        const mediaType = attrValueOf(token, 'type').toLowerCase();
        if (mediaType.indexOf('video') < 0 && mediaType.indexOf('audio') < 0) {
          // Only the first source is a fallback; the <img> that follows
          // replaces it when it carries a usable address.
          const candidate = resolveHttpUrl(this.baseUrl, bestSrcsetUrl(attrValueOf(token, 'srcset')));
          if (candidate.length > 0 && this.pictureUrl.length === 0) {
            this.pictureUrl = candidate;
          }
        }
      }
      return;
    }
    if (tag === 'hr') {
      this.flush();
      return;
    }
    if (tag === 'blockquote') {
      this.flush();
      this.stack.push(BlockContext.of('blockquote', ArticleBlockType.QUOTE, 0));
      return;
    }
    if (tag === 'pre') {
      this.flush();
      this.stack.push(BlockContext.of('pre', ArticleBlockType.CODE, 0));
      return;
    }
    if (tag === 'li') {
      this.flush();
      this.stack.push(BlockContext.of('li', ArticleBlockType.LIST_ITEM, 0));
      return;
    }
    const level = this.headingLevel(tag);
    if (level > 0) {
      this.flush();
      this.stack.push(BlockContext.of(tag, ArticleBlockType.HEADING, level));
      return;
    }
    if (tag === 'p') {
      const top = this.current();
      if (top.tag === 'blockquote' || top.tag === 'li' || top.tag === 'pre') {
        return;
      }
      this.flush();
      this.stack.push(BlockContext.of('p', ArticleBlockType.PARAGRAPH, 0));
      return;
    }
    if (this.isBoundary(tag)) {
      this.flush();
    }
  }

  private handleClose(tag: string): void {
    if (tag === 'a') {
      if (this.linkOpen) {
        this.buffer = this.buffer + LINK_CLOSE;
        this.linkOpen = false;
      }
      return;
    }
    if (tag === 'picture') {
      if (this.pictureDepth > 0) {
        this.pictureDepth = this.pictureDepth - 1;
        this.flushPicture();
      }
      return;
    }
    if (this.current().type === ArticleBlockType.CODE) {
      if (tag === 'pre') {
        this.flush();
        this.popContext();
      }
      return;
    }
    if (tag === 'blockquote') {
      if (this.current().tag === 'blockquote') {
        this.flush();
        this.popContext();
      } else {
        this.flush();
      }
      return;
    }
    if (tag === 'pre') {
      if (this.current().tag === 'pre') {
        this.flush();
        this.popContext();
      } else {
        this.flush();
      }
      return;
    }
    if (tag === 'li') {
      if (this.current().tag === 'li') {
        this.flush();
        this.popContext();
      } else {
        this.flush();
      }
      return;
    }
    const level = this.headingLevel(tag);
    if (level > 0) {
      if (this.current().tag === tag) {
        this.flush();
        this.popContext();
      } else {
        this.flush();
      }
      return;
    }
    if (tag === 'p') {
      if (this.current().tag === 'p') {
        this.flush();
        this.popContext();
      } else {
        this.flush();
      }
      return;
    }
    if (this.isBoundary(tag)) {
      this.flush();
    }
  }

  private popContext(): void {
    if (this.stack.length > 1) {
      this.stack.pop();
    }
  }

  private headingLevel(tag: string): number {
    if (tag === 'h1') {
      return 1;
    }
    if (tag === 'h2') {
      return 2;
    }
    if (tag === 'h3') {
      return 3;
    }
    if (tag === 'h4') {
      return 4;
    }
    if (tag === 'h5') {
      return 5;
    }
    if (tag === 'h6') {
      return 6;
    }
    return 0;
  }

  private isBoundary(tag: string): boolean {
    return tag === 'div' || tag === 'section' || tag === 'article' || tag === 'main' ||
      tag === 'ul' || tag === 'ol' || tag === 'table' || tag === 'thead' ||
      tag === 'tbody' || tag === 'tfoot' || tag === 'tr' || tag === 'td' ||
      tag === 'th' || tag === 'dt' || tag === 'dd' || tag === 'figcaption' ||
      tag === 'caption' || tag === 'address';
  }
}

export class ArticleExtractor {
  static extract(html: string, knownTitle: string = '', baseUrl: string = ''): ArticleDocument {
    if (html.trim().length === 0) {
      return new ArticleDocument();
    }
    const source = ArticleExtractor.removeNoise(html);
    // Junk must be gone before scoring: comments/sidebars would otherwise win
    // the body ratio and cause a small but real article to be treated as teaser.
    const body = ArticleExtractor.removeJunkBlocks(ArticleExtractor.bodyInner(source));
    const container = ArticleExtractor.selectContainer(body);
    let blocks = new BlockScanner(container, baseUrl).scan();
    blocks = ArticleExtractor.dropDuplicateTitle(blocks, knownTitle);
    if (blocks.length === 0) {
      const fallback = ArticleDocument.fromPlainText(plainTextOf(container));
      fallback.truncate(Limits.snapshotBytes);
      return fallback;
    }
    const document = ArticleDocument.of(blocks);
    document.truncate(Limits.snapshotBytes);
    return document;
  }

  private static removeNoise(html: string): string {
    let source = html;
    source = source.replace(new RegExp('<!--[\\s\\S]*?-->', 'g'), ' ');
    // No 'iframe' here: video embeds must reach BlockScanner to become video
    // blocks, and their fallback content is skipped there via iframeDepth.
    // Truncated iframes are still cut by cutUnterminatedNoise below.
    const tags: string[] = [
      'head', 'script', 'style', 'noscript', 'svg', 'template', 'canvas',
      'nav', 'aside', 'form', 'button', 'select', 'textarea'
    ];
    for (let i = 0; i < tags.length; i++) {
      const tag = tags[i];
      source = source.replace(
        new RegExp('<' + tag + '\\b[^>]*>[\\s\\S]*?<\\/' + tag + '\\s*>', 'gi'),
        ' '
      );
    }
    // A truncated fetch often ends inside one of those tags; the paired
    // strips above leave the unclosed opener's raw content behind.
    source = cutUnterminatedNoise(source);
    return ArticleExtractor.stripHeaderFooter(source);
  }

  private static stripHeaderFooter(source: string): string {
    const ranges = ArticleExtractor.contentRanges(source);
    if (ranges.length === 0) {
      return ArticleExtractor.stripTags(source, ['header', 'footer']);
    }
    let result = '';
    let cursor = 0;
    for (let i = 0; i < ranges.length; i++) {
      const range = ranges[i];
      if (range.start < cursor) {
        continue;
      }
      result = result + ArticleExtractor.stripTags(source.substring(cursor, range.start), ['header', 'footer']);
      result = result + source.substring(range.start, range.openEnd);
      result = result + ArticleExtractor.stripTags(source.substring(range.openEnd, range.closeStart), ['footer']);
      result = result + source.substring(range.closeStart, range.end);
      cursor = range.end;
    }
    result = result + ArticleExtractor.stripTags(source.substring(cursor), ['header', 'footer']);
    return result;
  }

  private static stripTags(source: string, names: string[]): string {
    let text = source;
    for (let i = 0; i < names.length; i++) {
      const name = names[i];
      text = text.replace(
        new RegExp('<' + name + '\\b[^>]*>[\\s\\S]*?<\\/' + name + '\\s*>', 'gi'),
        ' '
      );
    }
    return text;
  }

  private static contentRanges(source: string): ArticleRange[] {
    const collected: ArticleRange[] = [];
    ArticleExtractor.collectTagRanges(source, 'article', collected);
    ArticleExtractor.collectTagRanges(source, 'main', collected);
    collected.sort((a: ArticleRange, b: ArticleRange): number => a.start - b.start);
    const merged: ArticleRange[] = [];
    for (let i = 0; i < collected.length; i++) {
      const range = collected[i];
      if (merged.length === 0) {
        merged.push(ArticleRange.of(range.start, range.openEnd, range.closeStart, range.end));
        continue;
      }
      const last = merged[merged.length - 1];
      if (range.start <= last.end) {
        if (range.end > last.end) {
          last.end = range.end;
          last.closeStart = range.closeStart;
        }
        continue;
      }
      merged.push(ArticleRange.of(range.start, range.openEnd, range.closeStart, range.end));
    }
    return merged;
  }

  private static collectTagRanges(source: string, tagName: string, ranges: ArticleRange[]): void {
    const openReg = new RegExp('<' + tagName + '\\b[^>]*>', 'gi');
    let lastEnd = 0;
    let guard = 0;
    let match = openReg.exec(source);
    while (match !== null && guard < 50) {
      guard = guard + 1;
      const openEnd = match.index + match[0].length;
      const closeStart = ArticleExtractor.findMatchingClose(source, tagName, openEnd);
      if (closeStart >= 0) {
        const end = ArticleExtractor.closeTagEnd(source, closeStart);
        if (match.index >= lastEnd) {
          ranges.push(ArticleRange.of(match.index, openEnd, closeStart, end));
          lastEnd = end;
        }
      }
      openReg.lastIndex = openEnd;
      match = openReg.exec(source);
    }
  }

  private static selectContainer(source: string): string {
    const weiboPost = ArticleExtractor.largestWeiboPost(source);
    if (weiboPost.length > 0 && strippedTextLength(weiboPost) >= WEIBO_POST_MIN_SCORE) {
      return weiboPost;
    }
    const body = ArticleExtractor.bodyInner(source);
    const bodyScore = strippedTextLength(body);
    const candidates: ContainerCandidate[] = [];
    const article = ArticleExtractor.largestTag(source, 'article', true);
    if (article.length > 0) {
      candidates.push(ContainerCandidate.of(article, strippedTextLength(article), true));
    }
    const main = ArticleExtractor.largestTag(source, 'main');
    if (main.length > 0) {
      candidates.push(ContainerCandidate.of(main, strippedTextLength(main), true));
    }
    const content = ArticleExtractor.largestContentCandidate(source);
    if (content.length > 0) {
      candidates.push(ContainerCandidate.of(content, strippedTextLength(content), false));
    }
    let best = '';
    let bestScore = 0;
    let bestSemantic = false;
    for (let i = 0; i < candidates.length; i++) {
      const candidate = candidates[i];
      if (!ArticleExtractor.acceptCandidate(candidate.score, bodyScore)) {
        continue;
      }
      if (candidate.score > bestScore ||
        (candidate.score === bestScore && candidate.semantic && !bestSemantic)) {
        bestScore = candidate.score;
        best = candidate.html;
        bestSemantic = candidate.semantic;
      }
    }
    if (best.length > 0) {
      return ArticleExtractor.stripLeadingChrome(ArticleExtractor.preferInnerContainer(best));
    }
    // The whole-body fallback is left untouched: a short leading list there may
    // be the only real content, not a tag/nav row.
    return ArticleExtractor.stripMinorTeaserArticles(body);
  }

  // A wider candidate that only adds page chrome around a slightly smaller
  // nested candidate is a wrapper, not the article: descend into the inner
  // content-named container. Walk a few levels so multi-layer shells collapse.
  private static preferInnerContainer(current: string): string {
    let chosen = current;
    for (let pass = 0; pass < 3; pass++) {
      const inner = ArticleExtractor.largestContentCandidate(chosen);
      if (inner.length === 0) {
        break;
      }
      // Compare on whitespace-collapsed length: markup whitespace would
      // otherwise dwarf the small real-text delta a wrapper adds.
      const innerScore = normalizedTextLength(inner);
      const outerScore = normalizedTextLength(chosen);
      if (innerScore <= 0 || innerScore >= outerScore) {
        break;
      }
      if (outerScore - innerScore > WRAPPER_TEXT_SLACK) {
        break;
      }
      if (chosen.indexOf(inner) < 0) {
        break;
      }
      chosen = inner;
    }
    return chosen;
  }

  // Drop leading site chrome from the chosen container before scanning:
  // block-level anchors (promo/CTA cards) and short leading lists (tag/nav
  // rows) are chrome; the first other element is the real body start. Done on
  // HTML because BlockScanner.flush() resets link context per block, so the
  // "whole block wrapped in <a>" signal never reaches the block sequence.
  private static stripLeadingChrome(container: string): string {
    const source = container;
    let cursor = 0;
    let guard = 0;
    while (cursor < source.length && guard < 40) {
      guard = guard + 1;
      while (cursor < source.length && isSpaceChar(source.charAt(cursor))) {
        cursor = cursor + 1;
      }
      if (cursor >= source.length || source.charAt(cursor) !== '<') {
        break;
      }
      if (source.substring(cursor, cursor + 4) === '<!--') {
        const commentEnd = source.indexOf('-->', cursor + 4);
        if (commentEnd < 0) {
          break;
        }
        cursor = commentEnd + 3;
        continue;
      }
      const openEnd = source.indexOf('>', cursor);
      if (openEnd < 0) {
        break;
      }
      const openTag = source.substring(cursor, openEnd + 1);
      const tag = leadingTagName(openTag);
      if (tag === 'link' || tag === 'meta' || tag === 'base' || tag === '!doctype') {
        cursor = openEnd + 1;
        continue;
      }
      if (openTag.length > 1 && openTag.charAt(openTag.length - 2) === '/') {
        break;
      }
      if (tag === 'img' || tag === 'br' || tag === 'hr' || tag === 'video' ||
        tag === 'picture' || tag === 'iframe') {
        break;
      }
      const closeStart = ArticleExtractor.findMatchingClose(source, tag, openEnd + 1);
      if (closeStart < 0) {
        break;
      }
      const inner = source.substring(openEnd + 1, closeStart);
      const innerText = normalizedTextLength(inner);
      const hasMedia = RE_MEDIA_OPEN.test(inner);
      // Empty placeholders like <p></p> carry no text; skip past them.
      if (innerText === 0 && !hasMedia) {
        cursor = ArticleExtractor.closeTagEnd(source, closeStart);
        continue;
      }
      if ((tag === 'ul' || tag === 'ol') && innerText <= LEADING_LIST_MAX_TEXT) {
        cursor = ArticleExtractor.closeTagEnd(source, closeStart);
        continue;
      }
      if ((tag === 'div' || tag === 'section' || tag === 'nav' || tag === 'aside') &&
        attrsHaveAnyToken(openTag, LEADING_CHROME_TOKENS)) {
        cursor = ArticleExtractor.closeTagEnd(source, closeStart);
        continue;
      }
      if (tag === 'a' && RE_BLOCK_TAG_OPEN.test(inner)) {
        cursor = ArticleExtractor.closeTagEnd(source, closeStart);
        continue;
      }
      break;
    }
    return source.substring(cursor);
  }

  private static acceptCandidate(score: number, bodyScore: number): boolean {
    if (score < MIN_CONTAINER_SCORE) {
      return false;
    }
    if (bodyScore <= 0) {
      return true;
    }
    // A semantic container still has to cover half of the body. A smaller
    // <article> is usually a teaser card and would hide the real story.
    return score >= bodyScore * 0.5;
  }

  private static isJunkNamed(openTag: string): boolean {
    const attr = JUNK_ATTR_REG;
    attr.lastIndex = 0;
    let match = attr.exec(openTag);
    while (match !== null) {
      const names = match[2].toLowerCase().split(NAME_SPLIT_REG);
      for (let i = 0; i < names.length; i++) {
        const name = names[i];
        if (name.length === 0) {
          continue;
        }
        if (JUNK_NAME_EXACT.indexOf(name) >= 0) {
          return true;
        }
        const pieces = name.split(PIECE_SPLIT_REG);
        for (let j = 0; j < pieces.length; j++) {
          if (pieces[j].length > 0 && JUNK_NAME_PIECES.indexOf(pieces[j]) >= 0) {
            return true;
          }
        }
      }
      match = attr.exec(openTag);
    }
    return false;
  }

  // 0 = not a teaser, 1 = weak (card/summary), 2 = strong (teaser/recommend/...).
  // Both strengths are only removed when a semantic content container exists.
  private static teaserStrengthOf(openTag: string): number {
    const attr = JUNK_ATTR_REG;
    attr.lastIndex = 0;
    let strength = 0;
    let match = attr.exec(openTag);
    while (match !== null) {
      const names = match[2].toLowerCase().split(NAME_SPLIT_REG);
      for (let i = 0; i < names.length; i++) {
        const pieces = names[i].split(PIECE_SPLIT_REG);
        for (let j = 0; j < pieces.length; j++) {
          if (STRONG_TEASER_NAMES.indexOf(pieces[j]) >= 0) {
            return 2;
          }
          if (WEAK_TEASER_NAMES.indexOf(pieces[j]) >= 0) {
            strength = 1;
          }
        }
      }
      match = attr.exec(openTag);
    }
    return strength;
  }

  private static isTeaserNamed(openTag: string): boolean {
    return ArticleExtractor.teaserStrengthOf(openTag) > 0;
  }

  private static stripMinorTeaserArticles(source: string): string {
    const body = ArticleExtractor.bodyInner(source);
    const bodyScore = strippedTextLength(body);
    if (bodyScore <= 0) {
      return source;
    }
    const openReg = new RegExp('<article\\b[^>]*>', 'gi');
    const ranges: ElementRange[] = [];
    const scores: number[] = [];
    let teaserScore = 0;
    let guard = 0;
    let match = openReg.exec(source);
    while (match !== null && guard < 100) {
      guard = guard + 1;
      const strength = ArticleExtractor.teaserStrengthOf(match[0]);
      const openEnd = match.index + match[0].length;
      const closeStart = ArticleExtractor.findMatchingClose(source, 'article', openEnd);
      if (closeStart >= 0 && strength > 0) {
        const score = strippedTextLength(source.substring(openEnd, closeStart));
        if (score < bodyScore * 0.5) {
          ranges.push(ElementRange.of(match.index, ArticleExtractor.closeTagEnd(source, closeStart)));
          scores.push(score);
          teaserScore = teaserScore + score;
        }
      }
      openReg.lastIndex = openEnd;
      match = openReg.exec(source);
    }
    if (ranges.length === 0) {
      return source;
    }
    // Never delete teasers when doing so leaves too little non-teaser text.
    const outsideScore = bodyScore > teaserScore ? bodyScore - teaserScore : 0;
    if (outsideScore < MIN_CONTAINER_SCORE) {
      return source;
    }
    // Only another explicit non-teaser <article> justifies dropping a teaser.
    // <main> and content-named wrappers often just enclose the teaser together
    // with unnamed comments, so keeping the teaser is safer.
    const semantic = ArticleExtractor.largestTag(body, 'article', true).length > 0;
    const removable: ElementRange[] = [];
    for (let i = 0; i < ranges.length; i++) {
      const allowed = semantic;
      if (allowed && scores[i] <= outsideScore) {
        removable.push(ranges[i]);
      }
    }
    if (removable.length === 0) {
      return source;
    }
    removable.sort((a: ElementRange, b: ElementRange): number => a.start - b.start);
    let result = '';
    let cursor = 0;
    for (let i = 0; i < removable.length; i++) {
      if (removable[i].start < cursor) {
        continue;
      }
      result = result + source.substring(cursor, removable[i].start) + ' ';
      cursor = removable[i].end;
    }
    return result + source.substring(cursor);
  }

  private static isMetaNamed(openTag: string): boolean {
    return META_NAME_REG.test(openTag);
  }

  private static largestTag(source: string, tagName: string, skipTeaser: boolean = false): string {
    const openReg = new RegExp('<' + tagName + '\\b[^>]*>', 'gi');
    let best = '';
    let bestScore = 0;
    let guard = 0;
    let match = openReg.exec(source);
    while (match !== null && guard < 200) {
      guard = guard + 1;
      const openEnd = match.index + match[0].length;
      const closeStart = ArticleExtractor.findMatchingClose(source, tagName, openEnd);
      const skipped = ArticleExtractor.isJunkNamed(match[0]) ||
        (skipTeaser && ArticleExtractor.isTeaserNamed(match[0]));
      if (closeStart >= 0 && !skipped) {
        const inner = source.substring(openEnd, closeStart);
        const score = strippedTextLength(inner);
        if (score > bestScore) {
          bestScore = score;
          best = inner;
        }
      }
      openReg.lastIndex = openEnd;
      match = openReg.exec(source);
    }
    return best;
  }

  private static largestWeiboPost(source: string): string {
    const openReg = DIV_SECTION_OPEN_REG;
    openReg.lastIndex = 0;
    let best = '';
    let bestScore = 0;
    let guard = 0;
    let match = openReg.exec(source);
    while (match !== null && guard < 120) {
      guard = guard + 1;
      const tagName = match[1].toLowerCase();
      const openTag = match[0];
      const openEnd = match.index + openTag.length;
      if (WEIBO_POST_ATTR_REG.test(openTag) && !ArticleExtractor.isJunkNamed(openTag)) {
        const closeStart = ArticleExtractor.findMatchingClose(source, tagName, openEnd);
        if (closeStart >= 0) {
          const inner = source.substring(openEnd, closeStart);
          const score = strippedTextLength(inner);
          if (score > bestScore) {
            bestScore = score;
            best = inner;
          }
        }
      }
      openReg.lastIndex = openEnd;
      match = openReg.exec(source);
    }
    return best;
  }

  private static largestContentCandidate(source: string): string {
    const openReg = DIV_SECTION_OPEN_REG;
    openReg.lastIndex = 0;
    const attrPattern = new RegExp(
      '(class|id)\\s*=\\s*["\\\']([^"\\\']*(article|content|post|entry|markdown|rich_media|js_content)[^"\\\']*)["\\\']',
      'i'
    );
    let best = '';
    let bestScore = 0;
    let guard = 0;
    let match = openReg.exec(source);
    while (match !== null && guard < 120) {
      guard = guard + 1;
      const tagName = match[1].toLowerCase();
      const openTag = match[0];
      const openEnd = match.index + openTag.length;
      if (attrPattern.test(openTag) &&
        !ArticleExtractor.isMetaNamed(openTag) &&
        !attrsHaveAnyToken(openTag, LEADING_CHROME_TOKENS) &&
        !ArticleExtractor.isJunkNamed(openTag) && !ArticleExtractor.isTeaserNamed(openTag)) {
        const closeStart = ArticleExtractor.findMatchingClose(source, tagName, openEnd);
        if (closeStart >= 0) {
          const inner = source.substring(openEnd, closeStart);
          // Rank on whitespace-collapsed length so a chrome div that matches a
          // content token (e.g. an #article-header full of katex whitespace)
          // cannot outrank the real body container.
          const score = normalizedTextLength(inner);
          if (score > bestScore) {
            bestScore = score;
            best = inner;
          }
        }
      }
      openReg.lastIndex = openEnd;
      match = openReg.exec(source);
    }
    return best;
  }

  private static findMatchingClose(source: string, tagName: string, openEnd: number): number {
    const token = tagTokenReg(tagName);
    token.lastIndex = openEnd;
    let depth = 1;
    let match = token.exec(source);
    while (match !== null) {
      if (match[0].substring(0, 2) === '</') {
        depth = depth - 1;
      } else {
        depth = depth + 1;
      }
      if (depth === 0) {
        return match.index;
      }
      match = token.exec(source);
    }
    return -1;
  }

  private static closeTagEnd(source: string, closeStart: number): number {
    const gt = source.indexOf('>', closeStart);
    return gt >= 0 ? gt + 1 : closeStart;
  }

  private static removeJunkBlocks(container: string): string {
    const openReg = new RegExp('<(div|section|article|aside|nav|header|footer|ul|ol|details)\\b[^>]*>', 'gi');
    const ranges: ElementRange[] = [];
    let guard = 0;
    let match = openReg.exec(container);
    while (match !== null && guard < 200) {
      guard = guard + 1;
      const tagName = match[1].toLowerCase();
      const openEnd = match.index + match[0].length;
      if (ArticleExtractor.isJunkNamed(match[0])) {
        const closeStart = ArticleExtractor.findMatchingClose(container, tagName, openEnd);
        if (closeStart >= 0) {
          ranges.push(ElementRange.of(match.index, ArticleExtractor.closeTagEnd(container, closeStart)));
        }
      }
      openReg.lastIndex = openEnd;
      match = openReg.exec(container);
    }
    ranges.sort((a: ElementRange, b: ElementRange): number => a.start - b.start);
    const merged: ElementRange[] = [];
    for (let i = 0; i < ranges.length; i++) {
      const range = ranges[i];
      if (merged.length === 0) {
        merged.push(ElementRange.of(range.start, range.end));
        continue;
      }
      const last = merged[merged.length - 1];
      if (range.start <= last.end) {
        if (range.end > last.end) {
          last.end = range.end;
        }
      } else {
        merged.push(ElementRange.of(range.start, range.end));
      }
    }
    let result = '';
    let cursor = 0;
    for (let i = 0; i < merged.length; i++) {
      result = result + container.substring(cursor, merged[i].start) + ' ';
      cursor = merged[i].end;
    }
    result = result + container.substring(cursor);
    return result;
  }

  private static bodyInner(source: string): string {
    const lower = source.toLowerCase();
    const open = lower.indexOf('<body');
    if (open < 0) {
      return source;
    }
    const openEnd = source.indexOf('>', open);
    if (openEnd < 0) {
      return source;
    }
    const close = lower.lastIndexOf('</body');
    if (close < 0) {
      return source.substring(openEnd + 1);
    }
    return source.substring(openEnd + 1, close);
  }

  private static dropDuplicateTitle(blocks: ArticleBlock[], knownTitle: string): ArticleBlock[] {
    if (blocks.length < 2 || knownTitle.length === 0) {
      return blocks;
    }
    const pageTitle = normalizeTitle(stripSiteSuffix(knownTitle));
    if (pageTitle.length === 0) {
      return blocks;
    }
    const limit = Math.min(blocks.length, 5);
    for (let i = 0; i < limit; i++) {
      const block = blocks[i];
      if (block.type !== ArticleBlockType.HEADING && block.type !== ArticleBlockType.PARAGRAPH) {
        break;
      }
      if (ArticleExtractor.titleMatches(block.text, pageTitle)) {
        const remaining = blocks.slice(0);
        remaining.splice(i, 1);
        return remaining;
      }
      // A short date/author line may sit in front of the repeated heading.
      if (!ArticleExtractor.looksLikeMetaLine(block.text)) {
        break;
      }
    }
    return blocks;
  }

  private static titleMatches(blockText: string, pageTitle: string): boolean {
    const direct = normalizeTitle(stripSiteSuffix(blockText));
    if (direct.length === 0) {
      return false;
    }
    if (direct === pageTitle || normalizeTitle(blockText) === pageTitle) {
      return true;
    }
    if (direct.indexOf(pageTitle) === 0 && pageTitle.length >= 2) {
      const tail = direct.substring(pageTitle.length);
      if (tail.length > 0 && tail.length <= 24) {
        const next = tail.charAt(0);
        if (next === ':' || next === '：' || next === '-' || next === '—' ||
          next === '–' || next === '|' || next === '·' || next === '_') {
          return true;
        }
      }
    }
    if (pageTitle.indexOf(direct) === 0) {
      if (direct.length >= 6) {
        return true;
      }
      if (hasCjk(direct) && direct.length >= 2 && pageTitle.length - direct.length <= 24) {
        return true;
      }
    }
    return false;
  }

  private static looksLikeMetaLine(text: string): boolean {
    const trimmed = text.trim();
    if (trimmed.length === 0 || trimmed.length > 40) {
      return false;
    }
    if (META_LINE_PUNCT_REG.test(trimmed)) {
      return false;
    }
    if (DIGIT_REG.test(trimmed)) {
      return true;
    }
    const words: string[] = ['作者', '编辑', '来源', '发布', '更新', '时间', '阅读', 'by ', 'By ', '@', '·', '|'];
    for (let i = 0; i < words.length; i++) {
      if (trimmed.indexOf(words[i]) >= 0) {
        return true;
      }
    }
    return false;
  }
}
