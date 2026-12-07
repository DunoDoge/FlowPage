import { http } from '@kit.NetworkKit';
import { ArticleBlock, ArticleDocument, normalizeNewlines } from '../../model/Article';
import { MetadataResult } from '../../model/MetadataResult';
import { CLIENT_UA } from '../../common/HttpHeaders';
import { PlatformKind, bilibiliEmbedPlayerUrl, platformKindTag } from '../../common/PlatformLink';

const VIEW_ENDPOINT: string = 'https://api.bilibili.com/x/web-interface/view?bvid=';
const RE_CODE = new RegExp('"code"\\s*:\\s*(-?[0-9]+)');
const RE_TITLE = new RegExp('"title"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_PIC = new RegExp('"pic"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_OWNER = new RegExp('"owner"\\s*:\\s*\\{[^}]*"name"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_DESC = new RegExp('"desc"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_BVID = new RegExp('"bvid"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_DURATION = new RegExp('"duration"\\s*:\\s*(-?[0-9]+)');
const RE_HEX4 = /^[0-9a-fA-F]{4}$/;

// Full JSON string unescape: desc carries \n / \uXXXX and the old
// backslash-quote-only rewrite left literal "\n" in the rendered text.
function unescapeJson(value: string): string {
  if (value.indexOf('\\') < 0) {
    return value;
  }
  let out = '';
  let i = 0;
  while (i < value.length) {
    const ch = value.charAt(i);
    if (ch !== '\\' || i + 1 >= value.length) {
      out = `${out}${ch}`;
      i = i + 1;
      continue;
    }
    const next = value.charAt(i + 1);
    if (next === 'n' || next === 't' || next === 'r' || next === 'b' || next === 'f') {
      out = next === 'n' ? `${out}\n` : next === 't' ? `${out}\t` : next === 'r' ? `${out}\r` :
        next === 'b' ? `${out}\b` : `${out}\f`;
      i = i + 2;
      continue;
    }
    if (next === 'u' && i + 5 < value.length && RE_HEX4.test(value.substring(i + 2, i + 6))) {
      out = `${out}${String.fromCharCode(parseInt(value.substring(i + 2, i + 6), 16))}`;
      i = i + 6;
      continue;
    }
    if (next === '"' || next === '\\' || next === '/') {
      out = `${out}${next}`;
      i = i + 2;
      continue;
    }
    // Unknown escape: keep the backslash and let the next char pass through.
    out = `${out}\\`;
    i = i + 1;
  }
  return out;
}

function firstMatch(regex: RegExp, text: string): string {
  const match = regex.exec(text);
  return match !== null ? unescapeJson(match[1]) : '';
}

// Pure payload parser kept free of the network call so the field contract
// stays unit-testable. A successful view payload yields the row metadata plus
// a single video block: the endpoint carries no article body, the video card
// is the body. `cid` has no sink in the block model and is not parsed.
export function parseBilibiliViewPayload(body: string): MetadataResult {
  const result = new MetadataResult();
  if (body.length === 0) {
    return result;
  }
  const code = firstMatch(RE_CODE, body);
  if (code !== '0') {
    return result;
  }
  result.title = firstMatch(RE_TITLE, body);
  result.description = firstMatch(RE_DESC, body);
  result.siteName = firstMatch(RE_OWNER, body);
  const pic = firstMatch(RE_PIC, body);
  result.coverUrl = pic.startsWith('http://') ? `https://${pic.substring(7)}` : pic;
  result.success = result.title.length > 0;
  if (!result.success) {
    return result;
  }
  const bvid = firstMatch(RE_BVID, body);
  if (bvid.length > 0) {
    const duration = parseInt(firstMatch(RE_DURATION, body), 10);
    result.article = ArticleDocument.of([ArticleBlock.video(platformKindTag(PlatformKind.BILIBILI),
      bilibiliEmbedPlayerUrl(bvid, 1), bvid, result.coverUrl, result.title,
      isNaN(duration) || duration < 0 ? 0 : duration, normalizeNewlines(result.description).trim())]);
  }
  return result;
}

// B站 public view endpoint: one request returns title/owner/cover/description,
// which is cheaper and steadier than scraping the page's OG tags. Field order in
// the payload is stable, so targeted extraction avoids a JSON type boundary that
// ArkTS cannot express without dynamic access. Any failure returns success=false
// and the caller falls back to MetadataService.
export class BilibiliMetadata {
  static async fetch(bvid: string): Promise<MetadataResult> {
    if (bvid.length === 0) {
      return new MetadataResult();
    }
    const request = http.createHttp();
    try {
      const headers: Record<string, string> = {
        'Accept': 'application/json',
        'User-Agent': CLIENT_UA
      };
      const options: http.HttpRequestOptions = {
        method: http.RequestMethod.GET,
        header: headers,
        connectTimeout: 5000,
        readTimeout: 5000,
        expectDataType: http.HttpDataType.STRING,
        usingCache: false
      };
      const response = await request.request(`${VIEW_ENDPOINT}${encodeURIComponent(bvid)}`, options);
      if (response.responseCode < 200 || response.responseCode >= 400) {
        return new MetadataResult();
      }
      if (typeof response.result !== 'string') {
        return new MetadataResult();
      }
      return parseBilibiliViewPayload(response.result);
    } catch (error) {
      return new MetadataResult();
    } finally {
      request.destroy();
    }
  }
}
