import { KeyCode } from '@kit.InputKit';
import { pasteboard } from '@kit.BasicServicesKit';
import { WebNetErrorList, webview } from '@kit.ArkWeb';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { AppState } from '../common/AppState';
import { WebExtractPlanner } from '../common/WebExtractPlanner';
import { BookmarkSource, ReadState } from '../common/Constants';
import { ShareLink, ShareOut } from '../common/ShareOut';
import { domainOf, isSameUrl, normalizeUrl } from '../common/UrlUtil';
import { detectPlatform, isBilibiliOpusUrl, PlatformKind, samePlatformPage, xhsPageIdentity } from '../common/PlatformLink';
import { openExternal, openVideoBlock } from '../common/OpenExternal';
import { decodeWebHtml } from '../common/WebHtmlCodec';
import { platformFailure } from '../common/PlatformError';
import { weiboPostBodyScript, weiboPostDocument } from '../common/WeiboDom';
import { bilibiliOpusStateScript } from '../common/BilibiliOpus';
import { douyinStateScript } from '../common/DouyinNote';
import { documentStartScripts, MAX_WEB_HTML } from '../common/WebDocument';
import { AVOIDANCE_MARGIN_VP, sunkButtonAvoidance } from '../common/WindowChrome';
import { ArticleExtractService } from '../core/service/ArticleExtractService';
import { XhsExtractService } from '../core/service/XhsExtractService';
import { BilibiliOpusExtractService } from '../core/service/BilibiliOpusExtractService';
import { DouyinExtractService } from '../core/service/DouyinExtractService';
import { ArticleCodec } from '../core/service/ArticleCodec';
import { ArticleBlock, ArticleDocument } from '../model/Article';
import { ReaderPageLoader } from '../core/service/ReaderPageLoader';
import { ReaderImageCache } from '../core/service/ReaderImageCache';
import { Bookmark } from '../model/Bookmark';
import { MetadataApplyResult } from '../model/MetadataResult';
import { ReadingEntry, ReadingMode, ReadingSeed } from '../model/ReadingEntry';
import { FlowRepository } from '../repository/FlowRepository';
import { ReaderView } from './ReaderView';

const MAX_STACK: number = 20;

// Body extraction result shared by the manual "阅读" path and the one-tap
// visible-session run; the caller decides between writing/reading and polling.
class WebExtractOutcome {
  ready: boolean = false;
  article: ArticleDocument = new ArticleDocument();
  title: string = '';
  tags: string[] = [];
  sourceLength: number = 0;
  urlMatches: boolean = false;
  url: string = '';
}

@ComponentV2
export struct ReadingShell {
  @Param compact: boolean = false;
  @Event onClose: () => void = () => {};

  @Local appState: AppState = AppState.shared;
  @Local entries: ReadingEntry[] = [];
  @Local index: number = 0;
  @Local mode: number = ReadingMode.READER;
  @Local browserSrc: string = '';
  @Local browserError: string = '';
  @Local browserProgress: number = 0;
  @Local webTitle: string = '';
  @Local webMounted: boolean = false;
  @Local browserActive: boolean = false;
  @Local addressEditing: boolean = false;
  @Local addressDraft: string = '';
  private webController: webview.WebviewController = new webview.WebviewController();
  private pendingUrl: string = '';
  private disposed: boolean = false;
  private compactTimer: number = -1;
  private extracting: boolean = false;
  @Local autoExtracting: boolean = false;
  private autoStartedAt: number = 0;
  private autoDeadlineBase: number = 0;
  private autoPageEnded: boolean = false;
  private autoPollTimer: number = -1;

  aboutToAppear(): void {
    this.applySeed();
  }

  aboutToDisappear(): void {
    this.disposed = true;
    this.browserActive = false;
    this.webMounted = false;
    this.appState.readingCanGoBack = false;
    this.abandonAutoExtract();
    ShareOut.dismiss();
    if (this.compactTimer >= 0) {
      clearTimeout(this.compactTimer);
      this.compactTimer = -1;
    }
  }

  @Monitor('appState.readingTick')
  onSeedChanged(): void {
    if (!this.disposed) {
      this.applySeed();
    }
  }

  @Monitor('appState.readingBackTick')
  onBackRequested(): void {
    if (!this.disposed) {
      this.back();
    }
  }
  private applySeed(): void {
    const seed = this.appState.readingSeed;
    const pending = seed.bookmarkId.length > 0 && this.appState.isExtractPending(seed.bookmarkId);
    if (pending) {
      hilog.info(0x0000, 'flowpage', 'visible extract applySeed pending=1 mounted=%{public}s srcChanged=%{public}s',
        this.webMounted ? '1' : '0', this.browserSrc === seed.url ? '0' : '1');
    }
    if (pending && this.canReuseBrowserSession(seed)) {
      this.startAutoExtract();
      return;
    }
    const entry = new ReadingEntry();
    entry.url = seed.url;
    entry.title = seed.title.length > 0 ? seed.title : domainOf(seed.url);
    entry.article = seed.article;
    entry.articleUrl = seed.article.blocks.length > 0 ? seed.url : '';
    entry.mode = seed.mode;
    entry.transient = seed.transient;
    entry.position = -1;
    entry.savedOnce = false;
    entry.loading = false;
    entry.error = '';
    if (seed.bookmarkId.length > 0) {
      entry.bookmark = seed.bookmark;
      entry.bookmarkId = seed.bookmarkId;
    } else {
      entry.bookmark = this.syntheticBookmark(seed.url, entry.title);
      entry.bookmarkId = entry.bookmark.id;
    }
    this.entries = [entry];
    this.index = 0;
    this.browserError = '';
    this.browserProgress = 0;
    this.webTitle = entry.title;
    this.addressEditing = false;
    this.pendingUrl = '';
    const priorSrc = this.browserSrc;
    const priorActive = this.browserActive;
    if (entry.mode === ReadingMode.BROWSER) {
      this.browserSrc = entry.url;
      this.browserActive = true;
      // Keep the mounted flag when the Web stays on the same src (a second
      // openReading while the cover is already up). Resetting it here would
      // leave webMounted false forever: ArkUI does not rebuild an unchanged
      // src, so onControllerAttached never fires again and the readiness probe
      // would skip JS for the whole deadline.
      if (!(priorActive && priorSrc === entry.url)) {
        this.webMounted = false;
      }
    } else if (seed.autoLoad && !ReaderPageLoader.isLikelyDocument(seed.url)) {
      entry.mode = ReadingMode.BROWSER;
      this.browserSrc = entry.url;
      this.browserActive = true;
      if (!(priorActive && priorSrc === entry.url)) {
        this.webMounted = false;
      }
    } else {
      this.browserSrc = '';
      this.browserActive = false;
      this.webMounted = false;
      if (entry.article.blocks.length === 0 && seed.autoLoad) {
        this.loadEntry(entry).catch(() => {});
      }
    }
    this.syncBackState();
    if (pending && entry.mode === ReadingMode.BROWSER) {
      this.startAutoExtract();
    }
  }

  private canReuseBrowserSession(seed: ReadingSeed): boolean {
    if (seed.mode !== ReadingMode.BROWSER || this.entries.length !== 1) {
      return false;
    }
    const current = this.entries[0];
    return this.browserActive && this.webMounted &&
      current.bookmarkId === seed.bookmarkId &&
      current.transient === seed.transient &&
      isSameUrl(current.url, seed.url);
  }

  private syntheticBookmark(target: string, title: string): Bookmark {
    const bookmark = Bookmark.create(target, title, BookmarkSource.BROWSER);
    bookmark.url = target;
    bookmark.title = title;
    bookmark.siteName = domainOf(target);
    bookmark.rebuildSearch();
    return bookmark;
  }

  private currentEntry(): ReadingEntry {
    if (this.entries.length === 0) {
      return new ReadingEntry();
    }
    const safe = Math.max(0, Math.min(this.index, this.entries.length - 1));
    return this.entries[safe];
  }

  private isBrowserMode(): boolean {
    return this.mode === ReadingMode.BROWSER;
  }

  private pageTitle(): string {
    const entry = this.currentEntry();
    if (entry.title.length > 0) {
      return entry.title;
    }
    const domain = domainOf(entry.url);
    return domain.length > 0 ? domain : '阅读';
  }

  private subtitle(): string {
    const entry = this.currentEntry();
    const domain = domainOf(entry.url);
    if (entry.transient) {
      return domain.length > 0 ? `${domain} · 临时阅读` : '临时阅读';
    }
    return domain;
  }

  private syncBackState(): void {
    this.mode = this.currentEntry().mode;
    this.appState.readingCanGoBack = this.index > 0 || this.mode === ReadingMode.BROWSER;
  }

  private pushEntry(entry: ReadingEntry): boolean {
    if (this.entries.length >= MAX_STACK) {
      AppState.shared.toast(`最多同时打开 ${MAX_STACK} 层，先返回一层再继续`);
      return false;
    }
    this.entries.push(entry);
    this.entries = this.entries.slice(0);
    this.index = this.entries.length - 1;
    this.syncBackState();
    this.scheduleCompactIdle();
    return true;
  }

  // Non-current layers keep only an encoded article until visited again; the
  // encode itself waits for an idle gap so it never lands on the push path.
  private scheduleCompactIdle(): void {
    if (this.compactTimer >= 0) {
      clearTimeout(this.compactTimer);
    }
    this.compactTimer = setTimeout(() => {
      this.compactTimer = -1;
      this.compactNonCurrent();
    }, 600);
  }

  private compactNonCurrent(): void {
    if (this.disposed) {
      return;
    }
    for (let i = 0; i < this.entries.length; i++) {
      if (i === this.index) {
        continue;
      }
      const entry = this.entries[i];
      if (entry.compact.length > 0 || entry.article.blocks.length === 0 || entry.loading) {
        continue;
      }
      entry.compact = ArticleCodec.encode(entry.article);
      entry.article = new ArticleDocument();
    }
  }

  private expandCompacted(entry: ReadingEntry): void {
    if (entry.compact.length === 0) {
      return;
    }
    // retryCurrent() writes the article back after loading goes false; if a
    // compact landed in that gap the live article is fresher than the copy.
    if (entry.article.blocks.length > 0) {
      entry.compact = '';
      return;
    }
    entry.article = ArticleCodec.decode(entry.compact);
    entry.compact = '';
  }

  private createTransientEntry(target: string, mode: number): ReadingEntry {
    const entry = new ReadingEntry();
    entry.url = target;
    entry.title = domainOf(target);
    entry.mode = mode;
    entry.transient = true;
    entry.position = -1;
    entry.articleUrl = '';
    entry.bookmark = this.syntheticBookmark(target, entry.title);
    entry.bookmarkId = entry.bookmark.id;
    return entry;
  }

  private async loadEntry(entry: ReadingEntry): Promise<void> {
    if (entry.loading) {
      return;
    }
    entry.loading = true;
    entry.error = '';
    const result = await ReaderPageLoader.load(entry.url);
    entry.loading = false;
    if (this.disposed) {
      return;
    }
    if (result.success) {
      entry.article = result.article;
      entry.articleUrl = entry.url;
      if (result.title.length > 0) {
        entry.title = result.title;
        entry.bookmark.title = result.title;
      }
    } else {
      entry.error = result.error;
    }
  }

  private async retryCurrent(): Promise<void> {
    const entry = this.currentEntry();
    if (entry.transient) {
      await this.loadEntry(entry);
      return;
    }
    if (entry.bookmarkId.length === 0) {
      await this.loadEntry(entry);
      return;
    }
    // D15/D10: zhihu's edge challenge and weibo's visitor wall make the raw
    // metadata fetch hopeless; the browser view + "阅读" extract is the body
    // path for bookmarked entries.
    const kind = detectPlatform(entry.bookmark.url);
    if (kind === PlatformKind.ZHIHU || kind === PlatformKind.WEIBO) {
      this.switchToBrowser();
      return;
    }
    entry.loading = true;
    const outcome = await FlowRepository.get().applyMetadata(entry.bookmarkId);
    entry.loading = false;
    if (outcome === MetadataApplyResult.FAILED) {
      AppState.shared.toast('抓取失败，请检查网络后重试');
      return;
    }
    const found = await FlowRepository.get().get(entry.bookmarkId);
    if (found === undefined) {
      AppState.shared.toast('这一笺没有找到');
      return;
    }
    entry.bookmark = found;
    entry.title = found.title;
    entry.article = await FlowRepository.get().loadArticle(found);
    entry.articleUrl = found.url;
    if (entry.article.blocks.length === 0) {
      AppState.shared.toast('没有提取到正文');
    }
  }

  private pushReaderLink(target: string): void {
    const normalized = normalizeUrl(target);
    if (normalized.length === 0) {
      AppState.shared.toast('这个链接打不开');
      return;
    }
    if (isSameUrl(normalized, this.currentEntry().url)) {
      AppState.shared.toast('已经在这一页了');
      return;
    }
    if (!ReaderPageLoader.isLikelyDocument(normalized)) {
      const entry = this.createTransientEntry(normalized, ReadingMode.BROWSER);
      if (!this.pushEntry(entry)) {
        return;
      }
      this.browserSrc = normalized;
      this.browserActive = true;
      this.webMounted = false;
      this.browserError = '';
      this.browserProgress = 0;
      this.webTitle = entry.title;
      return;
    }
    const entry = this.createTransientEntry(normalized, ReadingMode.READER);
    if (this.pushEntry(entry)) {
      this.loadEntry(entry).catch(() => {});
    }
  }

  private switchToBrowser(): void {
    const entry = this.currentEntry();
    if (entry.url.length === 0) {
      AppState.shared.toast('没有可以打开的地址');
      return;
    }
    entry.mode = ReadingMode.BROWSER;
    this.browserSrc = entry.url;
    this.browserError = '';
    this.browserProgress = 0;
    this.webTitle = entry.title;
    this.browserActive = true;
    this.webMounted = false;
    this.pendingUrl = '';
    this.syncBackState();
  }

  private switchToReader(): void {
    this.abandonAutoExtract();
    const entry = this.currentEntry();
    if (entry.article.blocks.length > 0 && isSameUrl(entry.url, entry.articleUrl)) {
      entry.mode = ReadingMode.READER;
      this.browserActive = false;
      this.webMounted = false;
      this.syncBackState();
      return;
    }
    this.extractFromWeb().catch(() => {});
  }

  private async weiboPostBodyFromWeb(): Promise<string> {
    if (!this.webMounted) {
      return '';
    }
    try {
      const message = await this.webController.runJavaScriptExt(weiboPostBodyScript());
      if (message.getType() === webview.JsMessageType.STRING) {
        return message.getString();
      }
    } catch (error) {
      return '';
    }
    return '';
  }

  // State probes (bilibili opus global, douyin capture slot) bridge
  // percent-encoded, so runJavaScriptExt's JSON-escape layer cannot touch the
  // payload; the caller only runs decodeURIComponent.
  private async encodedStateFromWeb(script: string): Promise<string> {
    if (!this.webMounted) {
      return '';
    }
    try {
      const message = await this.webController.runJavaScriptExt(script);
      if (message.getType() === webview.JsMessageType.STRING) {
        const raw = message.getString();
        if (raw.length === 0) {
          return '';
        }
        try {
          return decodeURIComponent(raw);
        } catch (error) {
          return '';
        }
      }
    } catch (error) {
      return '';
    }
    return '';
  }

  private async gatherArticle(): Promise<WebExtractOutcome> {
    const outcome = new WebExtractOutcome();
    const entry = this.currentEntry();
    outcome.url = entry.url;
    if (!this.webMounted) {
      return outcome;
    }
    const weibo = detectPlatform(entry.url) === PlatformKind.WEIBO;
    // Weibo's page frame must never become the article; read the rendered
    // post container first and refuse to snapshot the shell. Video/image-only
    // posts carry no text, so block presence — not text — is the gate.
    let postDocument: ArticleDocument = new ArticleDocument();
    if (weibo) {
      postDocument = weiboPostDocument(await this.weiboPostBodyFromWeb(), entry.url);
    }
    const postHasBlocks = postDocument.blocks.length > 0;
    const postText = postDocument.plainText();
    let html = '';
    try {
      const message = await this.webController.runJavaScriptExt(
        'document.body ? document.body.innerHTML : document.documentElement.outerHTML'
      );
      if (message.getType() === webview.JsMessageType.STRING) {
        html = message.getString();
      }
    } catch (error) {
      html = '';
    }
    html = decodeWebHtml(html);
    if (this.disposed) {
      return outcome;
    }
    let baseUrl = entry.url;
    try {
      const live = this.webController.getUrl();
      if (live.length > 0) {
        baseUrl = live;
      }
    } catch (error) {
      baseUrl = entry.url;
    }
    outcome.url = baseUrl;
    const primaryUrl = entry.bookmark.url.length > 0 ? entry.bookmark.url : entry.url;
    const bilibiliOpus = isBilibiliOpusUrl(primaryUrl);
    const douyin = detectPlatform(primaryUrl) === PlatformKind.DOUYIN;
    // Opus reads the live global, not the DOM body, so a large page must not
    // trip the generic HTML size guard before the state probe runs. Douyin
    // reads its XHR capture slot the same way (D4 bypass).
    if (!postHasBlocks && !bilibiliOpus && !douyin &&
      (html.length === 0 || html.length > MAX_WEB_HTML)) {
      return outcome;
    }
    const identity = xhsPageIdentity(primaryUrl, baseUrl);
    if (identity.candidate) {
      // primaryUrl keeps the xsec_token the video card's play page needs.
      const extraction = await XhsExtractService.extractAsync(html, identity.noteId, primaryUrl);
      if (extraction === undefined) {
        return outcome;
      }
      outcome.article = extraction.article;
      outcome.title = extraction.title;
      outcome.sourceLength = html.length;
      outcome.urlMatches = isSameUrl(entry.bookmark.url, baseUrl) ||
        samePlatformPage(entry.bookmark.url, baseUrl);
      outcome.ready = true;
      return outcome;
    }
    // B站 opus: the SSR script removes itself from the DOM, so read the live
    // global. The body is structured; skip the generic HTML container scan.
    if (bilibiliOpus) {
      const detailRaw = await this.encodedStateFromWeb(bilibiliOpusStateScript());
      if (detailRaw.length > 0) {
        const extraction = await BilibiliOpusExtractService.extractAsync(detailRaw);
        if (extraction !== undefined && extraction.article.blocks.length > 0) {
          outcome.article = extraction.article;
          // Title rules stay out of scope: keep entry.title on write-back.
          outcome.sourceLength = detailRaw.length;
          outcome.urlMatches = isSameUrl(entry.bookmark.url, baseUrl) ||
            samePlatformPage(entry.bookmark.url, baseUrl);
          outcome.ready = true;
          return outcome;
        }
      }
    }
    // Douyin: the share page client-jumps to the www page, which hydrates the
    // work via a signed detail XHR (captured by the documentStart hook). An
    // empty or unparsable slot stays not-ready; verdictOnExtract keeps
    // polling until hydration lands or the deadline expires (D4).
    if (douyin) {
      const detailRaw = await this.encodedStateFromWeb(douyinStateScript());
      if (detailRaw.length === 0) {
        return outcome;
      }
      const extraction = await DouyinExtractService.extractAsync(detailRaw, primaryUrl);
      if (extraction === undefined || extraction.article.blocks.length === 0) {
        // A filled slot that fails to parse means capture worked but the
        // payload is a guard interstitial or a schema drift; the head is
        // enough to tell wrapper shapes apart (14.2-style observability).
        hilog.info(0x0000, 'flowpage',
          'visible extract douyin unparsed len=%{public}d head=%{public}s',
          detailRaw.length, detailRaw.substring(0, 300));
        return outcome;
      }
      outcome.article = extraction.article;
      outcome.title = extraction.title;
      outcome.tags = extraction.tags;
      outcome.sourceLength = detailRaw.length;
      outcome.urlMatches = isSameUrl(entry.bookmark.url, baseUrl) ||
        samePlatformPage(entry.bookmark.url, baseUrl);
      outcome.ready = true;
      return outcome;
    }
    let article: ArticleDocument = new ArticleDocument();
    if (postHasBlocks) {
      article = postDocument;
    } else if (!weibo) {
      article = await ArticleExtractService.extractAsync(html, entry.title, baseUrl);
    }
    if (this.disposed) {
      return outcome;
    }
    if (article.blocks.length === 0) {
      return outcome;
    }
    // Saved bookmark on its own URL: write the extracted body back as the
    // snapshot (D14) and read it in place instead of pushing a transient
    // layer. The gate uses the bookmark URL, not the mutating live entry URL.
    // Weibo share URLs carry `from` / `#comment` noise, so the bookmark gate
    // compares the platform identity instead of the normalized URL.
    outcome.article = article;
    outcome.sourceLength = postText.length > 0 ? postText.length : html.length;
    outcome.urlMatches = isSameUrl(entry.bookmark.url, baseUrl) ||
      samePlatformPage(entry.bookmark.url, baseUrl);
    outcome.ready = true;
    return outcome;
  }

  private async writeOutcome(entry: ReadingEntry, outcome: WebExtractOutcome): Promise<boolean> {
    if (!entry.transient && entry.bookmarkId.length > 0 && outcome.urlMatches) {
      const title = outcome.title.length > 0 ? outcome.title : entry.title;
      const wrote = await FlowRepository.get().applyWebExtract(entry.bookmarkId, outcome.article,
        title, outcome.tags);
      if (this.disposed) {
        return false;
      }
      if (wrote) {
        hilog.info(0x0000, 'flowpage', 'visible extract saved bookmarkId=%{public}s',
          entry.bookmarkId);
        const found = await FlowRepository.get().get(entry.bookmarkId);
        if (this.disposed) {
          return false;
        }
        if (found !== undefined) {
          entry.bookmark = found;
          entry.title = found.title;
        }
        entry.article = outcome.article;
        entry.articleUrl = outcome.url;
        entry.mode = ReadingMode.READER;
        this.browserActive = false;
        this.webMounted = false;
        this.syncBackState();
        return true;
      }
      // Same-identity page but the snapshot write was refused (bookmark gone
      // or OFF): stay on the browser rather than pushing a transient reader, so
      // the failure is honest and the existing snapshot is untouched.
      hilog.info(0x0000, 'flowpage',
        'visible extract not saved bookmarkId=%{public}s status=%{public}d urlMatches=1',
        entry.bookmarkId, entry.bookmark.snapshotStatus);
      return false;
    }
    hilog.info(0x0000, 'flowpage', 'visible extract transient reader url=%{public}s', outcome.url);
    return this.pushTransientReader(entry, outcome);
  }

  // Fallback when the live page does not carry the bookmark identity: open a
  // transient reading page (same createTransientEntry/pushEntry path as the
  // manual "阅读" fallback) instead of writing a mismatched snapshot.
  private pushTransientReader(entry: ReadingEntry, outcome: WebExtractOutcome): boolean {
    const liveEntry = this.createTransientEntry(outcome.url, ReadingMode.READER);
    const title = outcome.title.length > 0 ? outcome.title : entry.title;
    liveEntry.title = title;
    liveEntry.bookmark.title = title;
    liveEntry.article = outcome.article;
    liveEntry.articleUrl = outcome.url;
    if (!this.pushEntry(liveEntry)) {
      return false;
    }
    this.browserActive = false;
    this.webMounted = false;
    return true;
  }

  private async extractFromWeb(): Promise<void> {
    if (this.extracting) {
      return;
    }
    if (!this.webMounted) {
      AppState.shared.toast('网页还没有准备好');
      return;
    }
    this.extracting = true;
    try {
      const entry = this.currentEntry();
      const outcome = await this.gatherArticle();
      if (this.disposed) {
        return;
      }
      if (!outcome.ready) {
        AppState.shared.toast('这个页面没翻出正文，先看网页吧');
        return;
      }
      const landed = await this.writeOutcome(entry, outcome);
      if (this.disposed) {
        return;
      }
      if (!landed) {
        AppState.shared.toast('正文已提取，但保存失败，仍停留在网页');
      }
    } finally {
      this.extracting = false;
    }
  }

  // One-tap extraction runs on this visible Web instance (design.md D2/D3):
  // entry points record an intent and open this reading layer in BROWSER
  // mode; readiness and deadline verdicts reuse the WebExtractPlanner.
  private startAutoExtract(): void {
    if (this.autoStartedAt > 0) {
      return;
    }
    this.autoStartedAt = Date.now();
    this.autoDeadlineBase = Date.now();
    this.autoPageEnded = false;
    this.autoExtracting = true;
    hilog.info(0x0000, 'flowpage', 'visible extract start url=%{public}s', this.currentEntry().url);
    this.scheduleAutoProbe();
  }

  private clearAutoProbe(): void {
    if (this.autoPollTimer >= 0) {
      clearTimeout(this.autoPollTimer);
      this.autoPollTimer = -1;
    }
  }

  private scheduleAutoProbe(): void {
    this.clearAutoProbe();
    this.autoPollTimer = setTimeout(() => {
      this.autoPollTimer = -1;
      this.autoProbe().catch((): void => {});
    }, WebExtractPlanner.POLL_INTERVAL_MS);
  }

  private async autoProbe(): Promise<void> {
    if (this.disposed || this.autoStartedAt === 0) {
      return;
    }
    let len = -1;
    let rawType = -1;
    // Do not gate the probe on our own mounted flag: the live controller is the
    // source of truth. ArkWeb may hand the length back as NUMBER or STRING, so
    // accept both; earlier the STRING-only check left len=-1 forever and the
    // run never retried extraction after the first not-ready page end.
    try {
      const message = await this.webController.runJavaScriptExt(
        '(function(){try{var b=document.body;return b?b.innerHTML.length:-1;}catch(e){return -1;}})()'
      );
      rawType = message.getType();
      if (rawType === webview.JsMessageType.NUMBER) {
        const value = message.getNumber();
        len = isNaN(value) ? -1 : Math.trunc(value);
        this.webMounted = true;
      } else if (rawType === webview.JsMessageType.STRING) {
        const parsed = Number(message.getString());
        len = isNaN(parsed) ? -1 : Math.trunc(parsed);
        this.webMounted = true;
      }
    } catch (error) {
      len = -1;
      const failure = platformFailure(error, -1);
      hilog.warn(0x0000, 'flowpage', 'visible extract probe js failed code=%{public}d msg=%{public}s',
        failure.code, failure.message);
    }
    if (this.disposed || this.autoStartedAt === 0) {
      return;
    }
    hilog.info(0x0000, 'flowpage', 'visible extract probe mounted=%{public}s len=%{public}d rawType=%{public}d',
      this.webMounted ? '1' : '0', len, rawType);
    const verdict = WebExtractPlanner.verdictOnProbe(len, Date.now() - this.autoDeadlineBase);
    if (verdict.extract) {
      hilog.info(0x0000, 'flowpage', 'visible extract ready len=%{public}d elapsed=%{public}d',
        len, Date.now() - this.autoDeadlineBase);
      this.autoExtractOnce().catch((): void => {});
      return;
    }
    if (verdict.giveUp) {
      this.failAutoExtract(len);
      return;
    }
    this.scheduleAutoProbe();
  }

  private async autoExtractOnce(): Promise<void> {
    if (this.extracting || !this.webMounted) {
      this.scheduleAutoProbe();
      return;
    }
    this.extracting = true;
    try {
      const entry = this.currentEntry();
      const outcome = await this.gatherArticle();
      if (this.disposed || this.autoStartedAt === 0) {
        return;
      }
      // Reuse the manual "阅读" write path: a same-identity live page writes
      // the snapshot back and reads it in place; a drifted URL falls back to a
      // transient reader; a refused write stays on the browser and reports it.
      if (outcome.ready) {
        const landed = await this.writeOutcome(entry, outcome);
        if (this.disposed) {
          return;
        }
        if (landed) {
          this.completeAutoExtract();
        } else {
          this.failAutoExtract(outcome.sourceLength, '正文已提取，但保存失败，仍停留在网页');
        }
        return;
      }
      const verdict = WebExtractPlanner.verdictOnExtract(
        outcome.sourceLength, outcome.article.blocks.length, outcome.urlMatches,
        Date.now() - this.autoDeadlineBase);
      if (verdict.giveUp) {
        this.failAutoExtract(outcome.sourceLength);
        return;
      }
      this.scheduleAutoProbe();
    } finally {
      this.extracting = false;
    }
  }

  private completeAutoExtract(): void {
    this.clearAutoProbe();
    this.autoStartedAt = 0;
    this.autoDeadlineBase = 0;
    this.autoPageEnded = false;
    this.autoExtracting = false;
    this.appState.finishExtract();
  }

  private failAutoExtract(lastLen: number,
    message: string = '没翻出正文（可能需要登录或验证），可点「打开原文」手动提取'): void {
    hilog.info(0x0000, 'flowpage', 'visible extract failed url=%{public}s len=%{public}d',
      this.currentEntry().url, lastLen);
    this.clearAutoProbe();
    this.autoStartedAt = 0;
    this.autoDeadlineBase = 0;
    this.autoPageEnded = false;
    this.autoExtracting = false;
    this.appState.toast(message);
    this.appState.finishExtract();
  }

  private abandonAutoExtract(): void {
    const wasRunning = this.autoStartedAt > 0;
    this.clearAutoProbe();
    this.autoStartedAt = 0;
    this.autoDeadlineBase = 0;
    this.autoPageEnded = false;
    this.autoExtracting = false;
    if (wasRunning) {
      this.appState.finishExtract();
    }
  }

  private back(): void {
    this.abandonAutoExtract();
    const entry = this.currentEntry();
    if (entry.mode === ReadingMode.BROWSER) {
      if (this.webMounted && this.browserActive) {
        let canGoBack = false;
        try {
          canGoBack = this.webController.accessBackward();
        } catch (error) {
          canGoBack = false;
        }
        if (canGoBack) {
          try {
            this.webController.backward();
          } catch (error) {
            AppState.shared.toast('返回失败');
          }
          return;
        }
      }
      if (entry.article.blocks.length > 0 && isSameUrl(entry.url, entry.articleUrl)) {
        entry.mode = ReadingMode.READER;
        this.browserActive = false;
        this.webMounted = false;
        this.syncBackState();
        return;
      }
    }
    if (this.index > 0) {
      const wasMounted = this.webMounted && this.browserActive;
      this.index = this.index - 1;
      // popped layers have no forward path; drop them for immediate GC
      this.entries = this.entries.slice(0, this.index + 1);
      this.prepareCurrentAfterPop(wasMounted);
      return;
    }
    this.close();
  }

  private prepareCurrentAfterPop(wasMounted: boolean): void {
    const entry = this.currentEntry();
    this.expandCompacted(entry);
    this.browserError = '';
    this.browserProgress = 0;
    this.webTitle = entry.title;
    if (entry.mode === ReadingMode.BROWSER) {
      this.browserActive = true;
      if (wasMounted) {
        this.webMounted = true;
        try {
          this.webController.loadUrl(entry.url);
        } catch (error) {
          this.webMounted = false;
          this.browserSrc = entry.url;
        }
      } else {
        this.browserSrc = entry.url;
        this.webMounted = false;
      }
    } else {
      this.browserActive = false;
      this.webMounted = false;
    }
    this.syncBackState();
  }

  private close(): void {
    this.disposed = true;
    this.browserActive = false;
    this.webMounted = false;
    this.appState.readingCanGoBack = false;
    this.onClose();
  }

  private async saveCurrent(): Promise<void> {
    const entry = this.currentEntry();
    if (entry.savedOnce || entry.url.length === 0) {
      return;
    }
    try {
      const outcome = await FlowRepository.get().saveUrl(entry.url, entry.title, [], '', BookmarkSource.BROWSER);
      entry.savedOnce = true;
      AppState.shared.toast(outcome.created ? '已收下这一笺' : '这一笺已经在册');
      FlowRepository.get().applyMetadata(outcome.bookmark.id).catch(() => {});
    } catch (error) {
      AppState.shared.toast('没能收下这一页');
    }
  }

  private async copyLink(): Promise<void> {
    const entry = this.currentEntry();
    if (entry.url.length === 0) {
      return;
    }
    try {
      const data = pasteboard.createData(pasteboard.MIMETYPE_TEXT_PLAIN, entry.url);
      await pasteboard.getSystemPasteboard().setData(data);
      AppState.shared.toast('链接已复制');
    } catch (error) {
      AppState.shared.toast('复制失败');
    }
  }

  // Saved layers carry the bookmark description; transient pages share URL and
  // title only, no saving required first (spec).
  private shareCurrent(): void {
    const entry = this.currentEntry();
    if (entry.url.length === 0) {
      return;
    }
    const link = new ShareLink();
    link.url = entry.url;
    link.title = entry.title;
    link.description = entry.transient ? '' : entry.bookmark.description;
    ShareOut.shareBookmarks([link]);
  }

  private openSystemBrowser(): void {
    const entry = this.currentEntry();
    if (entry.url.length === 0) {
      return;
    }
    openExternal(entry.url);
  }

  private startAddressEdit(): void {
    this.addressDraft = this.currentEntry().url;
    this.addressEditing = true;
  }

  private navigateToAddress(): void {
    const normalized = normalizeUrl(this.addressDraft);
    if (normalized.length === 0) {
      AppState.shared.toast('这个地址打不开');
      return;
    }
    this.addressEditing = false;
    const entry = this.currentEntry();
    if (isSameUrl(normalized, entry.url)) {
      AppState.shared.toast('已经在这一页了');
      return;
    }
    const wasBrowser = entry.mode === ReadingMode.BROWSER;
    entry.mode = ReadingMode.BROWSER;
    entry.url = normalized;
    this.browserError = '';
    this.browserProgress = 0;
    this.webTitle = '';
    this.browserActive = true;
    if (wasBrowser && this.webMounted) {
      try {
        this.webController.loadUrl(normalized);
      } catch (error) {
        this.webMounted = false;
        this.browserSrc = normalized;
      }
    } else {
      this.browserSrc = normalized;
      this.webMounted = false;
    }
    this.syncBackState();
  }

  private retryWeb(): void {
    if (!this.webMounted) {
      AppState.shared.toast('网页还没有准备好');
      return;
    }
    this.browserError = '';
    try {
      this.webController.refresh();
    } catch (error) {
      AppState.shared.toast('刷新失败');
    }
  }

  private onWebControllerAttached(): void {
    this.webMounted = true;
    hilog.info(0x0000, 'flowpage', 'visible extract controller attached auto=%{public}s',
      this.autoStartedAt > 0 ? '1' : '0');
    if (this.pendingUrl.length > 0) {
      const target = this.pendingUrl;
      this.pendingUrl = '';
      try {
        this.webController.loadUrl(target);
      } catch (error) {
        this.webMounted = false;
      }
    }
  }

  private onWebPageBegin(): void {
    if (!this.browserActive) {
      return;
    }
    hilog.info(0x0000, 'flowpage', 'visible extract page begin');
    this.browserError = '';
    this.browserProgress = 0;
    this.webTitle = '';
  }

  private onWebPageEnd(url: string): void {
    if (!this.browserActive) {
      return;
    }
    const entry = this.currentEntry();
    if (entry.mode !== ReadingMode.BROWSER) {
      return;
    }
    if (url.startsWith('http://') || url.startsWith('https://')) {
      entry.url = url;
    }
    if (this.webTitle.length > 0) {
      entry.title = this.webTitle;
      if (entry.transient) {
        entry.bookmark.title = this.webTitle;
      }
    }
    this.browserProgress = 100;
    this.webMounted = true;
    this.syncBackState();
    const pending = this.appState.isExtractPending(entry.bookmarkId);
    hilog.info(0x0000, 'flowpage', 'visible extract page end pending=%{public}s url=%{public}s',
      pending ? '1' : '0', url);
    // The one-tap run is anchored to page load, not component mount (design
    // D3): start it on the first page end, or move the deadline base to this
    // point so a slow first navigation does not eat the whole budget. The first
    // attempt runs the extraction directly (the page just finished loading), so
    // it does not depend on the innerHTML-length probe.
    if (pending) {
      if (this.autoStartedAt === 0) {
        this.startAutoExtract();
      }
      if (!this.autoPageEnded) {
        this.autoPageEnded = true;
        this.autoDeadlineBase = Date.now();
      }
      if (this.autoStartedAt > 0) {
        this.clearAutoProbe();
        this.autoExtractOnce().catch((): void => {});
      }
    }
  }

  private onWebProgress(progress: number): void {
    if (!this.browserActive) {
      return;
    }
    this.browserProgress = progress;
  }

  private onWebTitle(title: string): void {
    if (!this.browserActive || title.length === 0) {
      return;
    }
    this.webTitle = title;
    const entry = this.currentEntry();
    if (entry.mode === ReadingMode.BROWSER) {
      entry.title = title;
      if (entry.transient) {
        entry.bookmark.title = title;
      }
    }
  }

  private onWebLoadError(): void {
    if (!this.browserActive) {
      return;
    }
    this.browserError = '页面没有打开';
    this.browserProgress = 100;
  }

  private onWebHttpError(code: number): void {
    if (!this.browserActive || code < 400) {
      return;
    }
    this.browserError = '页面返回了错误';
    this.browserProgress = 100;
  }

  private onWebLoadIntercept(target: string, isMainFrame: boolean): boolean {
    if (!isMainFrame) {
      return false;
    }
    if (target === 'about:blank') {
      return false;
    }
    if (target.startsWith('http://') || target.startsWith('https://')) {
      return false;
    }
    AppState.shared.toast('这个链接不能在应用内打开');
    return true;
  }

  build() {
    Stack({ alignContent: Alignment.Bottom }) {
      Column() {
        this.TopBar()
        if (this.addressEditing) {
          this.AddressBar()
        }
        if (this.isBrowserMode()) {
          this.BrowserPane()
        } else {
          this.ReaderPane()
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor($r('app.color.paper'))

      if (this.appState.toastText.length > 0) {
        Text(this.appState.toastText)
          .fontSize(13)
          .fontColor($r('app.color.inverse_ink'))
          .backgroundColor($r('app.color.ink'))
          .borderRadius(999)
          .padding({ left: 18, right: 18, top: 9, bottom: 9 })
          .margin({ bottom: 64 })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor($r('app.color.paper'))
  }

  // Freeform: the sunk window buttons float over the top band of the
  // full-window reading cover; keep the toolbar's trailing controls clear.
  private toolbarAvoidance(): number {
    return sunkButtonAvoidance(this.appState.freeWindow, this.appState.titleButtonRight,
      this.appState.titleButtonWidth, AVOIDANCE_MARGIN_VP);
  }

  @Builder
  TopBar() {
    Column() {
      Row({ space: 4 }) {
        this.BarButton('返回', () => this.back())
        Column({ space: 2 }) {
          Text(this.pageTitle())
            .fontSize(13)
            .fontColor($r('app.color.ink'))
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
          Text(this.subtitle())
            .fontSize(11)
            .fontColor($r('app.color.ink_tertiary'))
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)
        .onClick(() => {
          if (this.isBrowserMode()) {
            this.startAddressEdit();
          }
        })

        Text(this.isBrowserMode() ? '阅读' : '网页')
          .fontSize(13)
          .fontColor($r('app.color.ink_secondary'))
          .height(44)
          .padding({ left: 10, right: 10 })
          .accessibilityText(this.isBrowserMode() ? '切换到阅读模式' : '切换到网页')
          .focusable(true)
          .onClick(() => {
            if (this.isBrowserMode()) {
              this.switchToReader();
            } else {
              this.switchToBrowser();
            }
          })
          .onKeyEvent((event: KeyEvent) => {
            if (event.type === KeyType.Down &&
              (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
              if (this.isBrowserMode()) {
                this.switchToReader();
              } else {
                this.switchToBrowser();
              }
            }
          })
        Text('⋯')
          .fontSize(18)
          .fontColor($r('app.color.ink_secondary'))
          .height(44)
          .width(44)
          .textAlign(TextAlign.Center)
          .accessibilityText('更多操作')
          .focusable(true)
          .bindMenu(this.MoreMenu)
      }
      .width('100%')
      .height(52)
      .padding({ left: this.compact ? 8 : 16, right: (this.compact ? 8 : 16) + this.toolbarAvoidance() })

      if (this.isBrowserMode() && this.browserProgress > 0 && this.browserProgress < 100) {
        Stack({ alignContent: Alignment.Start }) {
          Row()
            .width('100%')
            .height(2)
            .backgroundColor($r('app.color.line'))
          Row()
            .width(`${Math.round(this.browserProgress)}%`)
            .height(2)
            .backgroundColor($r('app.color.ink'))
        }
        .width('100%')
        .height(2)
      }
    }
    .width('100%')
    .backgroundColor($r('app.color.paper'))
    .border({ width: { bottom: 1 }, color: $r('app.color.line') })
  }

  @Builder
  AddressBar() {
    Row({ space: 6 }) {
      TextInput({ text: this.addressDraft, placeholder: 'https://' })
        .fontSize(14)
        .fontColor($r('app.color.ink'))
        .placeholderColor($r('app.color.ink_tertiary'))
        .backgroundColor($r('app.color.surface_alt'))
        .borderRadius(6)
        .height(44)
        .layoutWeight(1)
        .enterKeyType(EnterKeyType.Go)
        .onChange((value: string) => {
          this.addressDraft = value;
        })
        .onSubmit((enterKey: EnterKeyType) => {
          this.navigateToAddress();
        })
      this.BarButton('前往', () => this.navigateToAddress())
      this.BarButton('取消', () => {
        this.addressEditing = false;
      })
    }
    .width('100%')
    .padding({ left: this.compact ? 8 : 16, right: this.compact ? 8 : 16, bottom: 6 })
  }

  @Builder
  BarButton(label: string, action: () => void) {
    Text(label)
      .fontSize(13)
      .fontColor($r('app.color.ink_secondary'))
      .height(44)
      .padding({ left: 10, right: 10 })
      .accessibilityText(label)
      .focusable(true)
      .onClick(action)
      .onKeyEvent((event: KeyEvent) => {
        if (event.type === KeyType.Down &&
          (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
          action();
        }
      })
  }

  @Builder
  MoreMenu() {
    Menu() {
      if (this.isBrowserMode()) {
        MenuItem({ content: '刷新' })
          .onClick(() => {
            this.retryWeb();
          })
      }
      MenuItem({ content: '复制链接' })
        .onClick(() => {
          this.copyLink().catch(() => {});
        })
      MenuItem({ content: '分享' })
        .onClick(() => {
          this.shareCurrent();
        })
      if (this.currentEntry().transient && !this.currentEntry().savedOnce) {
        MenuItem({ content: '收藏这一页' })
          .onClick(() => {
            this.saveCurrent().catch(() => {});
          })
      }
      MenuItem({ content: '输入网址' })
        .onClick(() => {
          this.startAddressEdit();
        })
      MenuItem({ content: '用系统浏览器打开' })
        .onClick(() => {
          this.openSystemBrowser();
        })
      MenuItem({ content: '关闭' })
        .onClick(() => {
          this.close();
        })
    }
  }

  @Builder
  ReaderPane() {
    Column() {
      ReaderView({
        bookmark: this.currentEntry().bookmark,
        bookmarkId: this.currentEntry().transient
          ? ReaderImageCache.TEMP_OWNER
          : this.currentEntry().bookmarkId,
        article: this.currentEntry().article,
        compact: this.compact,
        immersive: true,
        externalChrome: true,
        transient: this.currentEntry().transient,
        initialBlock: this.currentEntry().transient ? this.currentEntry().position : -1,
        savedOnce: this.currentEntry().savedOnce,
        loading: this.currentEntry().loading,
        onClose: () => this.back(),
        onOpenLink: (url: string) => {
          this.pushReaderLink(url);
        },
        onOpenVideo: (block: ArticleBlock) => {
          openVideoBlock(block);
        },
        onOpenBrowser: () => {
          this.switchToBrowser();
        },
        onSavePage: () => {
          this.saveCurrent().catch(() => {});
        },
        onRetry: () => {
          this.retryCurrent().catch(() => {});
        },
        onPositionChanged: (index: number) => {
          this.currentEntry().position = index;
        },
        onReadComplete: () => {
          const entry = this.currentEntry();
          if (!entry.transient && entry.bookmarkId.length > 0) {
            FlowRepository.get().setRead(entry.bookmarkId, ReadState.READ).catch(() => {});
            entry.bookmark.readState = ReadState.READ;
          }
        },
        onExcerptSaved: (excerpt: string) => {
          this.currentEntry().bookmark.excerpt = excerpt;
        }
      })
    }
    .layoutWeight(1)
    .width('100%')
  }

  @Builder
  BrowserPane() {
    Stack() {
      if (this.browserSrc.length > 0) {
        Web({ src: this.browserSrc, controller: this.webController })
          .javaScriptAccess(true)
          .domStorageAccess(true)
          .fileAccess(false)
          .zoomAccess(true)
          .darkMode(WebDarkMode.Auto)
          .forceDarkAccess(false)
          .mediaPlayGestureAccess(true)
          .multiWindowAccess(false)
          .javaScriptOnDocumentStart(documentStartScripts())
          .onControllerAttached(() => {
            this.onWebControllerAttached();
          })
          .onPageBegin((event: OnPageBeginEvent) => {
            this.onWebPageBegin();
          })
          .onPageEnd((event: OnPageEndEvent) => {
            this.onWebPageEnd(event.url);
          })
          .onProgressChange((event: OnProgressChangeEvent) => {
            this.onWebProgress(event.newProgress);
          })
          .onTitleReceive((event: OnTitleReceiveEvent) => {
            this.onWebTitle(event.title);
          })
          .onErrorReceive((event: OnErrorReceiveEvent) => {
            if (!event.request.isMainFrame()) {
              return;
            }
            const code = event.error.getErrorCode();
            if (code !== WebNetErrorList.NET_OK && code !== WebNetErrorList.ERR_ABORTED) {
              this.onWebLoadError();
            }
          })
          .onHttpErrorReceive((event: OnHttpErrorReceiveEvent) => {
            if (event.request.isMainFrame()) {
              this.onWebHttpError(event.response.getResponseCode());
            }
          })
          .onLoadIntercept((event: OnLoadInterceptEvent): boolean => {
            return this.onWebLoadIntercept(event.data.getRequestUrl(), event.data.isMainFrame());
          })
          .backgroundColor($r('app.color.paper'))
          .width('100%')
          .height('100%')
      } else {
        Column({ space: 10 }) {
          Text('没有可以打开的地址')
            .fontSize(15)
            .fontColor($r('app.color.ink_secondary'))
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
      }

      if (this.autoExtracting) {
        Row({ space: 8 }) {
          LoadingProgress()
            .width(18)
            .height(18)
            .color($r('app.color.inverse_ink'))
          Text('正在翻出正文…')
            .fontSize(13)
            .fontColor($r('app.color.inverse_ink'))
        }
        .padding({ left: 14, right: 16, top: 8, bottom: 8 })
        .backgroundColor($r('app.color.ink'))
        .borderRadius(999)
        .hitTestBehavior(HitTestMode.None)
      }

      if (this.browserError.length > 0) {
        this.BrowserErrorOverlay()
      }
    }
    .layoutWeight(1)
    .width('100%')
  }

  @Builder
  BrowserErrorOverlay() {
    Column({ space: 14 }) {
      Text(this.browserError)
        .fontSize(15)
        .fontColor($r('app.color.ink_secondary'))
      Row({ space: 12 }) {
        this.BarButton('重试', () => {
          this.retryWeb();
        })
        this.BarButton('用系统浏览器打开', () => {
          this.openSystemBrowser();
        })
      }
    }
    .width('100%')
    .height('100%')
    .justifyContent(FlexAlign.Center)
    .backgroundColor($r('app.color.paper'))
  }
}
