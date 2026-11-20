import { http } from '@kit.NetworkKit';
import { MetadataResult } from '../../model/MetadataResult';
import { CLIENT_UA } from '../../common/HttpHeaders';

const VIEW_ENDPOINT: string = 'https://api.bilibili.com/x/web-interface/view?bvid=';
const RE_CODE = new RegExp('"code"\\s*:\\s*(-?[0-9]+)');
const RE_TITLE = new RegExp('"title"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_PIC = new RegExp('"pic"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_OWNER = new RegExp('"owner"\\s*:\\s*\\{[^}]*"name"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_DESC = new RegExp('"desc"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)"');
const RE_ESCAPE = new RegExp('\\\\(["\\\\/])', 'g');

// B站 public view endpoint: one request returns title/owner/cover/description,
// which is cheaper and steadier than scraping the page's OG tags. Field order in
// the payload is stable, so targeted extraction avoids a JSON type boundary that
// ArkTS cannot express without dynamic access. Any failure returns success=false
// and the caller falls back to MetadataService.
export class BilibiliMetadata {
  private static unescapeJson(value: string): string {
    return value.replace(RE_ESCAPE, '$1');
  }

  private static first(regex: RegExp, text: string): string {
    const match = regex.exec(text);
    return match !== null ? BilibiliMetadata.unescapeJson(match[1]) : '';
  }

  static async fetch(bvid: string): Promise<MetadataResult> {
    const result = new MetadataResult();
    if (bvid.length === 0) {
      return result;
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
        return result;
      }
      if (typeof response.result !== 'string') {
        return result;
      }
      const body: string = response.result;
      const code = BilibiliMetadata.first(RE_CODE, body);
      if (code !== '0') {
        return result;
      }
      result.title = BilibiliMetadata.first(RE_TITLE, body);
      result.description = BilibiliMetadata.first(RE_DESC, body);
      result.siteName = BilibiliMetadata.first(RE_OWNER, body);
      const pic = BilibiliMetadata.first(RE_PIC, body);
      result.coverUrl = pic.startsWith('http://') ? `https://${pic.substring(7)}` : pic;
      result.success = result.title.length > 0;
      return result;
    } catch (error) {
      return result;
    } finally {
      request.destroy();
    }
  }
}