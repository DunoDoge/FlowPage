// Bilibili opus/dynamic body lives in the SSR `__INITIAL_STATE__` payload as
// `detail.modules[]`; the CONTENT module carries ordered `paragraphs` whose
// `para_type` separates text (1), pictures (2) and link cards (6, the
// "related game" card the user does not want). DOM chrome such as the album
// toolbar (收起/查看大图/向左旋转/向右旋转) is not part of this data at all.
import { ArticleBlock, ArticleBlockType, ArticleDocument, normalizeNewlines } from '../model/Article';
import { MetadataResult } from '../model/MetadataResult';
import { PlatformKind, bilibiliEmbedPlayerUrl, platformKindTag } from './PlatformLink';
import { decodeBridgeString } from './WebBridge';

const MAX_IMAGES: number = 100;
const CONTENT_MARKER: string = '"module_type":"MODULE_TYPE_CONTENT"';
const PARAGRAPHS_MARKER: string = '"paragraphs":[';
const TITLE_MARKER: string = '"module_type":"MODULE_TYPE_TITLE"';
const VIDEO_MARKER: string = '"module_type":"MODULE_TYPE_VIDEO"';
const BLANK_BREAK: RegExp = new RegExp('\\n{2,}');

export class BilibiliOpusExtraction {
  title: string = '';
  article: ArticleDocument = new ArticleDocument();
}

class OpusAccumulator {
  blocks: ArticleBlock[] = [];
  seenImages: Set<string> = new Set<string>();
  seenVideos: Set<string> = new Set<string>();
  imageCount: number = 0;
  title: string = '';
}

function isSpace(ch: string): boolean {
  return ch === ' ' || ch === '\t' || ch === '\n' || ch === '\r';
}

// start points at the character right after an opening bracket; returns the
// index of its matching close. String contents and escapes are skipped so a
// brace inside a caption cannot unbalance the scan.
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

// Index of the value token after `"key":`, or -1 when the key is absent.
function valueStartAfterKey(source: string, key: string, from: number): number {
  const marker = `"${key}"`;
  const keyIndex = source.indexOf(marker, from);
  if (keyIndex < 0) {
    return -1;
  }
  let i = keyIndex + marker.length;
  while (i < source.length && isSpace(source.charAt(i))) {
    i = i + 1;
  }
  if (i >= source.length || source.charAt(i) !== ':') {
    return -1;
  }
  i = i + 1;
  while (i < source.length && isSpace(source.charAt(i))) {
    i = i + 1;
  }
  return i < source.length ? i : -1;
}

function objectAfterKey(source: string, key: string, from: number): string {
  const start = valueStartAfterKey(source, key, from);
  if (start < 0 || source.charAt(start) !== '{') {
    return '';
  }
  const end = findJsonEnd(source, start + 1, '{', '}');
  return end < 0 ? '' : source.substring(start, end + 1);
}

function arrayAfterKey(source: string, key: string, from: number): string {
  const start = valueStartAfterKey(source, key, from);
  if (start < 0 || source.charAt(start) !== '[') {
    return '';
  }
  const end = findJsonEnd(source, start + 1, '[', ']');
  return end < 0 ? '' : source.substring(start, end + 1);
}

// Raw (still escaped) string value of a key, keeping `\n`/`\uXXXX` sequences
// for unescapeJson to consume exactly once.
function rawStringAfterKey(source: string, key: string, from: number): string {
  const start = valueStartAfterKey(source, key, from);
  if (start < 0 || source.charAt(start) !== '"') {
    return '';
  }
  let out = '';
  let escaped = false;
  let i = start + 1;
  while (i < source.length) {
    const ch = source.charAt(i);
    if (escaped) {
      out = `${out}\\${ch}`;
      escaped = false;
      i = i + 1;
      continue;
    }
    if (ch === '\\') {
      escaped = true;
      i = i + 1;
      continue;
    }
    if (ch === '"') {
      return out;
    }
    out = `${out}${ch}`;
    i = i + 1;
  }
  return '';
}

function stringField(source: string, key: string, from: number): string {
  return decodeBridgeString(rawStringAfterKey(source, key, from));
}

function intField(source: string, key: string, from: number): number {
  const start = valueStartAfterKey(source, key, from);
  if (start < 0) {
    return 0;
  }
  let text = '';
  let i = start;
  while (i < source.length) {
    const ch = source.charAt(i);
    if (ch < '0' || ch > '9') {
      break;
    }
    text = `${text}${ch}`;
    i = i + 1;
  }
  if (text.length === 0) {
    return 0;
  }
  const value = parseInt(text, 10);
  return isNaN(value) ? 0 : value;
}

// Splits an array body (`[...]`) into its top-level object literals.
function arrayObjects(listText: string): string[] {
  const out: string[] = [];
  let depth = 0;
  let inString = false;
  let escaped = false;
  let start = -1;
  for (let i = 0; i < listText.length; i++) {
    const ch = listText.charAt(i);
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
        out.push(listText.substring(start, i + 1));
        start = -1;
      }
    }
  }
  return out;
}

// A text node is either a rich node (topic/mention, text under `rich.text`)
// or a plain word node (body text under `word.words`). Unknown nodes add
// nothing rather than inventing text.
function nodeText(node: string): string {
  const rich = objectAfterKey(node, 'rich', 0);
  if (rich.length > 0) {
    return stringField(rich, 'text', 0);
  }
  const word = objectAfterKey(node, 'word', 0);
  if (word.length > 0) {
    return stringField(word, 'words', 0);
  }
  return '';
}

function textParagraph(paragraph: string): string {
  const nodesText = arrayAfterKey(paragraph, 'nodes', 0);
  if (nodesText.length === 0) {
    return '';
  }
  const nodes = arrayObjects(nodesText);
  let out = '';
  for (let i = 0; i < nodes.length; i++) {
    out = `${out}${nodeText(nodes[i])}`;
  }
  return out;
}

// A blank line starts a new paragraph; a single newline stays inside the
// current block so soft line breaks survive (ReaderView renders `\n`).
function paragraphBlocks(text: string): string[] {
  const normalized = normalizeNewlines(text);
  const parts = normalized.split(BLANK_BREAK);
  const out: string[] = [];
  for (let i = 0; i < parts.length; i++) {
    const part = parts[i].trim();
    if (part.length > 0) {
      out.push(part);
    }
  }
  return out;
}

function normalizeImageUrl(raw: string): string {
  const url = raw.trim();
  if (url.length === 0) {
    return '';
  }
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

function addImage(acc: OpusAccumulator, objectText: string): void {
  if (acc.imageCount >= MAX_IMAGES) {
    return;
  }
  const url = normalizeImageUrl(stringField(objectText, 'url', 0));
  if (url.length === 0 || acc.seenImages.has(url)) {
    return;
  }
  acc.seenImages.add(url);
  acc.imageCount = acc.imageCount + 1;
  const width = intField(objectText, 'width', 0);
  const height = intField(objectText, 'height', 0);
  acc.blocks.push(ArticleBlock.image(url, '', width, height));
}

function imageObjects(paragraph: string): string[] {
  const pic = objectAfterKey(paragraph, 'pic', 0);
  if (pic.length === 0) {
    return [];
  }
  const pics = arrayAfterKey(pic, 'pics', 0);
  if (pics.length === 0) {
    return [];
  }
  return arrayObjects(pics);
}

function appendParagraph(paragraph: string, acc: OpusAccumulator): void {
  const paraType = intField(paragraph, 'para_type', 0);
  if (paraType === 1) {
    const blocks = paragraphBlocks(textParagraph(paragraph));
    for (let i = 0; i < blocks.length; i++) {
      acc.blocks.push(ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, blocks[i]));
    }
    return;
  }
  if (paraType === 2) {
    const pics = imageObjects(paragraph);
    for (let i = 0; i < pics.length; i++) {
      addImage(acc, pics[i]);
    }
  }
  // para_type 6 is the link card (related game); anything unknown is skipped.
}

function appendContent(scope: string, acc: OpusAccumulator): boolean {
  let cursor = 0;
  let found = false;
  while (true) {
    const contentIndex = scope.indexOf(CONTENT_MARKER, cursor);
    if (contentIndex < 0) {
      break;
    }
    const paragraphsIndex = scope.indexOf(PARAGRAPHS_MARKER, contentIndex);
    if (paragraphsIndex < 0) {
      break;
    }
    const arrayStart = paragraphsIndex + PARAGRAPHS_MARKER.length;
    const arrayEnd = findJsonEnd(scope, arrayStart, '[', ']');
    if (arrayEnd < 0) {
      break;
    }
    const arrayText = scope.substring(paragraphsIndex + PARAGRAPHS_MARKER.length - 1, arrayEnd + 1);
    const paragraphs = arrayObjects(arrayText);
    for (let i = 0; i < paragraphs.length; i++) {
      appendParagraph(paragraphs[i], acc);
    }
    found = true;
    cursor = arrayEnd + 1;
  }
  return found;
}

function appendTitle(scope: string, acc: OpusAccumulator): void {
  const titleIndex = scope.indexOf(TITLE_MARKER, 0);
  if (titleIndex < 0) {
    return;
  }
  const module = objectAfterKey(scope, 'module_title', titleIndex);
  if (module.length === 0) {
    return;
  }
  const text = stringField(module, 'text', 0).trim();
  if (text.length > 0) {
    acc.title = text;
  }
}

// MODULE_TYPE_VIDEO references the archived video; the current opus shape
// nests the archive object inside module_content, the legacy dynamic shape
// keeps the fields flat. Whichever carries a bvid/aid wins.
function appendVideo(scope: string, acc: OpusAccumulator): boolean {
  let cursor = 0;
  let found = false;
  while (true) {
    const markerIndex = scope.indexOf(VIDEO_MARKER, cursor);
    if (markerIndex < 0) {
      break;
    }
    const moduleContent = objectAfterKey(scope, 'module_content', markerIndex);
    if (moduleContent.length > 0) {
      const archive = objectAfterKey(moduleContent, 'archive', 0);
      const source = archive.length > 0 ? archive : moduleContent;
      const bvid = stringField(source, 'bvid', 0);
      const aid = intField(source, 'aid', 0);
      const vid = bvid.length > 0 ? bvid : (aid > 0 ? `av${aid}` : '');
      if (vid.length > 0 && !acc.seenVideos.has(vid)) {
        acc.seenVideos.add(vid);
        acc.blocks.push(ArticleBlock.video(platformKindTag(PlatformKind.BILIBILI),
          bilibiliEmbedPlayerUrl(vid, 1), vid,
          normalizeImageUrl(stringField(source, 'cover', 0)),
          stringField(source, 'title', 0),
          intField(source, 'duration', 0),
          stringField(source, 'desc', 0).trim()));
        found = true;
      }
    }
    cursor = markerIndex + VIDEO_MARKER.length;
  }
  return found;
}

function parseScope(scope: string): BilibiliOpusExtraction | undefined {
  const acc = new OpusAccumulator();
  // Feed order: the video card precedes the text paragraphs.
  const videoFound = appendVideo(scope, acc);
  const contentFound = appendContent(scope, acc);
  appendTitle(scope, acc);
  if ((!contentFound && !videoFound) || acc.blocks.length === 0) {
    return undefined;
  }
  const extraction = new BilibiliOpusExtraction();
  extraction.title = acc.title;
  extraction.article = ArticleDocument.of(acc.blocks);
  return extraction;
}

// www.opus state roots detail at `detail`; the m page nests it at `opus.detail`.
// Extracts the detail object so the caller can parse one shape. A payload that
// is already the detail object is returned as-is.
export function opusDetailJsonOf(stateJson: string): string {
  const detail = objectAfterKey(stateJson, 'detail', 0);
  if (detail.length > 0) {
    return detail;
  }
  if (stateJson.indexOf('"modules"') >= 0 && stateJson.indexOf('"id_str"') >= 0) {
    return stateJson;
  }
  return '';
}

export function parseBilibiliOpus(raw: string): BilibiliOpusExtraction | undefined {
  if (raw.length === 0) {
    return undefined;
  }
  const detail = opusDetailJsonOf(raw);
  if (detail.length > 0) {
    const fromDetail = parseScope(detail);
    if (fromDetail !== undefined) {
      return fromDetail;
    }
  }
  return parseScope(raw);
}

// Visible-session probe: read the detail object from the live global (the SSR
// script removes itself from the DOM after running) and URI-encode it so the
// ArkWeb bridge cannot double-escape quotes or newlines.
export function bilibiliOpusStateScript(): string {
  return `(function(){try{var s=window.__INITIAL_STATE__||{};` +
    `var d=s.detail||(s.opus&&s.opus.detail)||null;` +
    `return d?encodeURIComponent(JSON.stringify(d)):'';}catch(e){return '';}})()`;
}

// Pure result filler shared by the raw-HTTP path; mirrors applyXhsExtraction so
// the branch stays unit-testable without a DB or network.
export function applyBilibiliOpusExtraction(extraction: BilibiliOpusExtraction | undefined,
  result: MetadataResult, includeSnapshot: boolean): boolean {
  if (extraction === undefined || extraction.article.blocks.length === 0) {
    result.success = false;
    return false;
  }
  if (includeSnapshot) {
    result.article = extraction.article;
  }
  if (result.description.length === 0) {
    result.description = extraction.article.plainText().substring(0, 160);
  }
  result.success = true;
  return true;
}

export function shouldWriteBilibiliOpusSnapshot(isOpus: boolean, autoSnapshot: boolean,
  hasArticle: boolean): boolean {
  return isOpus && autoSnapshot && hasArticle;
}
