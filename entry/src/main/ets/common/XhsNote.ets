import { ArticleBlock, ArticleBlockType, ArticleDocument } from '../model/Article';
import { MetadataResult } from '../model/MetadataResult';
import { detectPlatform, platformKindTag, PlatformKind } from './PlatformLink';

const MAX_IMAGES: number = 100;
const NOTE_MARKER = new RegExp('"data"\\s*:\\s*\\{"noteData"\\s*:\\s*\\{', 'g');
const RE_NOTE_ID = new RegExp('"noteId"\\s*:\\s*"([^"]*)"');
const RE_TITLE = new RegExp('"title"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_DESC = new RegExp('"desc"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_IMAGE_LIST = new RegExp('"imageList"\\s*:\\s*\\[');
const RE_IMAGE = new RegExp(
  '"height"\\s*:\\s*([0-9]+)\\s*,\\s*"width"\\s*:\\s*([0-9]+)\\s*,\\s*"url"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"',
  'g'
);
const RE_TOP_URL = new RegExp('"url"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"\\s*,\\s*"traceId"');
const RE_ANY_URL = new RegExp('"url"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"', 'g');
const RE_TOPIC_TOKEN = new RegExp('#[^#\\s\\[\\]]+\\[话题\\]#', 'g');
const RE_TOPIC_MARKER = new RegExp('\\[话题\\]#', 'g');
// noteData marks video notes with a type field; image notes carry no video.
const RE_VIDEO_NOTE = new RegExp('"type"\\s*:\\s*"video"');

export class XhsNoteData {
  title: string = '';
  desc: string = '';
  noteId: string = '';
  images: string[] = [];
  video: boolean = false;
}

export class XhsExtraction {
  title: string = '';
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

function hexValue(input: string, start: number): number {
  if (start + 4 > input.length) {
    return -1;
  }
  for (let i = 0; i < 4; i++) {
    const ch = input.charAt(start + i);
    const isDigit = ch >= '0' && ch <= '9';
    const isLower = ch >= 'a' && ch <= 'f';
    const isUpper = ch >= 'A' && ch <= 'F';
    if (!isDigit && !isLower && !isUpper) {
      return -1;
    }
  }
  const code = parseInt(input.substring(start, start + 4), 16);
  return isNaN(code) ? -1 : code;
}

function unescapeJson(value: string): string {
  if (value.indexOf('\\') < 0) {
    return value;
  }
  let plain = '';
  let index = 0;
  while (index < value.length) {
    const ch = value.charAt(index);
    if (ch !== '\\' || index + 1 >= value.length) {
      plain = `${plain}${ch}`;
      index = index + 1;
      continue;
    }
    const next = value.charAt(index + 1);
    if (next === 'n') {
      plain = `${plain}\n`;
      index = index + 2;
      continue;
    }
    if (next === 'r') {
      plain = `${plain}\r`;
      index = index + 2;
      continue;
    }
    if (next === 't') {
      plain = `${plain}\t`;
      index = index + 2;
      continue;
    }
    if (next === '"' || next === '\\' || next === '/' || next === '\'') {
      plain = `${plain}${next}`;
      index = index + 2;
      continue;
    }
    if (next === 'u') {
      const code = hexValue(value, index + 2);
      if (code >= 0) {
        plain = `${plain}${String.fromCharCode(code)}`;
        index = index + 6;
        continue;
      }
    }
    plain = `${plain}${ch}`;
    index = index + 1;
  }
  return plain;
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

function addImage(out: string[], seen: Set<string>, raw: string): void {
  const url = normalizeImageUrl(raw);
  if (url.length === 0 || seen.has(url)) {
    return;
  }
  seen.add(url);
  out.push(url);
}

function imageObjects(list: string): string[] {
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

function firstImageUrl(objectText: string): string {
  RE_TOP_URL.lastIndex = 0;
  const top = RE_TOP_URL.exec(objectText);
  if (top !== null) {
    return unescapeJson(top[1]);
  }
  RE_IMAGE.lastIndex = 0;
  const sized = RE_IMAGE.exec(objectText);
  if (sized !== null) {
    return unescapeJson(sized[3]);
  }
  RE_ANY_URL.lastIndex = 0;
  let match = RE_ANY_URL.exec(objectText);
  while (match !== null) {
    return unescapeJson(match[1]);
  }
  return '';
}

function parseImages(noteBody: string): string[] {
  RE_IMAGE_LIST.lastIndex = 0;
  const listMarker = RE_IMAGE_LIST.exec(noteBody);
  if (listMarker === null) {
    return [];
  }
  const start = listMarker.index + listMarker[0].length;
  const end = findJsonEnd(noteBody, start, '[', ']');
  const list = end >= 0 ? noteBody.substring(start, end) : noteBody.substring(start);
  const objects = imageObjects(list);
  const out: string[] = [];
  const seen = new Set<string>();
  for (let i = 0; i < objects.length; i++) {
    addImage(out, seen, firstImageUrl(objects[i]));
    if (out.length >= MAX_IMAGES) {
      break;
    }
  }
  return out;
}

function isTopicOnlyLine(line: string): boolean {
  if (line.indexOf('[话题]#') < 0) {
    return false;
  }
  RE_TOPIC_TOKEN.lastIndex = 0;
  const rest = line.replace(RE_TOPIC_TOKEN, '').trim();
  return rest.length === 0;
}

function stripTopicMarkers(line: string): string {
  RE_TOPIC_MARKER.lastIndex = 0;
  return line.replace(RE_TOPIC_MARKER, '');
}

function stripLeadingTitle(text: string, title: string): string {
  const cleanTitle = title.trim();
  if (cleanTitle.length === 0) {
    return text;
  }
  let current = text.trim();
  if (current === cleanTitle) {
    return '';
  }
  if (!current.startsWith(cleanTitle)) {
    return current;
  }
  const next = current.charAt(cleanTitle.length);
  if (next === '\n' || next === '\r' || next === ' ' || next === '\t') {
    return current.substring(cleanTitle.length).trim();
  }
  if (next === ':' || next === '：' || next === '-' || next === '—' ||
    next === '|' || next === '·') {
    return current.substring(cleanTitle.length + 1).trim();
  }
  return current;
}

function cleanDesc(desc: string, title: string): string {
  if (desc.length === 0) {
    return '';
  }
  const normalized = desc.split('\r\n').join('\n').split('\r').join('\n');
  const lines = normalized.split('\n');
  const kept: string[] = [];
  let lastBlank = false;
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (line.length === 0) {
      if (kept.length > 0 && !lastBlank) {
        kept.push('');
        lastBlank = true;
      }
      continue;
    }
    if (isTopicOnlyLine(line)) {
      continue;
    }
    const cleaned = stripTopicMarkers(line).trim();
    if (cleaned.length === 0) {
      continue;
    }
    kept.push(cleaned);
    lastBlank = false;
  }
  while (kept.length > 0 && kept[kept.length - 1] === '') {
    kept.pop();
  }
  return stripLeadingTitle(kept.join('\n').trim(), title);
}

export function parseXhsNote(html: string, expectedNoteId: string): XhsNoteData | undefined {
  const expected = expectedNoteId.trim().toLowerCase();
  NOTE_MARKER.lastIndex = 0;
  let marker = NOTE_MARKER.exec(html);
  while (marker !== null) {
    const start = marker.index + marker[0].length;
    const end = findJsonEnd(html, start, '{', '}');
    if (end >= 0) {
      const noteBody = html.substring(start, end);
      const noteId = firstString(RE_NOTE_ID, noteBody).trim().toLowerCase();
      if (noteId.length > 0 && (expected.length === 0 || noteId === expected)) {
        const note = new XhsNoteData();
        note.noteId = noteId;
        note.title = unescapeJson(firstString(RE_TITLE, noteBody)).trim();
        note.desc = unescapeJson(firstString(RE_DESC, noteBody));
        note.images = parseImages(noteBody);
        note.video = RE_VIDEO_NOTE.test(noteBody);
        return note;
      }
      NOTE_MARKER.lastIndex = end + 1;
    } else {
      NOTE_MARKER.lastIndex = marker.index + marker[0].length;
    }
    marker = NOTE_MARKER.exec(html);
  }
  return undefined;
}

export function xhsNoteDocument(note: XhsNoteData, pageUrl: string = ''): ArticleDocument {
  const document = ArticleDocument.fromPlainText(cleanDesc(note.desc, note.title));
  if (note.video) {
    // A video note's imageList holds cover frames only; the playable content
    // is the note itself. One video card, no image blocks. Prefer the source
    // URL as the play page: it carries the xsec_token access parameter, and
    // the token-less rebuilt explore URL degrades to the login wall
    // (appUriOf derives the native uri from either form).
    const playPage = pageUrl.length > 0 ? pageUrl :
      `https://www.xiaohongshu.com/explore/${note.noteId}`;
    document.blocks.push(ArticleBlock.video(platformKindTag(PlatformKind.XIAOHONGSHU),
      playPage, note.noteId,
      note.images.length > 0 ? note.images[0] : '', note.title, 0));
    return document;
  }
  for (let i = 0; i < note.images.length && i < MAX_IMAGES; i++) {
    document.blocks.push(ArticleBlock.image(note.images[i], '', 0, 0));
  }
  return document;
}

export function xhsExtractionFromHtml(html: string, noteId: string): XhsExtraction | undefined {
  const note = parseXhsNote(html, noteId);
  if (note === undefined) {
    return undefined;
  }
  const article = xhsNoteDocument(note);
  if (article.blocks.length === 0) {
    return undefined;
  }
  const extraction = new XhsExtraction();
  extraction.title = note.title;
  extraction.article = article;
  return extraction;
}

export function applyXhsNote(note: XhsNoteData | undefined, result: MetadataResult,
  includeSnapshot: boolean): boolean {
  if (note === undefined) {
    result.title = '';
    result.description = '';
    result.coverUrl = '';
    result.success = false;
    return false;
  }
  const article = xhsNoteDocument(note);
  result.title = note.title;
  result.description = article.plainText();
  if (note.images.length > 0) {
    result.coverUrl = note.images[0];
  }
  if (includeSnapshot) {
    result.article = article;
  }
  result.success = true;
  return true;
}

function firstImageOf(document: ArticleDocument): string {
  for (let i = 0; i < document.blocks.length; i++) {
    const block = document.blocks[i];
    if (block.type === ArticleBlockType.IMAGE && block.imageUrl.length > 0) {
      return block.imageUrl;
    }
  }
  return '';
}

export function applyXhsExtraction(extraction: XhsExtraction | undefined, result: MetadataResult,
  includeSnapshot: boolean): boolean {
  if (extraction === undefined) {
    result.title = '';
    result.description = '';
    result.coverUrl = '';
    result.success = false;
    return false;
  }
  result.title = extraction.title;
  result.description = extraction.article.plainText();
  const cover = firstImageOf(extraction.article);
  if (cover.length > 0) {
    result.coverUrl = cover;
  }
  if (includeSnapshot) {
    result.article = extraction.article;
  }
  result.success = true;
  return true;
}

export function canReplaceMetadataTitle(url: string, currentTitle: string, fallback: string): boolean {
  if (detectPlatform(url) === PlatformKind.XIAOHONGSHU) {
    return isGenericXhsTitle(currentTitle, fallback);
  }
  return currentTitle.length === 0 || currentTitle === fallback;
}

export function isGenericXhsTitle(title: string, fallback: string): boolean {
  const text = title.trim();
  return text.length === 0 || text === fallback || text === '小红书' ||
    text === '- 小红书' || text === ' - 小红书' || text === '小红书 - 小红书';
}
