import { WebNetErrorList, webview } from '@kit.ArkWeb';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { VideoViewerRequest } from '../common/AppState';
import { DESKTOP_UA } from '../common/HttpHeaders';
import { documentStartScripts } from '../common/WebDocument';

// Full-screen B站 player overlay: one ArkWeb instance loading the embed
// player page. Desktop UA only — player.bilibili.com redirects UAs carrying
// mobile identifiers to the mobile web shell, which has no embed layout
// worth taking. zoom stays off so player gestures never zoom the page.
@ComponentV2
export struct VideoViewer {
  @Param request: VideoViewerRequest = new VideoViewerRequest();
  @Event onClose: () => void = () => {};

  @Local loading: boolean = true;
  @Local failed: boolean = false;
  private webController: webview.WebviewController = new webview.WebviewController();
  private webMounted: boolean = false;

  aboutToDisappear(): void {
    this.recyclePlayback();
  }

  // Single playing instance: the cover unmounts on close, and the controller
  // must pause media (onInactive) and halt any in-flight navigation (stop)
  // before the Web goes away. Both calls throw once the controller has
  // detached, which is the harmless end state.
  private recyclePlayback(): void {
    if (!this.webMounted) {
      return;
    }
    try {
      this.webController.onInactive();
      this.webController.stop();
    } catch (error) {
      // Controller already detached; nothing left to recycle.
    }
  }

  private retry(): void {
    if (this.request.pageUrl.length === 0 || !this.webMounted) {
      return;
    }
    this.loading = true;
    this.failed = false;
    try {
      this.webController.loadUrl(this.request.pageUrl);
    } catch (error) {
      this.loading = false;
      this.failed = true;
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      // The player page must be the initial src: a loadUrl() issued from
      // onControllerAttached is silently dropped (superseded by the src
      // navigation) and the Web stays on about:blank — measured on device.
      Web({ src: this.request.pageUrl, controller: this.webController })
        .javaScriptAccess(true)
        .domStorageAccess(true)
        .fileAccess(false)
        .zoomAccess(false)
        .darkMode(WebDarkMode.Auto)
        .forceDarkAccess(false)
        .mediaPlayGestureAccess(true)
        .multiWindowAccess(false)
        .javaScriptOnDocumentStart(documentStartScripts())
        .onControllerAttached(() => {
          this.webMounted = true;
          // The controller form of the UA override applies before the src
          // navigation starts; the deprecated userAgent attribute races it.
          // Desktop UA only — player.bilibili.com redirects UAs carrying
          // mobile identifiers to the mobile web shell, which has no embed
          // layout worth taking.
          try {
            this.webController.setCustomUserAgent(DESKTOP_UA);
          } catch (error) {
            hilog.error(0x0000, 'flowpage', 'video viewer set UA failed: %{public}s', `${error}`);
          }
        })
        .onPageBegin(() => {
          this.loading = true;
        })
        .onPageEnd(() => {
          this.loading = false;
        })
        .onErrorReceive((event: OnErrorReceiveEvent) => {
          if (!event.request.isMainFrame()) {
            return;
          }
          const code = event.error.getErrorCode();
          if (code !== WebNetErrorList.NET_OK && code !== WebNetErrorList.ERR_ABORTED) {
            this.loading = false;
            this.failed = true;
          }
        })
        .onHttpErrorReceive((event: OnHttpErrorReceiveEvent) => {
          if (event.request.isMainFrame() && event.response.getResponseCode() >= 400) {
            this.loading = false;
            this.failed = true;
          }
        })

      Row() {
        Row() {
          SymbolGlyph($r('sys.symbol.xmark'))
            .fontSize(20)
            .fontColor([$r('app.color.inverse_ink')])
        }
        .width(40)
        .height(40)
        .justifyContent(FlexAlign.Center)
        .borderRadius(20)
        .backgroundColor($r('app.color.viewer_scrim_soft'))
        .responseRegion({ x: -6, y: -6, width: 52, height: 52 })
        .accessibilityText('关闭视频')
        .onClick(() => {
          this.onClose();
        })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 12 })
      .hitTestBehavior(HitTestMode.Transparent)

      if (this.loading) {
        Text('正在打开播放器…')
          .fontSize(14)
          .fontColor($r('app.color.inverse_ink'))
          .backgroundColor($r('app.color.viewer_scrim'))
          .borderRadius(999)
          .padding({ left: 14, right: 14, top: 7, bottom: 7 })
          .position({ x: '50%', y: '50%' })
          .translate({ x: '-50%', y: '-50%' })
          .hitTestBehavior(HitTestMode.None)
      }

      if (this.failed) {
        Column({ space: 6 }) {
          Text('播放器未能加载')
            .fontSize(14)
            .fontColor($r('app.color.inverse_ink'))
          Text('点按重试')
            .fontSize(12)
            .fontColor($r('app.color.inverse_ink'))
            .opacity(0.7)
        }
        .backgroundColor($r('app.color.viewer_scrim'))
        .borderRadius(999)
        .padding({ left: 18, right: 18, top: 10, bottom: 10 })
        .position({ x: '50%', y: '50%' })
        .translate({ x: '-50%', y: '-50%' })
        .onClick(() => {
          this.retry();
        })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor($r('app.color.viewer_background'))
  }
}
