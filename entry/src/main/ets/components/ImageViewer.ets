import { common } from '@kit.AbilityKit';
import { fileUri } from '@kit.CoreFileKit';
import { photoAccessHelper } from '@kit.MediaLibraryKit';
import { ImageViewerRequest } from '../common/AppState';
import { ShareOut } from '../common/ShareOut';
import { ReaderImageCache } from '../core/service/ReaderImageCache';

const MIN_SCALE: number = 1;
const MAX_SCALE: number = 4;
const SWIPE_SWITCH_THRESHOLD: number = 80;
const HINT_MS: number = 1800;

@ComponentV2
export struct ImageViewer {
  @Param request: ImageViewerRequest = new ImageViewerRequest();
  @Event onClose: () => void = () => {};

  @Local current: number = 0;
  @Local path: string = '';
  @Local loading: boolean = true;
  @Local failed: boolean = false;
  @Local ratio: number = 0;
  @Local zoom: number = 1;
  @Local offsetX: number = 0;
  @Local offsetY: number = 0;
  @Local showActions: boolean = false;
  @Local hint: string = '';
  private ctx: common.Context | undefined = undefined;
  private baseScale: number = 1;
  private dragX: number = 0;
  private hintTimer: number = -1;
  private disposed: boolean = false;
  private scroller: Scroller = new Scroller();

  aboutToAppear(): void {
    this.ctx = getContext(this);
    this.current = Math.max(0, Math.min(this.request.index, Math.max(0, this.request.urls.length - 1)));
    this.loadCurrent();
  }

  aboutToDisappear(): void {
    this.disposed = true;
    if (this.hintTimer >= 0) {
      clearTimeout(this.hintTimer);
      this.hintTimer = -1;
    }
  }

  @Monitor('current')
  onCurrentChanged(): void {
    this.loadCurrent();
  }

  private ownerId(): string {
    return this.request.bookmarkId.length > 0 ? this.request.bookmarkId : ReaderImageCache.TEMP_OWNER;
  }

  private currentUrl(): string {
    return this.current >= 0 && this.current < this.request.urls.length ? this.request.urls[this.current] : '';
  }

  private loadCurrent(force: boolean = false): void {
    this.path = '';
    this.ratio = 0;
    this.loading = true;
    this.failed = false;
    this.zoom = 1;
    this.baseScale = 1;
    this.offsetX = 0;
    this.offsetY = 0;
    const url = this.currentUrl();
    if (url.length === 0 || this.ctx === undefined) {
      this.loading = false;
      this.failed = true;
      return;
    }
    const cached = ReaderImageCache.cachedPath(this.ctx, this.ownerId(), url);
    if (cached.length > 0) {
      this.applyPath(cached);
      return;
    }
    ReaderImageCache.request(this.ctx, this.ownerId(), this.request.articleUrl, url,
      (path: string): void => {
        this.applyPath(path);
      },
      (): void => {
        if (this.disposed) {
          return;
        }
        this.loading = false;
        this.failed = true;
      },
      force);
  }

  private applyPath(path: string): void {
    if (this.disposed) {
      return;
    }
    this.path = path;
    this.loading = false;
    this.failed = false;
    this.ratio = ReaderImageCache.naturalRatio(path);
  }

  private displayRatio(): number {
    return this.ratio > 0 ? this.ratio : 1.5;
  }

  private go(delta: number): void {
    const next = this.current + delta;
    if (next < 0 || next >= this.request.urls.length) {
      return;
    }
    this.current = next;
  }

  private showHint(text: string): void {
    if (this.hintTimer >= 0) {
      clearTimeout(this.hintTimer);
    }
    this.hint = text;
    this.hintTimer = setTimeout(() => {
      this.hintTimer = -1;
      if (!this.disposed) {
        this.hint = '';
      }
    }, HINT_MS);
  }

  private toggleZoom(): void {
    if (this.zoom > MIN_SCALE) {
      this.zoom = MIN_SCALE;
      this.offsetX = 0;
      this.offsetY = 0;
    } else {
      this.zoom = 2;
    }
    this.baseScale = this.zoom;
  }

  private saveToAlbum(): void {
    this.showActions = false;
    if (this.path.length === 0) {
      return;
    }
    const context = getContext(this);
    const dot = this.path.lastIndexOf('.');
    const extension = dot >= 0 ? this.path.substring(dot + 1).toLowerCase() : 'jpg';
    const config: photoAccessHelper.PhotoCreationConfig = {
      title: `flowpage-${Date.now()}`,
      fileNameExtension: extension,
      photoType: photoAccessHelper.PhotoType.IMAGE
    };
    const sourceUri = fileUri.getUriFromPath(this.path);
    photoAccessHelper.getPhotoAccessHelper(context)
      .showAssetsCreationDialog([sourceUri], [config])
      .then((created: string[]): void => {
        if (this.disposed) {
          return;
        }
        this.showHint(created.length > 0 ? '已保存到相册' : '已取消');
      })
      .catch((): void => {
        if (!this.disposed) {
          this.showHint('保存失败');
        }
      });
  }

  private shareImage(): void {
    this.showActions = false;
    if (this.path.length === 0) {
      return;
    }
    const launched = ShareOut.shareImage(this.path, this.request.title, () => {
      if (!this.disposed) {
        this.showHint('分享面板拉起失败');
      }
    });
    if (!launched) {
      this.showHint('分享面板拉起失败');
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Column() {
        if (this.loading) {
          Text('正在打开图片…')
            .fontSize(14)
            .fontColor($r('app.color.inverse_ink'))
        } else if (this.failed || this.path.length === 0) {
          Column({ space: 8 }) {
            Text('图片未能加载')
              .fontSize(14)
              .fontColor($r('app.color.inverse_ink'))
            Text('点按重试')
              .fontSize(12)
              .fontColor($r('app.color.inverse_ink'))
              .opacity(0.7)
          }
          .onClick(() => {
            this.loadCurrent(true);
          })
        } else {
          Scroll(this.scroller) {
            Image(ReaderImageCache.fileUri(this.path))
              .width('100%')
              .aspectRatio(this.displayRatio())
              .objectFit(ImageFit.Contain)
              .scale({ x: this.zoom, y: this.zoom })
              .translate({ x: this.offsetX, y: this.offsetY })
              .draggable(false)
              .gesture(
                GestureGroup(GestureMode.Parallel,
                  PinchGesture()
                    .onActionStart(() => {
                      this.baseScale = this.zoom;
                    })
                    .onActionUpdate((event: GestureEvent) => {
                      const next = this.baseScale * event.scale;
                      this.zoom = Math.max(MIN_SCALE, Math.min(MAX_SCALE, next));
                    })
                    .onActionEnd(() => {
                      this.baseScale = this.zoom;
                      if (this.zoom <= MIN_SCALE) {
                        this.zoom = MIN_SCALE;
                        this.offsetX = 0;
                        this.offsetY = 0;
                      }
                    }),
                  PanGesture()
                    .onActionStart(() => {
                      this.dragX = 0;
                    })
                    .onActionUpdate((event: GestureEvent) => {
                      this.dragX = event.offsetX;
                      if (this.zoom > MIN_SCALE) {
                        this.offsetX = event.offsetX;
                        this.offsetY = event.offsetY;
                      }
                    })
                    .onActionEnd(() => {
                      if (this.zoom <= MIN_SCALE && Math.abs(this.dragX) > SWIPE_SWITCH_THRESHOLD) {
                        this.go(this.dragX < 0 ? 1 : -1);
                      }
                      this.dragX = 0;
                      if (this.zoom <= MIN_SCALE) {
                        this.offsetX = 0;
                        this.offsetY = 0;
                      }
                    }),
                  TapGesture({ count: 2 })
                    .onAction(() => {
                      this.toggleZoom();
                    }),
                  LongPressGesture()
                    .onAction(() => {
                      this.showActions = true;
                    })
                )
              )
          }
          .width('100%')
          .height('100%')
          .align(Alignment.Center)
          .scrollBar(BarState.Off)
          .enableScrollInteraction(this.zoom <= MIN_SCALE)
        }
      }
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)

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
        .accessibilityText('关闭图片')
        .onClick(() => {
          this.onClose();
        })
        Blank()
        if (this.request.urls.length > 1) {
          Text(`${this.current + 1} / ${this.request.urls.length}`)
            .fontSize(13)
            .fontColor($r('app.color.inverse_ink'))
            .backgroundColor($r('app.color.viewer_scrim_soft'))
            .borderRadius(999)
            .padding({ left: 10, right: 10, top: 4, bottom: 4 })
        }
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 12 })
      .hitTestBehavior(HitTestMode.Transparent)

      if (this.showActions) {
        Row({ space: 12 }) {
          Text('保存到相册')
            .fontSize(14)
            .fontColor($r('app.color.inverse_ink'))
            .padding({ left: 16, right: 16, top: 10, bottom: 10 })
            .backgroundColor($r('app.color.viewer_scrim'))
            .borderRadius(999)
            .responseRegion({ x: 0, y: -4, width: '100%', height: 48 })
            .accessibilityText('保存到相册')
            .onClick(() => {
              this.saveToAlbum();
            })
          Text('分享')
            .fontSize(14)
            .fontColor($r('app.color.inverse_ink'))
            .padding({ left: 16, right: 16, top: 10, bottom: 10 })
            .backgroundColor($r('app.color.viewer_scrim'))
            .borderRadius(999)
            .responseRegion({ x: 0, y: -4, width: '100%', height: 48 })
            .accessibilityText('分享图片')
            .onClick(() => {
              this.shareImage();
            })
          Text('取消')
            .fontSize(14)
            .fontColor($r('app.color.inverse_ink'))
            .padding({ left: 16, right: 16, top: 10, bottom: 10 })
            .backgroundColor($r('app.color.viewer_scrim'))
            .borderRadius(999)
            .responseRegion({ x: 0, y: -4, width: '100%', height: 48 })
            .accessibilityText('取消')
            .onClick(() => {
              this.showActions = false;
            })
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .alignItems(VerticalAlign.Bottom)
        .padding({ bottom: 48 })
        .backgroundColor($r('app.color.viewer_scrim_strong'))
        .onClick(() => {
          this.showActions = false;
        })
      }

      if (this.hint.length > 0) {
        Text(this.hint)
          .fontSize(13)
          .fontColor($r('app.color.inverse_ink'))
          .backgroundColor($r('app.color.viewer_scrim'))
          .borderRadius(999)
          .padding({ left: 14, right: 14, top: 7, bottom: 7 })
          .position({ x: '50%', y: '88%' })
          .translate({ x: '-50%' })
          .hitTestBehavior(HitTestMode.None)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor($r('app.color.viewer_background'))
  }
}
