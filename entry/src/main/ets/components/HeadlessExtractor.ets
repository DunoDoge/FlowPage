import { webview } from '@kit.ArkWeb';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { AppState } from '../common/AppState';
import { HeadlessExtractPlanner } from '../common/HeadlessExtractPlanner';
import { detectPlatform, PlatformKind, sameWeiboPage } from '../common/PlatformLink';
import { cleanWeiboPostText, weiboPostTextScript } from '../common/WeiboDom';
import { decodeWebHtml } from '../common/WebHtmlCodec';
import { documentStartScripts } from '../common/WebDocument';
import { isSameUrl } from '../common/UrlUtil';
import { ArticleDocument } from '../model/Article';
import { ArticleExtractService } from '../core/service/ArticleExtractService';
import { FlowRepository } from '../repository/FlowRepository';

// Hidden one-tap body extractor for platforms whose raw HTTP path is a dead
// end (Zhihu's edge challenge, Weibo's visitor wall; design.md D16/D10): a
// full-window Web at 1% opacity, fully gated from hit-testing, conditionally
// mounted on the Index root Stack so the ArkWeb instance is released after
// each run. Readiness comes from length polling alone -- challenge reloads
// make onPageEnd fire multiple times, so it is logged for tuning but never
// treated as a completion signal. All verdicts (poll / extract / write /
// giveUp / stale generation) come from the HeadlessExtractPlanner.
@ComponentV2
export struct HeadlessExtractor {
  @Local appState: AppState = AppState.shared;
  @Local src: string = '';
  @Local webMounted: boolean = false;
  private webController: webview.WebviewController = new webview.WebviewController();
  private runGeneration: number = 0;
  private bookmarkId: string = '';
  private bookmarkUrl: string = '';
  private bookmarkTitle: string = '';
  private pollTimer: number = -1;
  private startedAt: number = 0;
  private disposed: boolean = false;

  aboutToAppear(): void {
    this.startRun();
  }

  aboutToDisappear(): void {
    this.disposed = true;
    this.clearPollTimer();
  }

  @Monitor('appState.headlessGeneration')
  onGenerationChanged(): void {
    // A request for another bookmark superseded this run; restart for the
    // new target (same-bookmark re-requests are idempotent and never bump
    // the generation). Callbacks of the abandoned run self-drop on the
    // stale-generation check.
    this.startRun();
  }

  private clearPollTimer(): void {
    if (this.pollTimer >= 0) {
      clearTimeout(this.pollTimer);
      this.pollTimer = -1;
    }
  }

  private async startRun(): Promise<void> {
    this.clearPollTimer();
    this.runGeneration = this.appState.headlessGeneration;
    this.bookmarkId = this.appState.headlessBookmarkId;
    this.startedAt = Date.now();
    const found = await FlowRepository.get().get(this.bookmarkId);
    if (this.disposed || HeadlessExtractPlanner.isStaleGeneration(this.runGeneration, this.appState.headlessGeneration)) {
      return;
    }
    if (found === undefined) {
      this.appState.finishHeadlessExtract();
      return;
    }
    this.bookmarkUrl = found.url;
    this.bookmarkTitle = found.title;
    if (this.webMounted) {
      try {
        this.webController.loadUrl(this.bookmarkUrl);
      } catch (error) {
        this.webMounted = false;
        this.src = this.bookmarkUrl;
      }
    } else {
      this.src = this.bookmarkUrl;
    }
    hilog.info(0x0000, 'flowpage', 'headless extract start url=%{public}s', this.bookmarkUrl);
    this.scheduleProbe();
  }

  private scheduleProbe(): void {
    this.clearPollTimer();
    this.pollTimer = setTimeout(() => {
      this.pollTimer = -1;
      this.probe().catch((): void => {});
    }, HeadlessExtractPlanner.POLL_INTERVAL_MS);
  }

  private async probe(): Promise<void> {
    let len = -1;
    if (this.webMounted) {
      try {
        const message = await this.webController.runJavaScriptExt(
          'String(document.body ? document.body.innerHTML.length : 0)'
        );
        if (message.getType() === webview.JsMessageType.STRING) {
          const parsed = parseInt(message.getString());
          len = isNaN(parsed) ? -1 : parsed;
        }
      } catch (error) {
        len = -1;
      }
    }
    if (this.disposed || HeadlessExtractPlanner.isStaleGeneration(this.runGeneration, this.appState.headlessGeneration)) {
      return;
    }
    const verdict = HeadlessExtractPlanner.verdictOnProbe(len, Date.now() - this.startedAt);
    if (verdict.extract) {
      hilog.info(0x0000, 'flowpage', 'headless probe ready len=%{public}d elapsed=%{public}d',
        len, Date.now() - this.startedAt);
      this.extract().catch((): void => {});
      return;
    }
    if (verdict.giveUp) {
      this.failRun(len);
      return;
    }
    this.scheduleProbe();
  }

  private async weiboPostText(): Promise<string> {
    if (!this.webMounted) {
      return '';
    }
    try {
      const message = await this.webController.runJavaScriptExt(weiboPostTextScript());
      if (message.getType() === webview.JsMessageType.STRING) {
        return cleanWeiboPostText(message.getString());
      }
    } catch (error) {
      return '';
    }
    return '';
  }

  private async extract(): Promise<void> {
    if (!this.webMounted) {
      this.scheduleProbe();
      return;
    }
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
    const weibo = detectPlatform(this.bookmarkUrl) === PlatformKind.WEIBO;
    // Weibo's raw HTML is a JS shell; read the post body from the rendered
    // DOM instead of letting the generic extractor pick the page frame.
    let postText = '';
    if (weibo) {
      postText = await this.weiboPostText();
    }
    let liveUrl = this.bookmarkUrl;
    try {
      const live = this.webController.getUrl();
      if (live.length > 0) {
        liveUrl = live;
      }
    } catch (error) {
      liveUrl = this.bookmarkUrl;
    }
    // Only dispatch the taskpool extraction when the decoded HTML can pass
    // the usability gate: verdictOnExtract can never write from unusable
    // HTML, and re-parsing it on every poll cycle is pure taskpool churn.
    let article = new ArticleDocument();
    if (postText.length > 0) {
      article = ArticleDocument.fromPlainText(postText);
    } else if (HeadlessExtractPlanner.htmlUsable(html.length)) {
      article = await ArticleExtractService.extractAsync(html, this.bookmarkTitle, liveUrl);
    }
    if (this.disposed || HeadlessExtractPlanner.isStaleGeneration(this.runGeneration, this.appState.headlessGeneration)) {
      return;
    }
    const sourceLength = postText.length > 0 ? postText.length : html.length;
    // Weibo share URLs carry `from` / `#comment` noise, so compare the
    // platform identity instead of the normalized URL.
    const urlMatches = weibo
      ? sameWeiboPage(this.bookmarkUrl, liveUrl)
      : isSameUrl(this.bookmarkUrl, liveUrl);
    const verdict = HeadlessExtractPlanner.verdictOnExtract(
      sourceLength,
      article.blocks.length,
      urlMatches,
      Date.now() - this.startedAt
    );
    if (verdict.write && weibo && postText.length === 0) {
      // No post container means the page is only visitor chrome; writing the
      // frame as the article is exactly the pollution this path must avoid.
      this.failRun(html.length);
      return;
    }
    if (verdict.write) {
      const wrote = await FlowRepository.get().applyWebExtract(this.bookmarkId, article, this.bookmarkTitle);
      if (this.disposed ||
        HeadlessExtractPlanner.isStaleGeneration(this.runGeneration, this.appState.headlessGeneration)) {
        return;
      }
      if (!wrote) {
        // Row turned OFF or vanished mid-run: quiet finish; the empty-state
        // copy already explains the OFF setting.
        hilog.info(0x0000, 'flowpage', 'headless extract refused url=%{public}s', this.bookmarkUrl);
      }
      this.appState.finishHeadlessExtract();
      return;
    }
    if (verdict.giveUp) {
      this.failRun(html.length);
      return;
    }
    this.scheduleProbe();
  }

  private failRun(lastLen: number): void {
    hilog.info(0x0000, 'flowpage', 'headless extract failed url=%{public}s len=%{public}d elapsed=%{public}d',
      this.bookmarkUrl, lastLen, Date.now() - this.startedAt);
    this.appState.toast('没翻出正文，可点「打开原文」手动提取');
    this.appState.finishHeadlessExtract();
  }

  build() {
    Column() {
      if (this.src.length > 0) {
        Web({ src: this.src, controller: this.webController })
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
            this.webMounted = true;
          })
          .onPageEnd((event: OnPageEndEvent) => {
            // Timing datapoint for tuning POLL_INTERVAL_MS / DEADLINE_MS;
            // never a completion signal (challenge pages reload repeatedly).
            hilog.info(0x0000, 'flowpage', 'headless pageEnd url=%{public}s elapsed=%{public}d',
              event.url, Date.now() - this.startedAt);
          })
          .backgroundColor($r('app.color.paper'))
          .opacity(0.01)
          .hitTestBehavior(HitTestMode.None)
          .width('100%')
          .height('100%')
      }
    }
    .width('100%')
    .height('100%')
    .enabled(false)
    .hitTestBehavior(HitTestMode.None)
  }
}
