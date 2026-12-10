import { ArticleBlock, ArticleBlockType, ArticleDocument, normalizeNewlines } from '../model/Article';
import { Limits } from './Constants';
import { PlatformKind, platformKindTag } from './PlatformLink';
import { decodeBridgeString } from './WebBridge';

const MAX_IMAGES: number = 100;
const RE_STATUS_CODE = new RegExp('"status_code"\\s*:\\s*(-?[0-9]+)');
const RE_AWEME_MARKER = new RegExp('"aweme_detail"\\s*:\\s*\\{');
// Mobile-form share pages (douyin_ug app) hydrate via
// /web/api/v2/aweme/iteminfo/ whose payload wraps the work in item_list[0]
// with the same field schema as aweme_detail.
const RE_ITEM_LIST_MARKER = new RegExp('"item_list"\\s*:\\s*\\[');
const RE_AWEME_ID = new RegExp('"aweme_id"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_DESC = new RegExp('"desc"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_MEDIA_TYPE = new RegExp('"media_type"\\s*:\\s*(-?[0-9]+)');
// Douyin duration fields carry milliseconds (1856200 → 1856.2s, spike fixture).
const RE_DURATION = new RegExp('"duration"\\s*:\\s*([0-9]+)');
const RE_VIDEO_MARKER = new RegExp('"video"\\s*:\\s*\\{');
const RE_COVER_MARKER = new RegExp('"cover"\\s*:\\s*\\{');
const RE_ORIGIN_COVER_MARKER = new RegExp('"cover_original_scale"\\s*:\\s*\\{');
const RE_IMAGES_MARKER = new RegExp('"images"\\s*:\\s*\\[');
const RE_TEXT_EXTRA_MARKER = new RegExp('"text_extra"\\s*:\\s*\\[');
const RE_URL_LIST_MARKER = new RegExp('"url_list"\\s*:\\s*\\[');
const RE_ANY_STRING = new RegExp('"((?:[^"\\\\]|\\\\.)*)"', 'g');
const RE_HASHTAG_NAME = new RegExp('"hashtag_name"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_TEXT_EXTRA_TYPE = new RegExp('"type"\\s*:\\s*(-?[0-9]+)');
const RE_WIDTH = new RegExp('"width"\\s*:\\s*([0-9]+)');
const RE_HEIGHT = new RegExp('"height"\\s*:\\s*([0-9]+)');
// A caption may end with a run of hashtag tokens ("…正文#甲 #乙"); the title
// drops that run while the body keeps the caption verbatim (design D7).
const RE_TRAILING_HASHTAGS = new RegExp('(?:\\s*#[^\\s#]+)+\\s*$');

export class DouyinWork {
  awemeId: string = '';
  caption: string = '';
  title: string = '';
  hashtags: string[] = [];
  mediaType: number = -1;
  isVideo: boolean = false;
  durationSeconds: number = 0;
  coverUrl: string = '';
  images: DouyinImage[] = [];
}

export class DouyinImage {
  url: string = '';
  width: number = 0;
  height: number = 0;
}

export class DouyinExtraction {
  title: string = '';
  tags: string[] = [];
  article: ArticleDocument = new ArticleDocument();
}

function findJsonEnd(source: string, start: number, open: string, close: string): number {
  let depth = 1;
  let inString = false;
  let escaped = false;
  for (let i = start; i < source.length; i++) {
    const ch = source.charAt(i);
    if (inString) {
      if (escaped) {
        escaped = false;
        continue;
      }
      if (ch === '\\') {
        escaped = true;
        continue;
      }
      if (ch === '"') {
        inString = false;
      }
      continue;
    }
    if (ch === '"') {
      inString = true;
      continue;
    }
    if (ch === open) {
      depth = depth + 1;
      continue;
    }
    if (ch === close) {
      depth = depth - 1;
      if (depth === 0) {
        return i;
      }
    }
  }
  return -1;
}

function firstString(regex: RegExp, text: string): string {
  regex.lastIndex = 0;
  const match = regex.exec(text);
  return match !== null ? match[1] : '';
}

function firstNumber(regex: RegExp, text: string, fallback: number): number {
  regex.lastIndex = 0;
  const match = regex.exec(text);
  if (match === null) {
    return fallback;
  }
  const parsed = parseInt(match[1], 10);
  return isNaN(parsed) ? fallback : parsed;
}

function objectSpan(text: string, marker: RegExp): string | undefined {
  marker.lastIndex = 0;
  const found = marker.exec(text);
  if (found === null) {
    return undefined;
  }
  const start = found.index + found[0].length;
  const end = findJsonEnd(text, start, '{', '}');
  return end >= 0 ? text.substring(start, end) : undefined;
}

function arraySpan(text: string, marker: RegExp): string {
  marker.lastIndex = 0;
  const found = marker.exec(text);
  if (found === null) {
    return '';
  }
  const start = found.index + found[0].length;
  const end = findJsonEnd(text, start, '[', ']');
  return end >= 0 ? text.substring(start, end) : '';
}

function jsonObjects(list: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let inString = false;
  let escaped = false;
  let start = -1;
  for (let i = 0; i < list.length; i++) {
    const ch = list.charAt(i);
    if (inString) {
      if (escaped) {
        escaped = false;
        continue;
      }
      if (ch === '\\') {
        escaped = true;
        continue;
      }
      if (ch === '"') {
        inString = false;
      }
      continue;
    }
    if (ch === '"') {
      inString = true;
      continue;
    }
    if (ch === '{') {
      if (depth === 0) {
        start = i;
      }
      depth = depth + 1;
      continue;
    }
    if (ch === '}') {
      depth = depth - 1;
      if (depth === 0 && start >= 0) {
        out.push(list.substring(start, i + 1));
        start = -1;
      }
    }
  }
  return out;
}

function normalizeImageUrl(raw: string): string {
  const url = raw.trim();
  if (url.startsWith('http://')) {
    return `https://${url.substring(7)}`;
  }
  if (url.startsWith('https://')) {
    return url;
  }
  if (url.startsWith('//')) {
    return `https:${url}`;
  }
  return '';
}

function firstUrlInList(objectText: string): string {
  const span = arraySpan(objectText, RE_URL_LIST_MARKER);
  if (span.length === 0) {
    return '';
  }
  RE_ANY_STRING.lastIndex = 0;
  let match = RE_ANY_STRING.exec(span);
  while (match !== null) {
    const url = normalizeImageUrl(decodeBridgeString(match[1]));
    if (url.length > 0) {
      return url;
    }
    match = RE_ANY_STRING.exec(span);
  }
  return '';
}

function parseHashtags(body: string): string[] {
  const out: string[] = [];
  const span = arraySpan(body, RE_TEXT_EXTRA_MARKER);
  if (span.length === 0) {
    return out;
  }
  const seen = new Set<string>();
  const objects = jsonObjects(span);
  for (let i = 0; i < objects.length; i++) {
    const entry = objects[i];
    const name = decodeBridgeString(firstString(RE_HASHTAG_NAME, entry)).trim();
    if (name.length === 0) {
      continue;
    }
    const type = firstNumber(RE_TEXT_EXTRA_TYPE, entry, 1);
    if (type !== 1) {
      continue;
    }
    if (!seen.has(name)) {
      seen.add(name);
      out.push(name);
    }
  }
  return out;
}

// Gallery shape is unverified on a real post (no spike sample); the parser
// stays defensive: any "images" array of objects with url_list entries is
// taken, https-upgraded and deduped.
function parseImages(body: string): DouyinImage[] {
  const out: DouyinImage[] = [];
  const span = arraySpan(body, RE_IMAGES_MARKER);
  if (span.length === 0) {
    return out;
  }
  const seen = new Set<string>();
  const objects = jsonObjects(span);
  for (let i = 0; i < objects.length; i++) {
    const entry = objects[i];
    const url = firstUrlInList(entry);
    if (url.length === 0 || seen.has(url)) {
      continue;
    }
    seen.add(url);
    const image = new DouyinImage();
    image.url = url;
    image.width = firstNumber(RE_WIDTH, entry, 0);
    image.height = firstNumber(RE_HEIGHT, entry, 0);
    out.push(image);
    if (out.length >= MAX_IMAGES) {
      break;
    }
  }
  return out;
}

function captionTitle(caption: string): string {
  const trimmed = caption.trim();
  if (trimmed.length === 0) {
    return '';
  }
  const stripped = trimmed.replace(RE_TRAILING_HASHTAGS, '').trim();
  // An all-hashtag caption keeps its full text as the title (design D7).
  const base = stripped.length > 0 ? stripped : trimmed;
  return base.length > Limits.titleChars ? base.substring(0, Limits.titleChars) : base;
}

export function parseDouyinDetail(payload: string): DouyinWork | undefined {
  const statusCode = firstNumber(RE_STATUS_CODE, payload, -1);
  if (statusCode !== 0) {
    return undefined;
  }
  let body = objectSpan(payload, RE_AWEME_MARKER);
  if (body === undefined) {
    const list = arraySpan(payload, RE_ITEM_LIST_MARKER);
    if (list.length > 0) {
      const objects = jsonObjects(list);
      body = objects.length > 0 ? objects[0] : undefined;
    }
  }
  if (body === undefined) {
    return undefined;
  }
  const awemeId = firstString(RE_AWEME_ID, body);
  if (awemeId.length === 0) {
    return undefined;
  }
  const work = new DouyinWork();
  work.awemeId = awemeId;
  work.caption = decodeBridgeString(firstString(RE_DESC, body));
  work.title = captionTitle(work.caption);
  work.mediaType = firstNumber(RE_MEDIA_TYPE, body, -1);
  work.hashtags = parseHashtags(body);
  const durationMs = firstNumber(RE_DURATION, body, 0);
  work.durationSeconds = durationMs > 0 ? Math.round(durationMs / 1000) : 0;
  const videoBody = objectSpan(body, RE_VIDEO_MARKER);
  if (videoBody !== undefined) {
    const coverBody = objectSpan(videoBody, RE_COVER_MARKER);
    let cover = coverBody !== undefined ? firstUrlInList(coverBody) : '';
    if (cover.length === 0) {
      const originBody = objectSpan(videoBody, RE_ORIGIN_COVER_MARKER);
      cover = originBody !== undefined ? firstUrlInList(originBody) : '';
    }
    work.coverUrl = cover;
    if (durationMs <= 0) {
      const videoMs = firstNumber(RE_DURATION, videoBody, 0);
      work.durationSeconds = videoMs > 0 ? Math.round(videoMs / 1000) : 0;
    }
  }
  work.images = parseImages(body);
  // media_type 4 is a video post; without a verified media_type the available
  // data decides, so a hydrated video without images still yields a card.
  work.isVideo = work.mediaType === 4 ||
    (work.images.length === 0 && (work.durationSeconds > 0 || work.coverUrl.length > 0));
  return work;
}

export function douyinNoteDocument(work: DouyinWork, pageUrl: string = ''): ArticleDocument {
  const document = new ArticleDocument();
  // Body keeps the caption verbatim (hashtags included), one paragraph per
  // line (design D7).
  const lines = normalizeNewlines(work.caption).split('\n');
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (line.length > 0) {
      document.blocks.push(ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, line));
    }
  }
  if (work.isVideo) {
    const playPage = pageUrl.length > 0 ? pageUrl :
      `https://www.douyin.com/video/${work.awemeId}`;
    document.blocks.push(ArticleBlock.video(platformKindTag(PlatformKind.DOUYIN),
      playPage, work.awemeId, work.coverUrl, work.title, work.durationSeconds));
    return document;
  }
  for (let i = 0; i < work.images.length && i < MAX_IMAGES; i++) {
    const image = work.images[i];
    document.blocks.push(ArticleBlock.image(image.url, '', image.width, image.height));
  }
  return document;
}

export function douyinExtractionFromDetail(payload: string, pageUrl: string = ''): DouyinExtraction | undefined {
  const work = parseDouyinDetail(payload);
  if (work === undefined) {
    return undefined;
  }
  const article = douyinNoteDocument(work, pageUrl);
  if (article.blocks.length === 0) {
    return undefined;
  }
  const extraction = new DouyinExtraction();
  extraction.title = work.title;
  extraction.tags = work.hashtags;
  extraction.article = article;
  return extraction;
}

// encodeURIComponent bridging makes the payload immune to runJavaScriptExt's
// JSON-escape layer (percent-encoded ASCII only), mirroring
// bilibiliOpusStateScript; the caller only runs decodeURIComponent. The XHR
// slot comes first (PC-form www channel). Mobile-form share pages hydrate
// via SSR instead: the work sits in
// _ROUTER_DATA.loaderData[*].videoInfoRes, whose status_code + item_list
// envelope is exactly what parseDouyinDetail accepts.
export function douyinStateScript(): string {
  return `(function(){try{` +
    `var d=window.__FP_DY_DETAIL||'';` +
    `if(d.length>0){return encodeURIComponent(d);}` +
    `var rd=window._ROUTER_DATA;` +
    `if(rd&&rd.loaderData){for(var k in rd.loaderData){var ld=rd.loaderData[k];` +
    `if(ld&&ld.videoInfoRes){return encodeURIComponent(JSON.stringify(ld.videoInfoRes));}}}` +
    `return '';}catch(e){return '';}})()`;
}
