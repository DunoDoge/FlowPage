import { http } from '@kit.NetworkKit';
import { fileIo as fs } from '@kit.CoreFileKit';
import { common } from '@kit.AbilityKit';
import { image } from '@kit.ImageKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { BROWSER_UA, CLIENT_UA } from '../../common/HttpHeaders';
import { platformFailure } from '../../common/PlatformError';
import { detectPlatform, PlatformKind } from '../../common/PlatformLink';
import { SnapshotStore } from './SnapshotStore';

const MAX_CONCURRENT: number = 3;
const CONNECT_TIMEOUT_MS: number = 10000;
const READ_TIMEOUT_MS: number = 20000;
const MAX_IMAGE_BYTES: number = 8 * 1024 * 1024;
const MAX_ATTEMPTS: number = 9;

class ImageRequest {
  context: common.Context | undefined = undefined;
  bookmarkId: string = '';
  articleUrl: string = '';
  url: string = '';
  onDone: (path: string) => void = () => {};
  onFail: () => void = () => {};

  static of(context: common.Context, bookmarkId: string, articleUrl: string, url: string,
    onDone: (path: string) => void, onFail: () => void): ImageRequest {
    const request = new ImageRequest();
    request.context = context;
    request.bookmarkId = bookmarkId;
    request.articleUrl = articleUrl;
    request.url = url;
    request.onDone = onDone;
    request.onFail = onFail;
    return request;
  }
}

// Body images are downloaded lazily from the reader and kept as plain files
// under the bookmark's snapshot directory, so re-opening an article stays
// offline-readable and the directory dies with the snapshot.
export class ReaderImageCache {
  // Transient reading pages have no bookmark; they share one image directory
  // instead of leaking a random UUID directory per page (design D6).
  static readonly TEMP_OWNER: string = 'temp';
  private static active: number = 0;
  private static queue: ImageRequest[] = [];
  private static inFlight: Map<string, ImageRequest[]> = new Map<string, ImageRequest[]>();
  // Failed URLs stay memoized so remounted/duplicated blocks do not hammer the
  // same dead address; an explicit user retry passes force=true.
  private static failed: Set<string> = new Set<string>();

  // Synchronous stable key: the reader needs the local path during layout,
  // before any download starts, so an async digest (cryptoFramework) is unusable.
  static fileKeyOf(url: string): string {
    let first = 0x811c9dc5;
    let second = 0xcbf29ce4;
    for (let i = 0; i < url.length; i++) {
      const code = url.charCodeAt(i);
      first = Math.imul(first ^ code, 0x01000193);
      second = Math.imul(second ^ (code + 0x9e37), 0x01000193);
    }
    return (first >>> 0).toString(16).padStart(8, '0') + (second >>> 0).toString(16).padStart(8, '0');
  }

  static extensionOf(url: string): string {
    const lower = url.toLowerCase();
    const fmtStart = lower.indexOf('wx_fmt=');
    if (fmtStart >= 0) {
      const fmtEnd = lower.indexOf('&', fmtStart);
      const fmt = fmtEnd > 0 ? lower.substring(fmtStart + 7, fmtEnd) : lower.substring(fmtStart + 7);
      const mapped = ReaderImageCache.mapImageFormat(fmt);
      if (mapped.length > 0) {
        return mapped;
      }
    }
    const query = lower.indexOf('?');
    const path = query >= 0 ? lower.substring(0, query) : lower;
    const dot = path.lastIndexOf('.');
    if (dot >= 0) {
      const ext = ReaderImageCache.mapImageFormat(path.substring(dot + 1));
      if (ext.length > 0) {
        return ext;
      }
    }
    return 'jpg';
  }

  private static mapImageFormat(format: string): string {
    if (format === 'jpeg' || format === 'jpg') {
      return 'jpg';
    }
    if (format === 'png' || format === 'gif' || format === 'webp' || format === 'bmp') {
      return format;
    }
    return '';
  }

  static localPath(context: common.Context, bookmarkId: string, url: string): string {
    const dir = SnapshotStore.imagesDirFor(context, bookmarkId);
    return `${dir}/${ReaderImageCache.fileKeyOf(url)}.${ReaderImageCache.extensionOf(url)}`;
  }

  static cachedPath(context: common.Context, bookmarkId: string, url: string): string {
    const path = ReaderImageCache.localPath(context, bookmarkId, url);
    try {
      return fs.accessSync(path) ? path : '';
    } catch (error) {
      return '';
    }
  }

  static fileUri(path: string): string {
    return path.length > 0 ? `file://${path}` : '';
  }

  static naturalRatio(path: string): number {
    try {
      const source = image.createImageSource(path);
      const info = source.getImageInfoSync();
      source.release();
      if (info.size.width > 0 && info.size.height > 0) {
        return info.size.width / info.size.height;
      }
    } catch (error) {
      return 0;
    }
    return 0;
  }

  static request(context: common.Context, bookmarkId: string, articleUrl: string, url: string,
    onDone: (path: string) => void, onFail: () => void, force: boolean = false): void {
    const cached = ReaderImageCache.cachedPath(context, bookmarkId, url);
    if (cached.length > 0) {
      onDone(cached);
      return;
    }
    const key = `${bookmarkId}|${ReaderImageCache.fileKeyOf(url)}`;
    if (!force && ReaderImageCache.failed.has(key)) {
      onFail();
      return;
    }
    ReaderImageCache.failed.delete(key);
    const waiting = ReaderImageCache.inFlight.get(key);
    if (waiting !== undefined) {
      waiting.push(ImageRequest.of(context, bookmarkId, articleUrl, url, onDone, onFail));
      return;
    }
    ReaderImageCache.inFlight.set(key, [
      ImageRequest.of(context, bookmarkId, articleUrl, url, onDone, onFail)
    ]);
    ReaderImageCache.queue.push(ImageRequest.of(context, bookmarkId, articleUrl, url, onDone, onFail));
    ReaderImageCache.pump();
  }

  private static pump(): void {
    while (ReaderImageCache.active < MAX_CONCURRENT && ReaderImageCache.queue.length > 0) {
      const next = ReaderImageCache.queue.shift();
      if (next === undefined) {
        return;
      }
      ReaderImageCache.active = ReaderImageCache.active + 1;
      ReaderImageCache.download(next).then((): void => {
        ReaderImageCache.active = ReaderImageCache.active - 1;
        ReaderImageCache.pump();
      }).catch((): void => {
        ReaderImageCache.active = ReaderImageCache.active - 1;
        ReaderImageCache.pump();
      });
    }
  }

  private static async download(request: ImageRequest): Promise<void> {
    const key = `${request.bookmarkId}|${ReaderImageCache.fileKeyOf(request.url)}`;
    const waiting = ReaderImageCache.inFlight.get(key);
    const listeners = waiting !== undefined ? waiting : [request];
    let savedPath = '';
    try {
      savedPath = await ReaderImageCache.fetchToDisk(request);
    } catch (error) {
      savedPath = '';
    }
    ReaderImageCache.inFlight.delete(key);
    if (savedPath.length === 0) {
      ReaderImageCache.failed.add(key);
      hilog.warn(0x0000, 'flowpage', 'reader image failed url=%{public}s', request.url);
      for (let i = 0; i < listeners.length; i++) {
        listeners[i].onFail();
      }
      return;
    }
    for (let i = 0; i < listeners.length; i++) {
      listeners[i].onDone(savedPath);
    }
  }

  private static async fetchToDisk(request: ImageRequest): Promise<string> {
    const context = request.context;
    if (context === undefined) {
      return '';
    }
    const client = http.createHttp();
    try {
      const urls = ReaderImageCache.downloadCandidates(request.url);
      const referers = ReaderImageCache.refererCandidates(request.articleUrl);
      let attempts = 0;
      // URLs outermost: a hotlink wall usually keys off the Referer, so try
      // page → origin → none for one URL shape before moving to the next.
      // MAX_ATTEMPTS keeps the worst case bounded and still reaches the empty
      // Referer for the first few candidate shapes.
      for (let u = 0; u < urls.length; u++) {
        for (let r = 0; r < referers.length; r++) {
          if (attempts >= MAX_ATTEMPTS) {
            return '';
          }
          attempts = attempts + 1;
          const mode = referers[r].length === 0 ? 'none'
            : (referers[r] === request.articleUrl ? 'page' : 'origin');
          hilog.info(0x0000, 'flowpage',
            'reader image attempt start n=%{public}d mode=%{public}s cookie=0 url=%{public}s',
            attempts, mode, urls[u]);
          // One candidate throwing (plain-http refused, DNS, TLS) must not
          // abort the remaining fallbacks; the next candidate usually fixes it.
          let bytes: Uint8Array | undefined = undefined;
          try {
            bytes = await ReaderImageCache.fetchAttempt(client, urls[u], referers[r], request.articleUrl);
          } catch (error) {
            const failure = platformFailure(error);
            hilog.info(0x0000, 'flowpage',
              'reader image attempt error code=%{public}d mode=%{public}s url=%{public}s',
              failure.code, mode, urls[u]);
            bytes = undefined;
          }
          if (bytes === undefined) {
            continue;
          }
          SnapshotStore.ensureImagesDir(context, request.bookmarkId);
          const path = ReaderImageCache.localPath(context, request.bookmarkId, request.url);
          const file = fs.openSync(path, fs.OpenMode.READ_WRITE | fs.OpenMode.CREATE | fs.OpenMode.TRUNC);
          fs.writeSync(file.fd, bytes.buffer);
          fs.closeSync(file);
          return path;
        }
      }
      return '';
    } catch (error) {
      return '';
    } finally {
      client.destroy();
    }
  }

  private static async fetchAttempt(client: http.HttpRequest, targetUrl: string, referer: string,
    articleUrl: string): Promise<Uint8Array | undefined> {
    const headers: Record<string, string> = {
      'Accept': 'image/*,*/*;q=0.8',
      'Accept-Language': 'zh-CN,zh;q=0.9',
      'User-Agent': detectPlatform(articleUrl) === PlatformKind.ZHIHU ? CLIENT_UA : BROWSER_UA
    };
    if (referer.length > 0) {
      headers['Referer'] = referer;
    }
    const response = await client.request(targetUrl, {
      method: http.RequestMethod.GET,
      header: headers,
      connectTimeout: CONNECT_TIMEOUT_MS,
      readTimeout: READ_TIMEOUT_MS,
      expectDataType: http.HttpDataType.ARRAY_BUFFER,
      usingCache: false
    });
    if (response.responseCode < 200 || response.responseCode >= 300) {
      hilog.info(0x0000, 'flowpage', 'reader image attempt code=%{public}d url=%{public}s',
        response.responseCode, targetUrl);
      return undefined;
    }
    if (!(response.result instanceof ArrayBuffer)) {
      hilog.info(0x0000, 'flowpage', 'reader image attempt non-buffer url=%{public}s', targetUrl);
      return undefined;
    }
    const bytes = new Uint8Array(response.result);
    hilog.info(0x0000, 'flowpage', 'reader image attempt ok bytes=%{public}d url=%{public}s',
      bytes.length, targetUrl);
    if (bytes.length === 0 || bytes.length > MAX_IMAGE_BYTES) {
      return undefined;
    }
    // Hotlink walls answer 200 with an HTML/JSON body; never cache that as an image.
    if (bytes[0] === 0x3C || bytes[0] === 0x7B) {
      hilog.info(0x0000, 'flowpage', 'reader image attempt html-body url=%{public}s', targetUrl);
      return undefined;
    }
    return bytes;
  }

  // Referer first mirrors the article page; some CDNs only accept the bare
  // origin, and a few reject any foreign Referer at all, so the empty header
  // is the last resort.
  static refererCandidates(articleUrl: string): string[] {
    const list: string[] = [];
    if (articleUrl.length > 0) {
      list.push(articleUrl);
    }
    const origin = ReaderImageCache.originOf(articleUrl);
    if (origin.length > 0 && origin !== articleUrl) {
      ReaderImageCache.addUnique(list, `${origin}/`);
    }
    // The empty Referer is a real candidate, not an absent one: short-link
    // article URLs are rejected by some CDNs (xhscdn answers 403 for the
    // xhslink.cn origin) while the same image loads with no Referer at all.
    ReaderImageCache.addUnique(list, '', true);
    return list;
  }

  // Size-segment fallbacks: not every Weibo upload exposes mw2000; large/orj360
  // are the safer neighbours. Plain-http sources also try their https twin.
  static downloadCandidates(url: string): string[] {
    const bases: string[] = [];
    ReaderImageCache.addUnique(bases, url);
    if (url.indexOf('/mw2000/') > 0) {
      ReaderImageCache.addUnique(bases, url.split('/mw2000/').join('/large/'));
      ReaderImageCache.addUnique(bases, url.split('/mw2000/').join('/orj360/'));
    } else if (url.indexOf('/large/') > 0) {
      ReaderImageCache.addUnique(bases, url.split('/large/').join('/orj360/'));
    }
    const list: string[] = [];
    for (let i = 0; i < bases.length; i++) {
      const base = bases[i];
      if (base.substring(0, 7).toLowerCase() === 'http://') {
        // Cleartext is refused on device; try the https twin first and keep
        // the plain-http form only as a last resort.
        ReaderImageCache.addUnique(list, `https://${base.substring(7)}`);
        ReaderImageCache.addUnique(list, base);
      } else {
        ReaderImageCache.addUnique(list, base);
      }
    }
    return list;
  }

  // allowEmpty lets the Referer fallback carry the empty string, which means
  // "send no Referer header" rather than "no candidate".
  private static addUnique(list: string[], value: string, allowEmpty: boolean = false): void {
    if ((value.length > 0 || allowEmpty) && list.indexOf(value) < 0) {
      list.push(value);
    }
  }

  private static originOf(input: string): string {
    const scheme = input.indexOf('://');
    if (scheme < 0) {
      return '';
    }
    const slash = input.indexOf('/', scheme + 3);
    return slash < 0 ? input : input.substring(0, slash);
  }
}
