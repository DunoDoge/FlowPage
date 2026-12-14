// URL identity port of entry/src/main/ets/common/UrlUtil.ets and
// entry/src/main/ets/common/PlatformLink.ets.
//
// The app and the extension must agree byte-for-byte on url_key, otherwise the
// same link collected from a phone and from the browser becomes two rows with
// two ids, and LWW can never converge them (design D5). Any behaviour change
// here must be reflected in contracts/url-key-vectors.json and in the ArkTS
// source; the shared vectors are the executable contract.

export const PlatformKind = Object.freeze({
  NONE: 'none',
  BILIBILI: 'bilibili',
  ZHIHU: 'zhihu',
  WECHAT_MP: 'wechat-mp',
  XIAOHONGSHU: 'xiaohongshu',
  DOUYIN: 'douyin',
  WEIBO: 'weibo'
});

const BILIBILI_HOSTS = ['bilibili.com', 'b23.tv'];
const ZHIHU_HOSTS = ['zhihu.com'];
const WECHAT_MP_HOSTS = ['mp.weixin.qq.com'];
const XIAOHONGSHU_HOSTS = ['xiaohongshu.com', 'xhslink.com', 'xhslink.cn'];
const DOUYIN_HOSTS = ['douyin.com', 'iesdouyin.com'];
const WEIBO_HOSTS = ['weibo.com', 'm.weibo.cn', 'weibo.cn'];
const SHORT_LINK_HOSTS = ['b23.tv', 'xhslink.com', 'xhslink.cn', 'v.douyin.com', 't.cn'];

const RE_SCHEME = /^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//;
const RE_BARE_HOST = /^(?:[^\s:/?#]+\.[^\s:/?#]+)(?::\d+)?(?:[/?#].*)?$/;
const RE_BARE_HOST_WITH_LOCALHOST = /^(?:localhost|[^\s:/?#]+\.[^\s:/?#]+)(?::\d+)?(?:[/?#].*)?$/i;
const RE_VIDEO = /^\/video\/(BV[0-9A-Za-z]+|av[0-9]+)\/?$/i;
const RE_BANGUMI = /^\/bangumi\/play\/((?:ep|ss)[0-9]+)\/?$/i;
const RE_ANSWER = /^\/question\/([0-9]+)\/answer\/([0-9]+)\/?$/;
const RE_ARTICLE = /^\/p\/([0-9]+)\/?$/;
const RE_PIN = /^\/pin\/([0-9]+)\/?$/;
const RE_ZHIHU_VIDEO = /^\/video\/([0-9]+)\/?$/;
const RE_QUESTION = /^\/question\/([0-9]+)\/?$/;
const RE_WECHAT_LONG = /^\/s\/?$/;
const RE_WECHAT_SHORT = /^\/s\/([0-9A-Za-z_-]+)\/?$/;
const RE_XHS_EXPLORE = /^\/explore\/([0-9a-f]{16,40})\/?$/i;
const RE_XHS_DISCOVERY = /^\/discovery\/item\/([0-9a-f]{16,40})\/?$/i;
const RE_DOUYIN_DIRECT = /^\/(?:video|note)\/([0-9]{15,25})\/?$/;
const RE_DOUYIN_SHARE = /^\/share\/(?:video|note)\/([0-9]{15,25})\/?$/;
const RE_WEIBO_ID_PATH = /^\/(?:detail|status)\/([0-9]{10,25})\/?$/;
const RE_WEIBO_MID_PATH = /^\/[0-9]{5,25}\/([0-9A-Za-z]{6,15})\/?$/;
const RE_WEIBO_STATUS_TOKEN = /^\/(?:detail|status)\/([0-9A-Za-z]{6,15})\/?$/;
const RE_WEIBO_TTARTICLE = /^\/ttarticle\/p\/show\/?$/;
const RE_WEIBO_TV = /^\/tv\/show\/([0-9]+:[0-9A-Za-z]+)\/?$/;
const RE_WEIBO_TV_QUERY = /^\/tv\/show\/?$/;
const RE_WEIBO_VIDEO_SHOW = /^\/show\/?$/;

const BILIBILI_KEEP_PARAMS = ['p', 't'];
const WECHAT_MP_KEEP_PARAMS = ['__biz', 'mid', 'idx', 'sn'];
const XHS_KEEP_PARAMS = ['xsec_token', 'app_platform'];
const WEIBO_ARTICLE_KEEP_PARAMS = ['id'];
const WEIBO_VIDEO_KEEP_PARAMS = ['fid'];

const TRACKING_PARAMS = [
  'spm', 'from', 'source', 'share_source', 'share_from', 'fbclid',
  'gclid', 'yclid', 'mc_cid', 'mc_eid', 'ref', 'referrer', 's_cid'
];

function hasScheme(text) {
  return RE_SCHEME.test(text);
}

function isTrackingParam(key) {
  const lower = key.toLowerCase();
  if (lower.startsWith('utm_')) {
    return true;
  }
  return TRACKING_PARAMS.includes(lower);
}

// Port of UrlUtil.normalizeUrl: add a scheme, lowercase the host, drop the
// fragment and tracking params, sort the query, keep the path as-is.
export function normalizeUrl(input) {
  const text = String(input == null ? '' : input).trim();
  if (text.length === 0) {
    return '';
  }
  let withScheme = text;
  const explicit = /^([a-zA-Z][a-zA-Z0-9+.-]*):/.exec(text);
  if (explicit !== null) {
    const scheme = explicit[1].toLowerCase();
    if (scheme !== 'http' && scheme !== 'https') {
      if (!RE_BARE_HOST_WITH_LOCALHOST.test(text)) {
        return '';
      }
      withScheme = `https://${text}`;
    } else if (!hasScheme(text)) {
      withScheme = `${scheme}://${text.substring(explicit[0].length)}`;
    }
  } else if (!hasScheme(text)) {
    withScheme = `https://${text}`;
  }
  try {
    const parsed = new URL(withScheme);
    const protocol = parsed.protocol.toLowerCase();
    if (protocol !== 'http:' && protocol !== 'https:') {
      return '';
    }
    const host = parsed.hostname.toLowerCase();
    if (host.length === 0) {
      return '';
    }
    const port = parsed.port;
    const path = parsed.pathname.length > 0 ? parsed.pathname : '/';
    const pairs = [];
    parsed.searchParams.forEach((value, key) => {
      if (!isTrackingParam(key)) {
        pairs.push(`${key}=${value}`);
      }
    });
    pairs.sort();
    const query = pairs.length > 0 ? `?${pairs.join('&')}` : '';
    const portPart = port.length > 0 ? `:${port}` : '';
    return `${protocol}//${host}${portPart}${path}${query}`;
  } catch (error) {
    return '';
  }
}

function withScheme(input) {
  const text = String(input == null ? '' : input).trim();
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

function parse(input) {
  const text = withScheme(input);
  if (text.length === 0) {
    return undefined;
  }
  try {
    const parsed = new URL(text);
    const protocol = parsed.protocol.toLowerCase();
    if (protocol !== 'http:' && protocol !== 'https:') {
      return undefined;
    }
    return parsed;
  } catch (error) {
    return undefined;
  }
}

function hostMatches(host, base) {
  return host === base || host.endsWith(`.${base}`);
}

export function detectPlatform(input) {
  const parsed = parse(input);
  if (parsed === undefined) {
    return PlatformKind.NONE;
  }
  const host = parsed.hostname.toLowerCase();
  const groups = [
    [BILIBILI_HOSTS, PlatformKind.BILIBILI],
    [ZHIHU_HOSTS, PlatformKind.ZHIHU],
    [WECHAT_MP_HOSTS, PlatformKind.WECHAT_MP],
    [XIAOHONGSHU_HOSTS, PlatformKind.XIAOHONGSHU],
    [DOUYIN_HOSTS, PlatformKind.DOUYIN],
    [WEIBO_HOSTS, PlatformKind.WEIBO]
  ];
  for (const [hosts, kind] of groups) {
    for (const base of hosts) {
      if (hostMatches(host, base)) {
        return kind;
      }
    }
  }
  return PlatformKind.NONE;
}

export function isShortLink(input) {
  const parsed = parse(input);
  if (parsed === undefined) {
    return false;
  }
  const host = parsed.hostname.toLowerCase();
  return SHORT_LINK_HOSTS.includes(host);
}

function queryParam(parsed, name) {
  const value = parsed.searchParams.get(name);
  return typeof value === 'string' ? value : '';
}

function keptQuery(parsed, keepParams) {
  const pairs = [];
  parsed.searchParams.forEach((value, key) => {
    if (keepParams.includes(key.toLowerCase()) && value.length > 0) {
      pairs.push(`${key}=${value}`);
    }
  });
  pairs.sort();
  return pairs.length > 0 ? `?${pairs.join('&')}` : '';
}

// Non-platform links pass through untouched so their existing url_key (and
// therefore their historical dedupe behaviour) is preserved.
export function canonicalize(input) {
  const kind = detectPlatform(input);
  if (kind === PlatformKind.NONE) {
    return String(input == null ? '' : input).trim();
  }
  const parsed = parse(input);
  if (parsed === undefined) {
    return String(input == null ? '' : input).trim();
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
    query = keptQuery(parsed, WECHAT_MP_KEEP_PARAMS);
  } else if (kind === PlatformKind.XIAOHONGSHU &&
    (RE_XHS_EXPLORE.test(path) || RE_XHS_DISCOVERY.test(path))) {
    query = keptQuery(parsed, XHS_KEEP_PARAMS);
  } else if (kind === PlatformKind.WEIBO) {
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

export function platformKeyOf(input) {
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

// The identity of a collected link after short-link expansion and platform
// canonicalization, exactly as FlowRepository.saveUrl computes it.
export function intakeIdentity(expandedUrl) {
  const canonicalUrl = canonicalize(expandedUrl);
  return {
    canonicalUrl,
    urlKey: normalizeUrl(canonicalUrl),
    platformKey: platformKeyOf(canonicalUrl),
    platform: detectPlatform(canonicalUrl)
  };
}
