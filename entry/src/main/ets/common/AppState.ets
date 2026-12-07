import { common, UIExtensionContentSession } from '@kit.AbilityKit';
import { window } from '@kit.ArkUI';
import { Pane } from './Constants';
import { ReadingSeed } from '../model/ReadingEntry';
import { Bookmark } from '../model/Bookmark';

// Full-screen image viewer intent: one value object instead of five parallel
// @Trace fields (image list + index + the bookmark context needed to resolve
// cache paths and share titles).
@ObservedV2
export class ImageViewerRequest {
  @Trace urls: string[] = [];
  @Trace index: number = 0;
  @Trace bookmarkId: string = '';
  @Trace articleUrl: string = '';
  @Trace title: string = '';
}

// Toast action button (e.g. undo): explicit class, not a bare object literal.
export class ToastAction {
  label: string = '';
  run: () => void = () => {};

  static of(label: string, run: () => void): ToastAction {
    const action = new ToastAction();
    action.label = label;
    action.run = run;
    return action;
  }
}

// Full-screen player overlay intent: the embed play page the overlay Web
// loads. title is retained alongside (reader-video decision 12) even though
// the overlay top bar renders the close button only. Only bilibili embeds
// reach the overlay — openVideoBlock routes every other platform to
// openExternal.
@ObservedV2
export class VideoViewerRequest {
  @Trace pageUrl: string = '';
  @Trace title: string = '';
}

@ObservedV2
export class AppState {
  private static instance: AppState | undefined = undefined;

  static get shared(): AppState {
    if (AppState.instance === undefined) {
      AppState.instance = new AppState();
    }
    return AppState.instance;
  }

  @Trace selectedId: string = '';
  @Trace pane: string = Pane.DETAIL;
  @Trace routeTick: number = 0;
  @Trace routeId: string = '';
  @Trace refreshTick: number = 0;
  // Flips once the repository finished init; library surfaces defer their
  // first query until then (cold-start queries used to race the DB open and
  // surfaced as zero counts / an empty tree until the next refresh tick).
  @Trace libraryReady: boolean = false;
  @Trace toastText: string = '';
  // Present only while its toast is showing; a plain toast clears it.
  @Trace toastAction: ToastAction | undefined = undefined;
  @Trace tagFilter: string = '';
  @Trace folderFilter: string = '';
  // Home folder tree session state, hoisted so a phone detail round-trip
  // (NavDestination cover) or a wide rebuild never resets expansion.
  @Trace folderDrawerOpen: boolean = false;
  // >=1000vp: the docked rail is expanded by default; the home ☰ toggles it.
  @Trace sideNavOpen: boolean = true;
  @Trace folderPanelExpandedIds: string[] = [];
  folderPanelScrollY: number = 0;
  // The tree lives in the left rail while bookmark rows live in the stream
  // column, so both components share one selection set from here.
  @Trace selectionMode: boolean = false;
  @Trace selectedBookmarkIds: string[] = [];
  @Trace selectedFolderIds: string[] = [];
  @Trace homeFilter: number = 0;
  @Trace inboxUrl: string = '';
  @Trace showInbox: boolean = false;
  // Bookmark HTML handed over from the share extension or an open-with want;
  // SettingsPage consumes it into the import preview (traced so an
  // already-mounted page reacts without remount).
  @Trace pendingImportHtml: string = '';
  @Trace readingOpen: boolean = false;
  @Trace readingTick: number = 0;
  @Trace readingBackTick: number = 0;
  @Trace readingCanGoBack: boolean = false;
  readingSeed: ReadingSeed = new ReadingSeed();
  // Full-screen folder target page intent: row menu sets both, Index mounts
  // FolderPickerPage via bindContentCover; closing without confirm writes
  // nothing.
  @Trace folderPickOpen: boolean = false;
  @Trace folderPickBookmark: Bookmark = new Bookmark();
  // Full-screen body-image viewer intent: ReaderView publishes the article's
  // image list and the tapped index; Index mounts the viewer above the reading
  // cover. Closing only clears the intent and never touches reader scroll.
  @Trace imageViewerOpen: boolean = false;
  @Trace imageViewer: ImageViewerRequest = new ImageViewerRequest();
  // Full-screen B站 player overlay intent: the video block's embed play page.
  // openVideoBlock routes only bilibili here; every other platform goes to
  // openExternal.
  @Trace videoViewerOpen: boolean = false;
  @Trace videoViewer: VideoViewerRequest = new VideoViewerRequest();
  // Freeform window chrome, wired by EntryAbility from window decor events;
  // the title strip and the three-button avoidance consume them.
  @Trace freeWindow: boolean = false;
  @Trace windowStatus: window.WindowStatusType = window.WindowStatusType.UNDEFINED;
  // Sunk window-button rect relative to the window's top-right corner.
  @Trace titleButtonRight: number = 0;
  @Trace titleButtonWidth: number = 0;
  // Stream count mirrors written by StreamHome.load() (single writer: the
  // stream loader); the freeform title strip renders the same
  // "N 条 · 今天收下 N 条" status from these.
  @Trace streamLoading: boolean = true;
  @Trace streamTotal: number = 0;
  @Trace streamTodayCount: number = 0;
  // Ability contexts are published once at startup so pages never cast getContext().
  abilityContext: common.UIAbilityContext | undefined = undefined;
  // The share detail page must end its session via result codes; destroying the
  // extension context leaves the share panel waiting until its own timeout.
  shareSession: UIExtensionContentSession | undefined = undefined;
  private routePending: boolean = false;

  notifyChanged(): void {
    this.refreshTick = this.refreshTick + 1;
  }

  openReading(seed: ReadingSeed): void {
    this.readingSeed = seed;
    this.readingCanGoBack = false;
    this.readingTick = this.readingTick + 1;
    this.readingOpen = true;
  }

  closeReading(): void {
    this.readingOpen = false;
    this.readingCanGoBack = false;
    this.readingSeed = new ReadingSeed();
  }

  requestReadingBack(): void {
    this.readingBackTick = this.readingBackTick + 1;
  }

  openInbox(url: string): void {
    this.inboxUrl = url;
    this.showInbox = true;
  }

  closeInbox(): void {
    this.showInbox = false;
    this.inboxUrl = '';
  }

  select(id: string): void {
    this.selectedId = id;
    this.pane = Pane.DETAIL;
  }

  openBookmark(id: string): void {
    this.selectedId = id;
    this.pane = Pane.DETAIL;
    this.routeId = id;
    this.routePending = true;
    this.routeTick = this.routeTick + 1;
  }

  hasPendingRoute(): boolean {
    return this.routePending;
  }

  consumeRoute(): string {
    if (!this.routePending) {
      return '';
    }
    this.routePending = false;
    return this.routeId;
  }

  goPane(pane: string): void {
    this.pane = pane;
  }

  rowSelectionCount(): number {
    return this.selectedBookmarkIds.length + this.selectedFolderIds.length;
  }

  isBookmarkSelected(id: string): boolean {
    return this.selectedBookmarkIds.indexOf(id) >= 0;
  }

  isFolderSelected(id: string): boolean {
    return this.selectedFolderIds.indexOf(id) >= 0;
  }

  toggleBookmarkSelected(id: string): void {
    const next = this.selectedBookmarkIds.slice();
    const index = next.indexOf(id);
    if (index >= 0) {
      next.splice(index, 1);
    } else {
      next.push(id);
    }
    this.selectedBookmarkIds = next;
    this.selectionMode = this.rowSelectionCount() > 0;
  }

  toggleFolderSelected(id: string): void {
    const next = this.selectedFolderIds.slice();
    const index = next.indexOf(id);
    if (index >= 0) {
      next.splice(index, 1);
    } else {
      next.push(id);
    }
    this.selectedFolderIds = next;
    this.selectionMode = this.rowSelectionCount() > 0;
  }

  beginRowSelection(id: string): void {
    this.selectionMode = true;
    if (!this.isBookmarkSelected(id)) {
      this.selectedBookmarkIds = this.selectedBookmarkIds.concat([id]);
    }
  }

  setBookmarkSelection(ids: string[]): void {
    this.selectedBookmarkIds = ids;
    this.selectionMode = this.rowSelectionCount() > 0;
  }

  pruneBookmarkSelection(liveIds: string[]): void {
    const next = this.selectedBookmarkIds.filter((one: string): boolean => liveIds.indexOf(one) >= 0);
    if (next.length !== this.selectedBookmarkIds.length) {
      this.selectedBookmarkIds = next;
      this.selectionMode = this.rowSelectionCount() > 0;
    }
  }

  pruneFolderSelection(liveIds: string[]): void {
    const next = this.selectedFolderIds.filter((one: string): boolean => liveIds.indexOf(one) >= 0);
    if (next.length !== this.selectedFolderIds.length) {
      this.selectedFolderIds = next;
      this.selectionMode = this.rowSelectionCount() > 0;
    }
  }

  clearRowSelection(): void {
    this.selectionMode = false;
    this.selectedBookmarkIds = [];
    this.selectedFolderIds = [];
  }

  clearSelection(): void {
    this.selectedId = '';
  }

  // A stale timeout from a previous toast must be cancelled on supersede:
  // the text-equality guard cannot tell two same-text toasts apart, so the
  // old timer would cut the new toast (and its undo chip) short.
  private toastTimer: number = -1;

  private clearToastTimer(): void {
    if (this.toastTimer >= 0) {
      clearTimeout(this.toastTimer);
      this.toastTimer = -1;
    }
  }

  toast(text: string): void {
    this.clearToastTimer();
    this.toastText = text;
    this.toastAction = undefined;
    this.toastTimer = setTimeout(() => {
      this.toastTimer = -1;
      if (this.toastText === text) {
        this.toastText = '';
      }
    }, 2400);
  }

  // Action toasts (undo) outlive plain ones so the button stays reachable.
  toastWithAction(text: string, action: ToastAction): void {
    this.clearToastTimer();
    this.toastText = text;
    this.toastAction = action;
    this.toastTimer = setTimeout(() => {
      this.toastTimer = -1;
      if (this.toastText === text) {
        this.toastText = '';
        this.toastAction = undefined;
      }
    }, 5000);
  }

  runToastAction(): void {
    this.clearToastTimer();
    const action = this.toastAction;
    this.toastText = '';
    this.toastAction = undefined;
    if (action !== undefined) {
      action.run();
    }
  }

  // One-tap body extraction (design.md D2/D5): entry points record the target
  // bookmark and open the reading layer; ReadingShell loads that URL in its
  // visible Web, polls readiness and extracts in that same instance. It is a
  // single foreground marker, so no generation guard is needed.
  @Trace extractPendingBookmarkId: string = '';

  requestOpenAndExtract(bookmarkId: string): void {
    if (bookmarkId.length === 0) {
      return;
    }
    this.extractPendingBookmarkId = bookmarkId;
  }

  isExtractPending(bookmarkId: string): boolean {
    return bookmarkId.length > 0 && this.extractPendingBookmarkId === bookmarkId;
  }

  finishExtract(): void {
    this.extractPendingBookmarkId = '';
  }

  openImageViewer(urls: string[], index: number, bookmarkId: string, articleUrl: string,
    title: string): void {
    if (urls.length === 0) {
      return;
    }
    const safeIndex = Math.max(0, Math.min(index, urls.length - 1));
    this.imageViewer.urls = urls;
    this.imageViewer.index = safeIndex;
    this.imageViewer.bookmarkId = bookmarkId;
    this.imageViewer.articleUrl = articleUrl;
    this.imageViewer.title = title;
    this.imageViewerOpen = true;
  }

  closeImageViewer(): void {
    this.imageViewerOpen = false;
  }

  openVideo(pageUrl: string, title: string): void {
    if (pageUrl.length === 0) {
      return;
    }
    this.videoViewer.pageUrl = pageUrl;
    this.videoViewer.title = title;
    this.videoViewerOpen = true;
  }

  closeVideo(): void {
    this.videoViewerOpen = false;
  }
}
