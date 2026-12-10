import { url } from '@kit.ArkTS';

// Platform rules are intentionally separate from UrlUtil.normalizeUrl: the
// global normalizer must not learn platform-specific parameter lists, or every
// historical url_key would change meaning. See design.md D1.
export enum PlatformKind {
  NONE = 0,
  BILIBILI = 1,
  ZHIHU = 2,
  WECHAT_MP = 3,
  XIAOHONGSHU = 4,
  DOUYIN = 5,
  WEIBO = 6
}

const BILIBILI_HOSTS: string[] = ['bilibili.com', 'b23.tv'];
const ZHIHU_HOSTS: string[] = ['zhihu.com'];
const WECHAT_MP_HOSTS: string[] = ['mp.weixin.qq.com'];
// The XHS app alternates the xhslink short-link TLD between .com and .cn.
const XIAOHONGSHU_HOSTS: string[] = ['xiaohongshu.com', 'xhslink.com', 'xhslink.cn'];
const DOUYIN_HOSTS: string[] = ['douyin.com', 'iesdouyin.com'];
// t.cn is Sina's general short-link service, used by Weibo and by other Sina
// properties; it is deliberately absent here and only expanded by the
// resolver, so non-Weibo t.cn links are classified by their final host.
const WEIBO_HOSTS: string[] = ['weibo.com', 'm.weibo.cn', 'weibo.cn'];
// Exact-host short-link services the intake tries to expand; v.douyin.com is
// covered by DOUYIN_HOSTS as a douyin.com subdomain but must be listed here on
// its own for the resolver gate. t.cn belongs here only: it is Sina's general
// short-link service, so the final host decides whether it is Weibo.
const SHORT_LINK_HOSTS: string[] = ['b23.tv', 'xhslink.com', 'xhslink.cn', 'v.douyin.com', 't.cn'];

const RE_SCHEME = new RegExp('^[a-zA-Z][a-zA-Z0-9+.-]*://');
const RE_BARE_HOST = new RegExp('^(?:[^\\s:/?#]+\\.[^\\s:/?#]+)(?::\\d+)?(?:[/?#].*)?$');
const RE_VIDEO = new RegExp('^/video/(BV[0-9A-Za-z]+|av[0-9]+)/?$', 'i');
const RE_BANGUMI = new RegExp('^/bangumi/play/((?:ep|ss)[0-9]+)/?$', 'i');
const RE_ANSWER = new RegExp('^/question/([0-9]+)/answer/([0-9]+)/?$');
const RE_ARTICLE = new RegExp('^/p/([0-9]+)/?$');
const RE_PIN = new RegExp('^/pin/([0-9]+)/?$');
const RE_ZHIHU_VIDEO = new RegExp('^/video/([0-9]+)/?$');
const RE_QUESTION = new RegExp('^/question/([0-9]+)/?$');
// WeChat MP carries two shapes: /s/<token> (identity in the path, query is
// pure noise) and /s?__biz=…&mid=…&idx=…&sn=… (identity in the query). The
// two are not derivable from each other offline, so dedupe stays same-shape.
const RE_WECHAT_LONG = new RegExp('^/s/?$');
const RE_WECHAT_SHORT = new RegExp('^/s/([0-9A-Za-z_-]+)/?$');
// XHS note ids are 24/25-char hex ObjectIds; /explore/{id} and
// /discovery/item/{id} are two entrances of the same note (D11).
const RE_XHS_EXPLORE = new RegExp('^/explore/([0-9a-f]{16,40})/?$', 'i');
const RE_XHS_DISCOVERY = new RegExp('^/discovery/item/([0-9a-f]{16,40})/?$', 'i');
// Douyin aweme ids are 19/20-digit numbers; /video/{id} and /note/{id} on
// douyin.com plus /share/video/{id} on iesdouyin.com are the same work (D12).
const RE_DOUYIN_DIRECT = new RegExp('^/(?:video|note)/([0-9]{15,25})/?$');
const RE_DOUYIN_SHARE = new RegExp('^/share/(?:video|note)/([0-9]{15,25})/?$');
// Weibo status ids are 15-25 digit numbers. PC links carry a base62 mid
// (/<uid>/<mid>) while m.weibo.cn carries the numeric id; the two forms are
// not derivable offline, so dedupe stays same-shape (design D3).
const RE_WEIBO_ID_PATH = new RegExp('^/(?:detail|status)/([0-9]{10,25})/?$');
const RE_WEIBO_MID_PATH = new RegExp('^/[0-9]{5,25}/([0-9A-Za-z]{6,15})/?$');
// A mobile client redirects the PC /<uid>/<token> form to
// m.weibo.cn/status/<same token>: the token is string-equal, so it keys into
// the same weibo:mid namespace (write-back gate + save-side dedupe share it).
// Numeric status ids still win first via RE_WEIBO_ID_PATH.
const RE_WEIBO_STATUS_TOKEN = new RegExp('^/(?:detail|status)/([0-9A-Za-z]{6,15})/?$');
const RE_WEIBO_TTARTICLE = new RegExp('^/ttarticle/p/show/?$');
const RE_WEIBO_TV = new RegExp('^/tv/show/([0-9]+:[0-9A-Za-z]+)/?$');
// Query-form video page: /tv/show?fid=… keeps its id in the query, unlike the
// path-form /tv/show/<fid>. Without this branch the id would be stripped and
// every Weibo video would collapse onto the same /tv/show url_key.
const RE_WEIBO_TV_QUERY = new RegExp('^/tv/show/?$');
const RE_WEIBO_VIDEO_SHOW = new RegExp('^/show/?$');
const RE_AV_ID = new RegExp('^av([0-9]+)$', 'i');
const RE_NUMERIC = new RegExp('^[0-9]+$');

// B站 content pages keep only positional parameters; every other query pair on
// a share link is noise (spm_id_from / vd_source / share_medium ...). Zhihu
// share links carry no positional parameter at all. WeChat MP long links keep
// only their four identity params; scene / sessionid / clicktime and friends
// are per-share noise. XHS note pages keep xsec_token + app_platform: without
// the token the note degrades to a login wall even in a browser, and the
// app_platform variant is the one whose SSR carries og metadata.
const BILIBILI_KEEP_PARAMS: string[] = ['p', 't'];
const WECHAT_MP_KEEP_PARAMS: string[] = ['__biz', 'mid', 'idx', 'sn'];
const XHS_KEEP_PARAMS: string[] = ['xsec_token', 'app_platform'];
// Weibo share links carry only noise (from / wvr / mod / type / share_from).
// The two shapes whose identity lives in the query keep exactly one param.
const WEIBO_ARTICLE_KEEP_PARAMS: string[] = ['id'];
const WEIBO_VIDEO_KEEP_PARAMS: string[] = ['fid'];

function withScheme(input: string): string {
  const text = input.trim();
  if (text.length === 0) {
    return '';
  }
  if (RE_SCHEME.test(text)) {
    return text;
  }
  if (!RE_BARE_HOST.test(text)) {
    return '';
  }
  return `https://${text}`;
}

function parse(input: string): url.URL | undefined {
  const text = withScheme(input);
  if (text.length === 0) {
    return undefined;
  }
  try {
    const parsed = new url.URL(text);
    const protocol = parsed.protocol.toLowerCase();
    if (protocol !== 'http:' && protocol !== 'https:') {
      return undefined;
    }
    return parsed;
  } catch (error) {
    return undefined;
  }
}

function hostMatches(host: string, base: string): boolean {
  return host === base || host.endsWith(`.${base}`);
}

export function detectPlatform(input: string): PlatformKind {
  const parsed = parse(input);
  if (parsed === undefined) {
    return PlatformKind.NONE;
  }
  const host = parsed.hostname.toLowerCase();
  for (let i = 0; i < BILIBILI_HOSTS.length; i++) {
    if (hostMatches(host, BILIBILI_HOSTS[i])) {
      return PlatformKind.BILIBILI;
    }
  }
  for (let i = 0; i < ZHIHU_HOSTS.length; i++) {
    if (hostMatches(host, ZHIHU_HOSTS[i])) {
      return PlatformKind.ZHIHU;
    }
  }
  for (let i = 0; i < WECHAT_MP_HOSTS.length; i++) {
    if (hostMatches(host, WECHAT_MP_HOSTS[i])) {
      return PlatformKind.WECHAT_MP;
    }
  }
  for (let i = 0; i < XIAOHONGSHU_HOSTS.length; i++) {
    if (hostMatches(host, XIAOHONGSHU_HOSTS[i])) {
      return PlatformKind.XIAOHONGSHU;
    }
  }
  for (let i = 0; i < DOUYIN_HOSTS.length; i++) {
    if (hostMatches(host, DOUYIN_HOSTS[i])) {
      return PlatformKind.DOUYIN;
    }
  }
  for (let i = 0; i < WEIBO_HOSTS.length; i++) {
    if (hostMatches(host, WEIBO_HOSTS[i])) {
      return PlatformKind.WEIBO;
    }
  }
  return PlatformKind.NONE;
}

// Body completion through the reading layer's visible Web: Zhihu and Weibo
// gate every raw HTTP client, and Bilibili dynamic/opus pages render their
// article and images client-side. Douyin share pages answer raw GET with a
// generic slogan shell; the work data only exists in the hydrated page
// (captured into __FP_DY_DETAIL by the start script). Video/bangumi rows
// (Bilibili) stay view-only.
export function needsVisibleExtract(input: string): boolean {
  const kind = detectPlatform(input);
  if (kind === PlatformKind.ZHIHU || kind === PlatformKind.WEIBO ||
    kind === PlatformKind.DOUYIN) {
    return true;
  }
  if (kind === PlatformKind.BILIBILI) {
    const parsed = parse(input);
    if (parsed === undefined) {
      return false;
    }
    const host = parsed.hostname.toLowerCase();
    const path = parsed.pathname;
    return host === 't.bilibili.com' || path.indexOf('/opus') === 0 ||
      path.indexOf('/dynamic') === 0;
  }
  return false;
}

// Opus pages are SSR under both the desktop and mobile hosts, so their body
// can be parsed from a plain fetch; t.bilibili.com dynamics stay a shell.
export function isBilibiliOpusUrl(input: string): boolean {
  if (detectPlatform(input) !== PlatformKind.BILIBILI) {
    return false;
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return false;
  }
  const path = parsed.pathname;
  return path === '/opus' || path.indexOf('/opus/') === 0;
}

export function isShortLink(input: string): boolean {
  const parsed = parse(input);
  if (parsed === undefined) {
    return false;
  }
  const host = parsed.hostname.toLowerCase();
  for (let i = 0; i < SHORT_LINK_HOSTS.length; i++) {
    if (host === SHORT_LINK_HOSTS[i]) {
      return true;
    }
  }
  return false;
}

// The device runtime's URLSearchParams.get yields undefined (not the declared
// null) for a missing key; both must read as absent.
function queryParam(parsed: url.URL, name: string): string {
  const value = parsed.searchParams.get(name);
  return typeof value === 'string' ? value : '';
}

function keptQuery(parsed: url.URL, keepParams: string[]): string {
  const pairs: string[] = [];
  parsed.searchParams.forEach((value: string, key: string) => {
    if (keepParams.indexOf(key.toLowerCase()) >= 0 && value.length > 0) {
      pairs.push(`${key}=${value}`);
    }
  });
  pairs.sort();
  return pairs.length > 0 ? `?${pairs.join('&')}` : '';
}

// XHS note bodies only ship in the SSR payload of the discovery page. The
// explore path stays the stored/open URL, but a raw mobile fetch of it lands
// on the security page; request discovery with only the note token instead.
// app_platform is deliberately dropped: the Android variant returns the
// security page even with a valid token.
export function xhsContentUrl(input: string): string {
  const kind = detectPlatform(input);
  if (kind !== PlatformKind.XIAOHONGSHU) {
    return input;
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return input;
  }
  const path = parsed.pathname;
  const explore = RE_XHS_EXPLORE.exec(path);
  const discovery = RE_XHS_DISCOVERY.exec(path);
  const noteId = explore !== null ? explore[1] : (discovery !== null ? discovery[1] : '');
  if (noteId.length === 0) {
    return input;
  }
  const token = queryParam(parsed, 'xsec_token');
  const query = token.length > 0 ? `?xsec_token=${encodeURIComponent(token)}` : '';
  return `https://www.xiaohongshu.com/discovery/item/${noteId}${query}`;
}

// Non-platform links pass through untouched so their existing url_key (and
// therefore their historical dedupe behavior) is preserved.
export function canonicalize(input: string): string {
  const kind = detectPlatform(input);
  if (kind === PlatformKind.NONE) {
    return input.trim();
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return input.trim();
  }
  const protocol = parsed.protocol.toLowerCase();
  const host = parsed.hostname.toLowerCase();
  const path = parsed.pathname.length > 0 ? parsed.pathname : '/';
  const port = parsed.port;
  const portPart = port.length > 0 ? `:${port}` : '';
  let query = '';
  if (kind === PlatformKind.BILIBILI) {
    query = keptQuery(parsed, BILIBILI_KEEP_PARAMS);
  } else if (kind === PlatformKind.WECHAT_MP && !RE_WECHAT_SHORT.test(path)) {
    // Long form /s?__biz=… keeps its identity params; the /s/<token> short
    // form carries everything in the path and loses the whole query.
    query = keptQuery(parsed, WECHAT_MP_KEEP_PARAMS);
  } else if (kind === PlatformKind.XIAOHONGSHU &&
    (RE_XHS_EXPLORE.test(path) || RE_XHS_DISCOVERY.test(path))) {
    query = keptQuery(parsed, XHS_KEEP_PARAMS);
  } else if (kind === PlatformKind.WEIBO) {
    // Body shapes (/detail/<id>, /status/<id>, /<uid>/<mid>) drop the whole
    // query; only the article and video shapes hold identity there.
    if (RE_WEIBO_TTARTICLE.test(path)) {
      query = keptQuery(parsed, WEIBO_ARTICLE_KEEP_PARAMS);
    } else if (host === 'video.weibo.com' && RE_WEIBO_VIDEO_SHOW.test(path)) {
      query = keptQuery(parsed, WEIBO_VIDEO_KEEP_PARAMS);
    } else if (RE_WEIBO_TV_QUERY.test(path)) {
      query = keptQuery(parsed, WEIBO_VIDEO_KEEP_PARAMS);
    }
  }
  return `${protocol}//${host}${portPart}${path}${query}`;
}

// Stable identity used to recognize a link that already exists under the old
// share-parameter form. Part position is part of the identity: P1 and P3 are
// intentionally two entries. See design.md D2.
export function platformKeyOf(input: string): string {
  const kind = detectPlatform(input);
  if (kind === PlatformKind.NONE) {
    return '';
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return '';
  }
  const path = parsed.pathname;
  if (kind === PlatformKind.BILIBILI) {
    const video = RE_VIDEO.exec(path);
    if (video !== null) {
      const part = queryParam(parsed, 'p');
      const normalizedPart = part.length === 0 ? '1' : part;
      return `bilibili:${video[1].toUpperCase()}#p=${normalizedPart}`;
    }
    const bangumi = RE_BANGUMI.exec(path);
    if (bangumi !== null) {
      return `bilibili:${bangumi[1].toLowerCase()}`;
    }
    return `bilibili:${path.toLowerCase()}`;
  }
  if (kind === PlatformKind.WECHAT_MP) {
    // Same-shape identity only: token (short) and sn (long) are not derivable
    // from each other offline, so cross-shape dedupe is out of scope (D10).
    const shortForm = RE_WECHAT_SHORT.exec(path);
    if (shortForm !== null) {
      return `wechat-mp:token:${shortForm[1]}`;
    }
    if (RE_WECHAT_LONG.test(path)) {
      const sn = queryParam(parsed, 'sn');
      if (sn.length > 0) {
        return `wechat-mp:sn:${sn}`;
      }
    }
    return `wechat-mp:${path.toLowerCase()}`;
  }
  if (kind === PlatformKind.XIAOHONGSHU) {
    const explore = RE_XHS_EXPLORE.exec(path);
    if (explore !== null) {
      return `xiaohongshu:note:${explore[1].toLowerCase()}`;
    }
    const discovery = RE_XHS_DISCOVERY.exec(path);
    if (discovery !== null) {
      return `xiaohongshu:note:${discovery[1].toLowerCase()}`;
    }
    return `xiaohongshu:${path.toLowerCase()}`;
  }
  if (kind === PlatformKind.DOUYIN) {
    const direct = RE_DOUYIN_DIRECT.exec(path);
    if (direct !== null) {
      return `douyin:aweme:${direct[1]}`;
    }
    const share = RE_DOUYIN_SHARE.exec(path);
    if (share !== null) {
      return `douyin:aweme:${share[1]}`;
    }
    return `douyin:${path.toLowerCase()}`;
  }
  if (kind === PlatformKind.WEIBO) {
    const host = parsed.hostname.toLowerCase();
    const idPath = RE_WEIBO_ID_PATH.exec(path);
    if (idPath !== null) {
      return `weibo:status:${idPath[1]}`;
    }
    const statusToken = RE_WEIBO_STATUS_TOKEN.exec(path);
    if (statusToken !== null) {
      return `weibo:mid:${statusToken[1]}`;
    }
    const midPath = RE_WEIBO_MID_PATH.exec(path);
    if (midPath !== null) {
      return `weibo:mid:${midPath[1]}`;
    }
    if (RE_WEIBO_TTARTICLE.test(path)) {
      const articleId = queryParam(parsed, 'id');
      if (articleId.length > 0) {
        return `weibo:article:${articleId}`;
      }
    }
    const tv = RE_WEIBO_TV.exec(path);
    if (tv !== null) {
      return `weibo:video:${tv[1]}`;
    }
    if (host === 'video.weibo.com' && RE_WEIBO_VIDEO_SHOW.test(path)) {
      const fid = queryParam(parsed, 'fid');
      if (fid.length > 0) {
        return `weibo:video:${fid}`;
      }
    }
    if (RE_WEIBO_TV_QUERY.test(path)) {
      const fid = queryParam(parsed, 'fid');
      if (fid.length > 0) {
        return `weibo:video:${fid}`;
      }
    }
    return `weibo:${path.toLowerCase()}`;
  }
  const answer = RE_ANSWER.exec(path);
  if (answer !== null) {
    return `zhihu:answer:${answer[2]}`;
  }
  const article = RE_ARTICLE.exec(path);
  if (article !== null) {
    return `zhihu:article:${article[1]}`;
  }
  const pin = RE_PIN.exec(path);
  if (pin !== null) {
    return `zhihu:pin:${pin[1]}`;
  }
  const video = RE_ZHIHU_VIDEO.exec(path);
  if (video !== null) {
    return `zhihu:video:${video[1]}`;
  }
  const question = RE_QUESTION.exec(path);
  if (question !== null) {
    return `zhihu:question:${question[1]}`;
  }
  return `zhihu:${path.toLowerCase()}`;
}


// Stable-identity comparison for the platforms whose body is completed from a
// rendered Web page. A live URL often drifts from the bookmark (www vs bare
// host, risk-control or share params), so the snapshot gate compares the
// platform identity, not the normalized string. Other platforms return false.
export function samePlatformPage(a: string, b: string): boolean {
  const kind = detectPlatform(a);
  if (kind !== PlatformKind.ZHIHU && kind !== PlatformKind.WEIBO &&
    kind !== PlatformKind.BILIBILI && kind !== PlatformKind.XIAOHONGSHU &&
    kind !== PlatformKind.DOUYIN) {
    return false;
  }
  if (detectPlatform(b) !== kind) {
    return false;
  }
  if (kind === PlatformKind.BILIBILI) {
    // B站 opus/dynamic pages drift between m./www./t. hosts and a short link
    // cannot be expanded offline; the live URL is whatever the bookmark link
    // landed on, so a short-link side means the same page by construction.
    if (isShortLink(a) || isShortLink(b)) {
      return true;
    }
  }
  const key = platformKeyOf(a);
  return key.length > 0 && key === platformKeyOf(b);
}

// Narrow token for the DAO fallback query: the part that can be matched with a
// LIKE inside the stored url. Returns '' when the link carries no stable id.
export function platformTokenOf(input: string): string {
  const kind = detectPlatform(input);
  if (kind === PlatformKind.NONE) {
    return '';
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return '';
  }
  const path = parsed.pathname;
  if (kind === PlatformKind.BILIBILI) {
    const video = RE_VIDEO.exec(path);
    if (video !== null) {
      return video[1];
    }
    const bangumi = RE_BANGUMI.exec(path);
    if (bangumi !== null) {
      return bangumi[1];
    }
    return '';
  }
  if (kind === PlatformKind.WECHAT_MP) {
    const shortForm = RE_WECHAT_SHORT.exec(path);
    if (shortForm !== null) {
      return shortForm[1];
    }
    if (RE_WECHAT_LONG.test(path)) {
      return queryParam(parsed, 'sn');
    }
    return '';
  }
  if (kind === PlatformKind.XIAOHONGSHU) {
    const explore = RE_XHS_EXPLORE.exec(path);
    if (explore !== null) {
      return explore[1].toLowerCase();
    }
    const discovery = RE_XHS_DISCOVERY.exec(path);
    if (discovery !== null) {
      return discovery[1].toLowerCase();
    }
    return '';
  }
  if (kind === PlatformKind.DOUYIN) {
    const direct = RE_DOUYIN_DIRECT.exec(path);
    if (direct !== null) {
      return direct[1];
    }
    const share = RE_DOUYIN_SHARE.exec(path);
    if (share !== null) {
      return share[1];
    }
    return '';
  }
  if (kind === PlatformKind.WEIBO) {
    const host = parsed.hostname.toLowerCase();
    const idPath = RE_WEIBO_ID_PATH.exec(path);
    if (idPath !== null) {
      return idPath[1];
    }
    const statusToken = RE_WEIBO_STATUS_TOKEN.exec(path);
    if (statusToken !== null) {
      return statusToken[1];
    }
    const midPath = RE_WEIBO_MID_PATH.exec(path);
    if (midPath !== null) {
      return midPath[1];
    }
    if (RE_WEIBO_TTARTICLE.test(path)) {
      return queryParam(parsed, 'id');
    }
    const tv = RE_WEIBO_TV.exec(path);
    if (tv !== null) {
      return tv[1];
    }
    if (host === 'video.weibo.com' && RE_WEIBO_VIDEO_SHOW.test(path)) {
      return queryParam(parsed, 'fid');
    }
    if (RE_WEIBO_TV_QUERY.test(path)) {
      return queryParam(parsed, 'fid');
    }
    return '';
  }
  const answer = RE_ANSWER.exec(path);
  if (answer !== null) {
    return answer[2];
  }
  const article = RE_ARTICLE.exec(path);
  if (article !== null) {
    return article[1];
  }
  const pin = RE_PIN.exec(path);
  if (pin !== null) {
    return pin[1];
  }
  const video = RE_ZHIHU_VIDEO.exec(path);
  if (video !== null) {
    return video[1];
  }
  const question = RE_QUESTION.exec(path);
  if (question !== null) {
    return question[1];
  }
  return '';
}

// A platform video page: the identity a video block needs. B站's play page is
// the official embed player (the in-app overlay target); other platforms
// backfill their own page URL as the play page.
export class PlatformVideo {
  kind: PlatformKind = PlatformKind.NONE;
  vid: string = '';
  page: number = 1;
  playPageUrl: string = '';
}

// Canonical B站 embed player URL. View-time knobs (autoplay, danmaku) are
// deliberately absent: snapshots must not bake player UX into stored data.
export function bilibiliEmbedPlayerUrl(vid: string, page: number): string {
  const trimmed = vid.trim();
  const pagePart = page > 1 ? `&page=${page}` : '';
  const av = RE_AV_ID.exec(trimmed);
  if (av !== null) {
    return `https://player.bilibili.com/player.html?aid=${av[1]}${pagePart}`;
  }
  return `https://player.bilibili.com/player.html?bvid=${trimmed}${pagePart}`;
}

function positivePage(text: string): number {
  const value = parseInt(text, 10);
  return !isNaN(value) && value > 1 ? value : 1;
}

// Recognizes a platform video page URL. The B站 embed form
// (player.bilibili.com/player.html?bvid=…/aid=…) maps to the same identity as
// the video page so iframes and bookmarks converge. Non-video pages return
// undefined.
export function platformVideoOf(input: string): PlatformVideo | undefined {
  const parsed = parse(input);
  if (parsed === undefined) {
    return undefined;
  }
  const kind = detectPlatform(input);
  const path = parsed.pathname;
  if (kind === PlatformKind.BILIBILI) {
    const video = RE_VIDEO.exec(path);
    if (video !== null) {
      const page = positivePage(queryParam(parsed, 'p'));
      const result = new PlatformVideo();
      result.kind = PlatformKind.BILIBILI;
      result.vid = video[1];
      result.page = page;
      result.playPageUrl = bilibiliEmbedPlayerUrl(video[1], page);
      return result;
    }
    if (parsed.hostname.toLowerCase() === 'player.bilibili.com' && path === '/player.html') {
      const bvid = queryParam(parsed, 'bvid');
      const aid = queryParam(parsed, 'aid');
      const vid = bvid.length > 0 ? bvid : (RE_NUMERIC.test(aid) ? `av${aid}` : '');
      if (vid.length === 0) {
        return undefined;
      }
      const page = positivePage(queryParam(parsed, 'page'));
      const result = new PlatformVideo();
      result.kind = PlatformKind.BILIBILI;
      result.vid = vid;
      result.page = page;
      result.playPageUrl = bilibiliEmbedPlayerUrl(vid, page);
      return result;
    }
    return undefined;
  }
  if (kind === PlatformKind.WEIBO) {
    const host = parsed.hostname.toLowerCase();
    let fid = '';
    const tv = RE_WEIBO_TV.exec(path);
    if (tv !== null) {
      fid = tv[1];
    } else if (RE_WEIBO_TV_QUERY.test(path) ||
      (host === 'video.weibo.com' && RE_WEIBO_VIDEO_SHOW.test(path))) {
      fid = queryParam(parsed, 'fid');
    }
    if (fid.length === 0) {
      return undefined;
    }
    const result = new PlatformVideo();
    result.kind = PlatformKind.WEIBO;
    result.vid = fid;
    result.playPageUrl = canonicalize(input);
    return result;
  }
  if (kind === PlatformKind.DOUYIN) {
    const direct = RE_DOUYIN_DIRECT.exec(path);
    const share = RE_DOUYIN_SHARE.exec(path);
    const id = direct !== null ? direct[1] : (share !== null ? share[1] : '');
    if (id.length === 0) {
      return undefined;
    }
    const result = new PlatformVideo();
    result.kind = PlatformKind.DOUYIN;
    result.vid = id;
    result.playPageUrl = canonicalize(input);
    return result;
  }
  return undefined;
}

export class XhsPageIdentity {
  noteId: string = '';
  shortLink: boolean = false;
  candidate: boolean = false;
}

// One place decides whether a URL pair is an XHS note candidate. The primary
// URL is the bookmark; the fallback is the live Web URL, which is where a
// short link reveals its note id after the GET redirect.
export function xhsPageIdentity(primaryUrl: string, fallbackUrl: string): XhsPageIdentity {
  const identity = new XhsPageIdentity();
  identity.shortLink = isShortLink(primaryUrl) || isShortLink(fallbackUrl);
  const primaryToken = platformTokenOf(primaryUrl);
  identity.noteId = primaryToken.length > 0 ? primaryToken : platformTokenOf(fallbackUrl);
  const xhsPage = detectPlatform(primaryUrl) === PlatformKind.XIAOHONGSHU ||
    detectPlatform(fallbackUrl) === PlatformKind.XIAOHONGSHU;
  identity.candidate = xhsPage && (identity.noteId.length > 0 || identity.shortLink);
  return identity;
}

export function folderNameOf(kind: PlatformKind): string {
  if (kind === PlatformKind.BILIBILI) {
    return 'B站';
  }
  if (kind === PlatformKind.ZHIHU) {
    return '知乎';
  }
  if (kind === PlatformKind.WECHAT_MP) {
    return '公众号';
  }
  if (kind === PlatformKind.XIAOHONGSHU) {
    return '小红书';
  }
  if (kind === PlatformKind.DOUYIN) {
    return '抖音';
  }
  if (kind === PlatformKind.WEIBO) {
    return '微博';
  }
  return '';
}

// Stored in folder.kind. The value is a free-form string on an existing sync
// channel, and the HTML exporter only recognizes toolbar/unfiled, so this never
// leaks into a browser bookmark file.
export function platformKindTag(kind: PlatformKind): string {
  if (kind === PlatformKind.BILIBILI) {
    return 'platform:bilibili';
  }
  if (kind === PlatformKind.ZHIHU) {
    return 'platform:zhihu';
  }
  if (kind === PlatformKind.WECHAT_MP) {
    return 'platform:wechat-mp';
  }
  if (kind === PlatformKind.XIAOHONGSHU) {
    return 'platform:xiaohongshu';
  }
  if (kind === PlatformKind.DOUYIN) {
    return 'platform:douyin';
  }
  if (kind === PlatformKind.WEIBO) {
    return 'platform:weibo';
  }
  return '';
}

export function platformOfKindTag(kind: string): PlatformKind {
  if (kind === 'platform:bilibili') {
    return PlatformKind.BILIBILI;
  }
  if (kind === 'platform:zhihu') {
    return PlatformKind.ZHIHU;
  }
  if (kind === 'platform:wechat-mp') {
    return PlatformKind.WECHAT_MP;
  }
  if (kind === 'platform:xiaohongshu') {
    return PlatformKind.XIAOHONGSHU;
  }
  if (kind === 'platform:douyin') {
    return PlatformKind.DOUYIN;
  }
  if (kind === 'platform:weibo') {
    return PlatformKind.WEIBO;
  }
  return PlatformKind.NONE;
}

// Native app scheme; callers must fall back to https when startAbility fails.
export function appUriOf(input: string): string {
  const kind = detectPlatform(input);
  if (kind === PlatformKind.NONE) {
    return '';
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return '';
  }
  const path = parsed.pathname;
  if (kind === PlatformKind.WECHAT_MP) {
    // No native scheme; the empty string routes callers straight to https.
    return '';
  }
  if (kind === PlatformKind.XIAOHONGSHU) {
    const explore = RE_XHS_EXPLORE.exec(path);
    if (explore !== null) {
      return `xhsdiscover://item/${explore[1].toLowerCase()}`;
    }
    const discovery = RE_XHS_DISCOVERY.exec(path);
    if (discovery !== null) {
      return `xhsdiscover://item/${discovery[1].toLowerCase()}`;
    }
    return '';
  }
  if (kind === PlatformKind.DOUYIN) {
    const direct = RE_DOUYIN_DIRECT.exec(path);
    if (direct !== null) {
      return `snssdk1128://aweme/detail/${direct[1]}`;
    }
    const share = RE_DOUYIN_SHARE.exec(path);
    if (share !== null) {
      return `snssdk1128://aweme/detail/${share[1]}`;
    }
    return '';
  }
  if (kind === PlatformKind.WEIBO) {
    // The native client opens status details through mblogid; article and
    // video ids have no verified mapping, so they fall back to https.
    const idPath = RE_WEIBO_ID_PATH.exec(path);
    if (idPath !== null) {
      return `sinaweibo://detail?mblogid=${idPath[1]}`;
    }
    const midPath = RE_WEIBO_MID_PATH.exec(path);
    if (midPath !== null) {
      return `sinaweibo://detail?mblogid=${midPath[1]}`;
    }
    return '';
  }
  if (kind === PlatformKind.BILIBILI) {
    const video = RE_VIDEO.exec(path);
    if (video !== null) {
      const part = queryParam(parsed, 'p');
      const suffix = part.length === 0 ? '' : `?p=${part}`;
      return `bilibili://video/${video[1]}${suffix}`;
    }
    const bangumi = RE_BANGUMI.exec(path);
    if (bangumi !== null) {
      return `bilibili://bangumi/play/${bangumi[1]}`;
    }
    return '';
  }
  const answer = RE_ANSWER.exec(path);
  if (answer !== null) {
    return `zhihu://answers/${answer[2]}`;
  }
  const article = RE_ARTICLE.exec(path);
  if (article !== null) {
    return `zhihu://article/${article[1]}`;
  }
  const pin = RE_PIN.exec(path);
  if (pin !== null) {
    return `zhihu://pins/${pin[1]}`;
  }
  const video = RE_ZHIHU_VIDEO.exec(path);
  if (video !== null) {
    return `zhihu://video/${video[1]}`;
  }
  const question = RE_QUESTION.exec(path);
  if (question !== null) {
    return `zhihu://questions/${question[1]}`;
  }
  return '';
}