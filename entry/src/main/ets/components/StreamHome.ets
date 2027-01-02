import { KeyCode } from '@kit.InputKit';
import { unifiedDataChannel, uniformTypeDescriptor } from '@kit.ArkData';
import { Bookmark } from '../model/Bookmark';
import {
  BOOKMARK_SORT_OPTIONS,
  BookmarkPage,
  BookmarkQuery,
  BookmarkSort,
  BookmarkSortOption,
  sortLabelOf
} from '../model/BookmarkQuery';
import { AppState, ToastAction } from '../common/AppState';
import { BookmarkSource, ReadState, StreamFilter } from '../common/Constants';
import { FolderDragSession } from '../common/FolderDragSession';
import { extractAllUrls } from '../common/UrlUtil';
import { ShareLink, ShareOut } from '../common/ShareOut';
import { StreamSortSettings } from '../common/StreamSortSettings';
import { LibrarySummary, BatchImpact, BatchOutcome, FlowRepository } from '../repository/FlowRepository';
import { BookmarkRow } from './BookmarkRow';
import { FolderPicker } from './FolderPicker';
import { PageHeader } from './PageHeader';
import { SubtitleStatus } from './SubtitleStatus';

// Filter switching lives in the library sidebar smart views only; the home
// body has no chip row (real-device feedback revision, task 7.1).

const PAGE_SIZE: number = 50;
const LETTER_INDEX: string[] = [
  'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M',
  'N', 'O', 'P', 'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z', '#'
];

class GroupEntry {
  bookmark: Bookmark = new Bookmark();
  index: number = 0;
}

class BookmarkGroup {
  initial: string = '';
  // Built from every row's rowKey so ForEach rebuilds the group when any inner
  // row's visible fields change, not just the first row.
  signature: string = '';
  items: GroupEntry[] = [];
}

// Sort menu row: manual hover/press feedback plus a checkmark for the active
// mode (stateStyles leaves pressed backgrounds stuck on plain rows).
@ComponentV2
struct SortMenuRow {
  @Param value: number = 0;
  @Param label: string = '';
  @Param selected: boolean = false;
  @Event onPick: (value: number) => void = (value: number) => {};
  @Local hovered: boolean = false;
  @Local pressed: boolean = false;

  build() {
    Row({ space: 8 }) {
      Text(this.label)
        .fontSize(14)
        .fontColor($r('app.color.ink'))
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .layoutWeight(1)
      if (this.selected) {
        SymbolGlyph($r('sys.symbol.checkmark'))
          .fontSize(16)
          .fontColor([$r('app.color.ink')])
      }
    }
    .width('100%')
    .height(44)
    .padding({ left: 10, right: 10 })
    .borderRadius(8)
    .backgroundColor(this.pressed || this.hovered ? $r('app.color.surface_alt') : Color.Transparent)
    .onHover((isHover: boolean) => {
      this.hovered = isHover;
    })
    .onTouch((event: TouchEvent) => {
      if (event.type === TouchType.Down) {
        this.pressed = true;
      } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
        this.pressed = false;
      }
    })
    .accessibilityText(this.label)
    .focusable(true)
    .onClick(() => this.onPick(this.value))
    .onKeyEvent((event: KeyEvent) => {
      if (event.type === KeyType.Down &&
        (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
        this.onPick(this.value);
      }
    })
  }
}

// Single-column row of the row action popup. Manual hover/press feedback per
// the interaction-feedback spec (stateStyles leaves pressed bg stuck).
@ComponentV2
struct MenuRow {
  @Param label: string = '';
  @Param danger: boolean = false;
  @Event onTap: () => void = () => {};
  @Local hovered: boolean = false;
  @Local pressed: boolean = false;

  build() {
    Row() {
      Text(this.label)
        .fontSize(14)
        .fontColor(this.danger ? $r('app.color.danger') : $r('app.color.ink'))
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .layoutWeight(1)
    }
    .width('100%')
    .height(44)
    .padding({ left: 10, right: 10 })
    .borderRadius(8)
    .backgroundColor(this.pressed || this.hovered ? $r('app.color.surface_alt') : Color.Transparent)
    .onHover((isHover: boolean) => {
      this.hovered = isHover;
    })
    .onTouch((event: TouchEvent) => {
      if (event.type === TouchType.Down) {
        this.pressed = true;
      } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
        this.pressed = false;
      }
    })
    .accessibilityText(this.label)
    .focusable(true)
    .onClick(() => this.onTap())
    .onKeyEvent((event: KeyEvent) => {
      if (event.type === KeyType.Down &&
        (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
        this.onTap();
      }
    })
  }
}

@ComponentV2
export struct StreamHome {
  @Param isWide: boolean = false;
  @Param folderDocked: boolean = false;
  @Param refreshKey: number = 0;
  // Extra bottom inset for the floating tab bar; only non-zero on the phone
  // shell while the bar is visible (batch mode swaps the bar for the action
  // bar, so the reserve drops to 0 then).
  @Param bottomReserve: number = 0;
  @Event onOpen: (id: string) => void = (id: string) => {};
  @Event onCompose: () => void = () => {};
  @Event onOpenPane: (pane: string) => void = (pane: string) => {};

  @Local appState: AppState = AppState.shared;
  @Local filtered: Bookmark[] = [];
  @Local summary: LibrarySummary = new LibrarySummary();
  @Local keyword: string = '';
  @Local sort: number = BookmarkSort.CREATED_DESC;
  @Local folderLabel: string = '';
  @Local loading: boolean = true;
  @Local hasMore: boolean = false;
  @Local loadingMore: boolean = false;
  @Local todayCount: number = 0;
  @Local focusIndex: number = 0;
  @Local batchMoveOpen: boolean = false;
  @Local actionTarget: Bookmark = new Bookmark();
  @Local showActions: boolean = false;
  @Local dragSession: FolderDragSession = FolderDragSession.shared;
  // Manual hover/press feedback: stateStyles sticks on plain text/glyph
  // components after the pointer leaves, so each interactive surface tracks
  // its own transient state here.
  @Local hamburgerHovered: boolean = false;
  @Local hamburgerPressed: boolean = false;
  @Local sortHovered: boolean = false;
  @Local sortPressed: boolean = false;
  @Local showSortMenu: boolean = false;
  @Local listOffset: number = 0;
  @Local initialCounts: Map<string, number> = new Map<string, number>();
  @Local batchHovered: boolean = false;
  @Local batchPressed: boolean = false;
  @Local bodyHits: Map<string, string> = new Map<string, string>();
  @Local composeHovered: boolean = false;
  @Local composePressed: boolean = false;
  @Local clearTagHovered: boolean = false;
  @Local clearTagPressed: boolean = false;
  @Local clearFolderHovered: boolean = false;
  @Local clearFolderPressed: boolean = false;
  private batchBusy: boolean = false;
  private searchTimer: number = -1;
  private loadGeneration: number = 0;
  private pendingReload: boolean = false;
  // One-to-one List binding for closeAllSwipeActions(): collapsing the
  // revealed area after the share button fires needs the ListScroller API,
  // plain Scroller has no swipe control.
  private streamScroller: ListScroller = new ListScroller();

  aboutToAppear(): void {
    StreamSortSettings.shared.load(getContext(this));
    this.sort = StreamSortSettings.shared.sort;
    this.load();
  }

  aboutToDisappear(): void {
    if (this.searchTimer >= 0) {
      clearTimeout(this.searchTimer);
    }
    ShareOut.dismiss();
  }

  @Monitor('appState.refreshTick')
  onLibraryChanged(): void {
    if (this.dragSession.active) {
      this.pendingReload = true;
      return;
    }
    this.load();
  }

  @Monitor('dragSession.active')
  onDragSessionChanged(): void {
    if (!this.dragSession.active && this.pendingReload) {
      this.pendingReload = false;
      this.load();
    }
  }

  @Monitor('appState.tagFilter')
  onTagFilterChanged(): void {
    this.exitSelection();
    this.load();
  }

  // homeFilter lives on AppState: the sidebar smart views and the stream
  // chips share one source of truth, so any write reloads the list here.
  @Monitor('appState.homeFilter')
  onHomeFilterChanged(): void {
    this.exitSelection();
    this.showActions = false;
    this.load();
  }

  @Monitor('appState.folderFilter')
  onFolderFilterChanged(): void {
    this.exitSelection();
    this.load();
  }

  @Monitor('appState.selectionMode')
  onRowSelectionModeChanged(): void {
    if (!this.appState.selectionMode) {
      this.batchMoveOpen = false;
    }
  }

  @Monitor('refreshKey')
  onExternalRefresh(): void {
    this.load();
  }

  private currentQuery(): BookmarkQuery {
    const query = new BookmarkQuery();
    query.filter = this.appState.homeFilter;
    query.tag = this.appState.tagFilter;
    query.keyword = this.keyword;
    query.sort = this.sort;
    // Direct-membership folder filter: subfolder bookmarks are reached by
    // drilling into their own folder rows, not by expanding the subtree here.
    query.folderId = this.appState.folderFilter;
    return query;
  }

  private async load(): Promise<void> {
    this.loadGeneration = this.loadGeneration + 1;
    const generation = this.loadGeneration;
    const repo = FlowRepository.get();
    this.loading = true;
    this.appState.streamLoading = true;
    try {
      if (this.appState.folderFilter.length > 0) {
        const folder = await repo.getFolder(this.appState.folderFilter);
        this.folderLabel = folder !== undefined ? folder.name : '';
      } else {
        this.folderLabel = '';
      }
      const query = this.currentQuery();
      const page = await repo.queryPage(query, 0, PAGE_SIZE);
      if (generation !== this.loadGeneration) {
        return;
      }
      const counts = this.sort === BookmarkSort.TITLE_ASC
        ? await repo.listInitialCounts(query)
        : new Map<string, number>();
      if (generation !== this.loadGeneration) {
        return;
      }
      this.applyPage(page);
      this.listOffset = 0;
      this.initialCounts = counts;
      if (this.appState.selectionMode && this.appState.rowSelectionCount() === 0) {
        this.appState.clearRowSelection();
      }
      if (this.showActions && !this.containsId(page.items, this.actionTarget.id)) {
        this.showActions = false;
      }
      const summary = await repo.summary();
      if (generation !== this.loadGeneration) {
        return;
      }
      this.summary = summary;
      this.appState.streamTotal = summary.total;
      const todayCount = await repo.countToday();
      if (generation !== this.loadGeneration) {
        return;
      }
      this.todayCount = todayCount;
      this.appState.streamTodayCount = todayCount;
    } catch (error) {
      if (generation === this.loadGeneration) {
        AppState.shared.toast('没有读到本地数据');
      }
    } finally {
      if (generation === this.loadGeneration) {
        this.loading = false;
        this.appState.streamLoading = false;
      }
    }
  }

  private async loadMore(): Promise<void> {
    if (!this.hasMore || this.loadingMore || this.loading) {
      return;
    }
    this.loadingMore = true;
    const generation = this.loadGeneration;
    const base = this.filtered;
    try {
      const page = await FlowRepository.get().queryPage(this.currentQuery(), this.listOffset + base.length, PAGE_SIZE);
      if (generation !== this.loadGeneration || this.filtered !== base) {
        return;
      }
      const next = this.filtered.slice();
      for (let i = 0; i < page.items.length; i++) {
        next.push(page.items[i]);
      }
      this.filtered = next;
      const mergedHits = new Map<string, string>();
      this.bodyHits.forEach((value: string, key: string): void => {
        mergedHits.set(key, value);
      });
      page.bodyHits.forEach((value: string, key: string): void => {
        mergedHits.set(key, value);
      });
      this.bodyHits = mergedHits;
      this.hasMore = page.hasMore;
    } catch (error) {
      if (generation === this.loadGeneration) {
        AppState.shared.toast('没有读到更多数据');
      }
    } finally {
      this.loadingMore = false;
    }
  }

  private onKeywordChange(value: string): void {
    this.keyword = value;
    this.exitSelection();
    this.showActions = false;
    if (this.searchTimer >= 0) {
      clearTimeout(this.searchTimer);
    }
    this.searchTimer = setTimeout(() => {
      this.load();
    }, 120);
  }

  private containsId(items: Bookmark[], id: string): boolean {
    for (let i = 0; i < items.length; i++) {
      if (items[i].id === id) {
        return true;
      }
    }
    return false;
  }

  private bodySnippetOf(id: string): string {
    const snippet = this.bodyHits.get(id);
    return snippet !== undefined ? snippet : '';
  }

  private rowKey(item: Bookmark): string {
    return `${item.id}:${item.rev}:${item.updatedAt}:${this.bodySnippetOf(item.id)}`;
  }

  private pruneSelection(items: Bookmark[]): void {
    const live: string[] = [];
    for (let i = 0; i < items.length; i++) {
      live.push(items[i].id);
    }
    this.appState.pruneBookmarkSelection(live);
  }

  private isChecked(id: string): boolean {
    return this.appState.isBookmarkSelected(id);
  }

  private selectedCount(): number {
    return this.appState.rowSelectionCount();
  }

  private toggleSelect(id: string): void {
    this.appState.toggleBookmarkSelected(id);
  }

  private toggleSelectionMode(): void {
    if (this.appState.selectionMode) {
      this.exitSelection();
      return;
    }
    this.appState.selectionMode = true;
    this.showActions = false;
  }

  private enterSelection(id: string): void {
    this.showActions = false;
    this.appState.beginRowSelection(id);
  }

  private exitSelection(): void {
    this.appState.clearRowSelection();
    this.batchMoveOpen = false;
  }

  private finishActions(): void {
    this.showActions = false;
    this.exitSelection();
  }

  private selectAllLoaded(): void {
    if (this.appState.selectedBookmarkIds.length === this.filtered.length) {
      this.appState.selectedBookmarkIds = [];
      this.appState.selectionMode = this.appState.rowSelectionCount() > 0;
      return;
    }
    const next: string[] = [];
    for (let i = 0; i < this.filtered.length; i++) {
      next.push(this.filtered[i].id);
    }
    this.appState.setBookmarkSelection(next);
  }

  private requestActions(id: string): void {
    for (let i = 0; i < this.filtered.length; i++) {
      if (this.filtered[i].id === id) {
        this.actionTarget = this.filtered[i];
        this.showActions = true;
        return;
      }
    }
  }

  private allSelectedMatch(match: (item: Bookmark) => boolean): boolean {
    return this.appState.selectedBookmarkIds.length > 0 &&
      this.countSelectedMatch(match) === this.appState.selectedBookmarkIds.length;
  }

  private anySelectedMatch(match: (item: Bookmark) => boolean): boolean {
    return this.countSelectedMatch(match) > 0;
  }

  private countSelectedMatch(match: (item: Bookmark) => boolean): number {
    let count = 0;
    for (let i = 0; i < this.filtered.length; i++) {
      if (this.isChecked(this.filtered[i].id) && match(this.filtered[i])) {
        count = count + 1;
      }
    }
    return count;
  }

  private allSelectedStarred(): boolean {
    return this.allSelectedMatch((item: Bookmark) => item.starred);
  }

  private allSelectedArchived(): boolean {
    return this.allSelectedMatch((item: Bookmark) => item.archived);
  }

  private allSelectedRead(): boolean {
    return this.allSelectedMatch((item: Bookmark) => item.readState === ReadState.READ);
  }

  private starActionLabel(): string {
    return this.allSelectedStarred() ? '取消星标' : '星标';
  }

  private archiveActionLabel(): string {
    if (this.allSelectedArchived()) {
      return '取消归档';
    }
    if (this.anySelectedMatch((item: Bookmark) => item.archived)) {
      return '全部归档';
    }
    return '归档';
  }

  private readActionLabel(): string {
    if (this.allSelectedRead()) {
      return '标记未读';
    }
    if (this.anySelectedMatch((item: Bookmark) => item.readState === ReadState.READ)) {
      return '全部已读';
    }
    return '标记已读';
  }

  private async batchStar(): Promise<void> {
    if (this.batchBusy || this.appState.selectedBookmarkIds.length === 0) {
      return;
    }
    const ids = this.appState.selectedBookmarkIds.slice();
    const next = !this.allSelectedStarred();
    const added = this.countSelectedMatch((item: Bookmark) => !item.starred);
    this.batchBusy = true;
    try {
      await FlowRepository.get().setStarredMany(ids, next);
      AppState.shared.toast(next ? `已加上 ${added} 条星标` : `已取消 ${ids.length} 条星标`);
      this.exitSelection();
    } catch (error) {
      AppState.shared.toast('批量加星失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  private async batchArchive(): Promise<void> {
    if (this.batchBusy || this.appState.selectedBookmarkIds.length === 0) {
      return;
    }
    const ids = this.appState.selectedBookmarkIds.slice();
    const next = !this.allSelectedArchived();
    this.batchBusy = true;
    try {
      await FlowRepository.get().setArchivedMany(ids, next);
      AppState.shared.toast(next ? `已归档 ${ids.length} 条` : `已取消 ${ids.length} 条归档`);
      this.exitSelection();
    } catch (error) {
      AppState.shared.toast('批量归档失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  private async batchRead(): Promise<void> {
    if (this.batchBusy || this.appState.selectedBookmarkIds.length === 0) {
      return;
    }
    const ids = this.appState.selectedBookmarkIds.slice();
    const next = this.allSelectedRead() ? ReadState.UNREAD : ReadState.READ;
    this.batchBusy = true;
    try {
      await FlowRepository.get().setReadMany(ids, next);
      AppState.shared.toast(next === ReadState.READ ? `已标记 ${ids.length} 条已读` : `已标记 ${ids.length} 条未读`);
      this.exitSelection();
    } catch (error) {
      AppState.shared.toast('批量标记失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  private batchResultToast(outcome: BatchOutcome, verb: string): void {
    const suffix = outcome.skipped > 0 ? `，跳过 ${outcome.skipped} 项` : '';
    AppState.shared.toast(`已${verb} ${outcome.done} 项${suffix}`);
  }

  private runBatchMove(folderId: string, label: string): void {
    const books = this.appState.selectedBookmarkIds.slice(0);
    const folders = this.appState.selectedFolderIds.slice(0);
    if (books.length + folders.length === 0) {
      AppState.shared.toast('先勾选要移动的行');
      return;
    }
    this.batchMoveOpen = false;
    FlowRepository.get().batchMove(books, folders, folderId).then((outcome: BatchOutcome): void => {
      this.batchResultToast(outcome, `移到${label.length > 0 ? label : '根目录'}`);
      this.exitSelection();
    }).catch((): void => {
      AppState.shared.toast('批量移动失败，请稍后再试');
    });
  }

  private runBatchMoveOut(): void {
    const books = this.appState.selectedBookmarkIds.slice(0);
    const folders = this.appState.selectedFolderIds.slice(0);
    if (books.length + folders.length === 0) {
      AppState.shared.toast('先勾选要移出的行');
      return;
    }
    FlowRepository.get().batchMoveOut(books, folders).then((outcome: BatchOutcome): void => {
      this.batchResultToast(outcome, '移出');
      this.exitSelection();
    }).catch((): void => {
      AppState.shared.toast('批量移出失败，请稍后再试');
    });
  }

  private confirmBatchDelete(): void {
    const books = this.appState.selectedBookmarkIds.slice(0);
    const folders = this.appState.selectedFolderIds.slice(0);
    if (books.length + folders.length === 0) {
      AppState.shared.toast('先勾选要删除的行');
      return;
    }
    if (folders.length === 0) {
      this.confirmTrash(books);
      return;
    }
    FlowRepository.get().batchDeleteImpact(books, folders).then((impact: BatchImpact): void => {
      const parts: string[] = [];
      if (impact.folders > 0) {
        parts.push(`${impact.folders} 个文件夹（连同子文件夹内 ${impact.subtreeBooks} 条笺）`);
      }
      if (impact.looseBooks > 0) {
        parts.push(`${impact.looseBooks} 条笺`);
      }
      AlertDialog.show({
        title: '批量删除？',
        message: `将把${parts.join('与')}移入回收站，可在回收站恢复。`,
        primaryButton: {
          value: '取消',
          action: () => {}
        },
        secondaryButton: {
          value: '删除',
          fontColor: $r('app.color.danger'),
          action: (): void => {
            this.runBatchDelete(books, folders);
          }
        }
      });
    }).catch((): void => {
      AppState.shared.toast('删除失败，请稍后再试');
    });
  }

  private runBatchDelete(books: string[], folders: string[]): void {
    FlowRepository.get().batchDelete(books, folders).then((outcome: BatchOutcome): void => {
      this.batchResultToast(outcome, '删除');
      this.exitSelection();
    }).catch((): void => {
      AppState.shared.toast('删除失败，请稍后再试');
    });
  }

  private beginDragFromBookmark(id: string): void {
    if (this.isChecked(id)) {
      this.dragSession.begin(this.appState.selectedBookmarkIds.slice(0), this.appState.selectedFolderIds.slice(0), id);
    } else {
      this.dragSession.begin([id], [], id);
    }
    this.showActions = false;
    if (!this.folderDocked) {
      this.appState.folderDrawerOpen = true;
    } else {
      // A collapsed docked rail leaves the drag with no drop target.
      this.appState.sideNavOpen = true;
    }
  }

  // External link intake (split-screen / free-window drag from a browser).
  // The internal folder-drag session owns its own drops and must never be
  // treated as intake.
  private collectDroppedUrls(event: DragEvent): string[] {
    const urls: string[] = [];
    try {
      const records = event.getData().getRecords();
      for (let i = 0; i < records.length; i++) {
        const record = records[i];
        if (record instanceof unifiedDataChannel.Hyperlink) {
          urls.push(record.url);
        } else if (record instanceof unifiedDataChannel.PlainText) {
          const found = extractAllUrls(record.textContent);
          for (let j = 0; j < found.length; j++) {
            urls.push(found[j]);
          }
        }
      }
    } catch (error) {
      // Unreadable payload: report nothing found.
    }
    return urls;
  }

  private async dropExternalLinks(event: DragEvent): Promise<void> {
    if (this.dragSession.active) {
      event.setResult(DragResult.DRAG_FAILED);
      return;
    }
    const urls = this.collectDroppedUrls(event);
    if (urls.length === 0) {
      event.setResult(DragResult.DRAG_FAILED);
      AppState.shared.toast('没识别到链接');
      return;
    }
    try {
      const outcome = await FlowRepository.get().saveUrls(urls, BookmarkSource.BROWSER);
      event.setResult(DragResult.DRAG_SUCCESSFUL);
      if (outcome.done === 0 && outcome.skipped > 0) {
        AppState.shared.toast('这些都已收过');
      } else {
        const skipSuffix = outcome.skipped > 0 ? `、跳过 ${outcome.skipped} 条` : '';
        AppState.shared.toast(`收下 ${outcome.done} 条${skipSuffix}`);
      }
    } catch (error) {
      event.setResult(DragResult.DRAG_FAILED);
      AppState.shared.toast('没收下，请再拖一次');
    }
  }

  private async trashItems(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    this.batchBusy = true;
    try {
      await FlowRepository.get().deleteMany(ids);
      AppState.shared.toast(`已把 ${ids.length} 条放进回收站`);
      this.finishActions();
    } catch (error) {
      AppState.shared.toast('删除失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  private async restoreItems(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    this.batchBusy = true;
    try {
      await FlowRepository.get().restoreMany(ids);
      AppState.shared.toast(`已恢复 ${ids.length} 条`);
      this.finishActions();
    } catch (error) {
      AppState.shared.toast('恢复失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  // Swipe eligibility (stream-row-actions): left-swipe only outside the
  // trash view, outside batch selection, and on rows that are not
  // soft-deleted. Disabled rows get an options object without end, so the
  // side has no swipe content and the row cannot be swiped at all.
  private canSwipeRow(item: Bookmark): boolean {
    return this.appState.homeFilter !== StreamFilter.TRASH &&
      !this.appState.selectionMode && !item.deleted;
  }

  private swipeOptions(item: Bookmark): SwipeActionOptions {
    if (!this.canSwipeRow(item)) {
      const locked: SwipeActionOptions = {};
      return locked;
    }
    const end: SwipeActionItem = {
      builder: (): void => {
        this.SwipeActionButtons(item);
      },
      onAction: (): void => {
        this.swipeDelete(item);
      },
      onStateChange: (state: SwipeActionState) => {
        // A swipe opening must close the anchored menu popup so the two
        // action surfaces never overlap on the same row.
        if (state === SwipeActionState.EXPANDED) {
          this.showActions = false;
        }
      }
    };
    const options: SwipeActionOptions = {
      end: end,
      edgeEffect: SwipeEdgeEffect.Spring
    };
    return options;
  }

  // Both swipe delete entries (revealed button tap and threshold release
  // via onAction) funnel here: soft delete + undoable toast. The menu's
  // trash entry keeps its AlertDialog flow.
  private async swipeDelete(item: Bookmark): Promise<void> {
    if (this.batchBusy) {
      return;
    }
    const id = item.id;
    this.batchBusy = true;
    try {
      await FlowRepository.get().deleteMany([id]);
      AppState.shared.toastWithAction('已把这一笺放进回收站',
        ToastAction.of('撤回', (): void => {
          this.undoSwipeDelete([id]);
        }));
    } catch (error) {
      AppState.shared.toast('删除失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  private async undoSwipeDelete(ids: string[]): Promise<void> {
    try {
      await FlowRepository.get().restoreMany(ids);
    } catch (error) {
      AppState.shared.toast('恢复失败，请到回收站找回');
    }
  }

  private async purgeItems(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    this.batchBusy = true;
    try {
      await FlowRepository.get().purgeMany(ids);
      AppState.shared.toast(`已彻底删除 ${ids.length} 条`);
      this.finishActions();
    } catch (error) {
      AppState.shared.toast('彻底删除失败，请重试');
    } finally {
      this.batchBusy = false;
    }
  }

  private confirmTrash(ids: string[]): void {
    if (ids.length === 0) {
      return;
    }
    this.showActions = false;
    AlertDialog.show({
      title: ids.length === 1 ? '删除这一笺？' : `删除这 ${ids.length} 条？`,
      message: '30 天内可在回收站恢复。',
      primaryButton: {
        value: '取消',
        action: () => {}
      },
      secondaryButton: {
        value: '删除',
        fontColor: $r('app.color.danger'),
        action: () => {
          this.trashItems(ids);
        }
      }
    });
  }

  private confirmPurge(ids: string[]): void {
    if (ids.length === 0) {
      return;
    }
    this.showActions = false;
    AlertDialog.show({
      title: ids.length === 1 ? '彻底删除这一笺？' : `彻底删除这 ${ids.length} 条？`,
      message: '删除后不可恢复，正文快照也会一并删除。',
      primaryButton: {
        value: '取消',
        action: () => {}
      },
      secondaryButton: {
        value: '彻底删除',
        fontColor: $r('app.color.danger'),
        action: () => {
          this.purgeItems(ids);
        }
      }
    });
  }

  private async quickToggleArchive(): Promise<void> {
    const target = this.actionTarget;
    const next = !target.archived;
    this.showActions = false;
    try {
      await FlowRepository.get().setArchived(target.id, next);
      AppState.shared.toast(next ? '已归档' : '已取消归档');
    } catch (error) {
      AppState.shared.toast('操作失败，请重试');
    }
  }

  private async quickToggleRead(): Promise<void> {
    const target = this.actionTarget;
    const next = target.readState === ReadState.READ ? ReadState.UNREAD : ReadState.READ;
    this.showActions = false;
    try {
      await FlowRepository.get().setRead(target.id, next);
      AppState.shared.toast(next === ReadState.READ ? '已标记为已读' : '已标记为未读');
    } catch (error) {
      AppState.shared.toast('操作失败，请重试');
    }
  }

  // The row menu hands over to the full-screen picker page (Index cover):
  // taps there only drill; the page's confirm bar commits the move.
  private openMoveTarget(): void {
    this.appState.folderPickBookmark = this.actionTarget;
    this.showActions = false;
    this.appState.folderPickOpen = true;
  }

  private shareLinkOf(item: Bookmark): ShareLink {
    const link = new ShareLink();
    link.url = item.url;
    link.title = item.title;
    link.description = item.description;
    return link;
  }

  private shareActionTarget(): void {
    this.showActions = false;
    ShareOut.shareBookmarks([this.shareLinkOf(this.actionTarget)]);
  }

  private shareSelected(): void {
    const selected = this.appState.selectedBookmarkIds;
    const links: ShareLink[] = [];
    for (let i = 0; i < this.filtered.length; i++) {
      if (selected.indexOf(this.filtered[i].id) >= 0) {
        links.push(this.shareLinkOf(this.filtered[i]));
      }
    }
    if (links.length === 0) {
      return;
    }
    ShareOut.shareBookmarks(links);
  }

  private selectSort(value: number): void {
    StreamSortSettings.shared.setSort(getContext(this), value);
    this.sort = StreamSortSettings.shared.sort;
    this.showSortMenu = false;
    this.sortHovered = false;
    this.sortPressed = false;
    this.exitSelection();
    this.showActions = false;
    this.load();
  }

  private applyPage(page: BookmarkPage): void {
    this.filtered = page.items;
    this.bodyHits = page.bodyHits;
    this.hasMore = page.hasMore;
    this.focusIndex = 0;
    this.pruneSelection(page.items);
  }

  private isInitialAvailable(letter: string): boolean {
    const count = this.initialCounts.get(letter);
    return count !== undefined && count > 0;
  }

  private grouped(): BookmarkGroup[] {
    const groups: BookmarkGroup[] = [];
    for (let i = 0; i < this.filtered.length; i++) {
      const item = this.filtered[i];
      const initial = item.titleInitial.length > 0 ? item.titleInitial : '#';
      let group = groups.length > 0 ? groups[groups.length - 1] : undefined;
      if (group === undefined || group.initial !== initial) {
        const next = new BookmarkGroup();
        next.initial = initial;
        groups.push(next);
        group = next;
      }
      const entry = new GroupEntry();
      entry.bookmark = item;
      entry.index = i;
      group.items.push(entry);
      group.signature = `${group.signature}${this.rowKey(item)}|`;
    }
    return groups;
  }

  private onInitialTap(letter: string): void {
    if (this.sort !== BookmarkSort.TITLE_ASC || !this.isInitialAvailable(letter)) {
      return;
    }
    this.jumpToInitial(letter);
  }

  private async jumpToInitial(letter: string): Promise<void> {
    this.loadGeneration = this.loadGeneration + 1;
    const generation = this.loadGeneration;
    this.exitSelection();
    this.showActions = false;
    const repo = FlowRepository.get();
    try {
      const query = this.currentQuery();
      const offset = await repo.countBeforeInitial(query, letter);
      const page = await repo.queryPage(query, offset, PAGE_SIZE);
      if (generation !== this.loadGeneration) {
        return;
      }
      this.applyPage(page);
      this.listOffset = offset;
      setTimeout(() => {
        if (generation === this.loadGeneration) {
          this.streamScroller.scrollToIndex(0);
        }
      }, 0);
    } catch (error) {
      if (generation === this.loadGeneration) {
        AppState.shared.toast('没有读到本地数据');
      }
    }
  }

  private moveFocus(delta: number): void {
    if (this.filtered.length === 0) {
      return;
    }
    let next = this.focusIndex + delta;
    if (next < 0) {
      next = 0;
    }
    if (next >= this.filtered.length) {
      next = this.filtered.length - 1;
    }
    this.focusIndex = next;
    focusControl.requestFocus(`bookmark-row-${this.filtered[next].id}`);
    if (next >= this.filtered.length - 5 && this.hasMore) {
      this.loadMore();
    }
  }

  @Builder
  CountTrailing() {
    SubtitleStatus({
      loading: this.loading,
      total: this.summary.total,
      todayCount: this.todayCount
    })
  }

  @Builder
  ComposeButton() {
    Row({ space: 4 }) {
      SymbolGlyph($r('sys.symbol.plus'))
        .fontSize(16)
        .fontColor([$r('app.color.inverse_ink')])
      Text('收笺')
        .fontSize(13)
        .fontColor($r('app.color.inverse_ink'))
    }
    .backgroundColor($r('app.color.ink'))
    .borderRadius(6)
    .height(44)
    .padding({ left: 14, right: 14 })
    .alignItems(VerticalAlign.Center)
    .accessibilityText('收一笺')
    .opacity(this.composePressed ? 0.85 : (this.composeHovered ? 0.92 : 1))
    .onHover((isHover: boolean) => {
      this.composeHovered = isHover;
    })
    .onTouch((event: TouchEvent) => {
      if (event.type === TouchType.Down) {
        this.composePressed = true;
      } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
        this.composePressed = false;
      }
    })
    .onClick(() => this.onCompose())
  }

  @Builder
  BatchButton() {
    Text(this.appState.selectionMode ? '完成' : '批量')
      .fontSize(12)
      .fontColor($r('app.color.ink_secondary'))
      .height(44)
      .padding({ left: 8, right: 8 })
      .accessibilityText(this.appState.selectionMode ? '退出批量选择' : '进入批量选择')
      .focusable(true)
      .backgroundColor(this.batchPressed || this.batchHovered
        ? $r('app.color.surface_alt')
        : Color.Transparent)
      .borderRadius(8)
      .onHover((isHover: boolean) => {
        this.batchHovered = isHover;
      })
      .onTouch((event: TouchEvent) => {
        if (event.type === TouchType.Down) {
          this.batchPressed = true;
        } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
          this.batchPressed = false;
        }
      })
      .onClick(() => this.toggleSelectionMode())
  }

  @Builder
  SortMenuOption(option: BookmarkSortOption) {
    SortMenuRow({
      value: option.value,
      label: option.label,
      selected: this.sort === option.value,
      onPick: (value: number) => this.selectSort(value)
    })
  }

  @Builder
  SortMenu() {
    Column() {
      ForEach(BOOKMARK_SORT_OPTIONS, (option: BookmarkSortOption) => {
        this.SortMenuOption(option)
      }, (option: BookmarkSortOption) => `${option.value}`)
    }
    .width(168)
    .padding({ left: 8, right: 8, top: 6, bottom: 6 })
  }

  @Builder
  BookmarkRowItem(item: Bookmark, index: number) {
    Column() {
      BookmarkRow({
        bookmark: item,
        index: index,
        keyword: this.keyword,
        selected: this.isWide && item.id === this.appState.selectedId,
        selectionMode: this.appState.selectionMode,
        checked: this.isChecked(item.id),
        selectedBookmarkIds: this.appState.selectedBookmarkIds,
        selectedFolderIds: this.appState.selectedFolderIds,
        dragEnabled: !item.deleted,
        bodyHit: this.bodyHits.has(item.id),
        bodySnippet: this.bodySnippetOf(item.id),
        onOpen: (id: string) => {
          this.showActions = false;
          this.onOpen(id);
        },
        onToggleStar: (id: string, starred: boolean) => {
          FlowRepository.get().setStarred(id, starred);
        },
        onRequestActions: (id: string) => this.requestActions(id),
        onToggleSelect: (id: string) => this.toggleSelect(id),
        onBeginDrag: (id: string) => this.beginDragFromBookmark(id),
        onDragFinished: () => this.dragSession.end(),
        onMoveFocus: (delta: number) => this.moveFocus(delta),
        onFocused: (focused: number) => {
          this.focusIndex = focused;
        }
      })
      Divider()
        .strokeWidth(1)
        .color($r('app.color.line'))
        .margin({ left: 20, right: 20 })
    }
  }

  @Builder
  ListRow(item: Bookmark, index: number) {
    ListItem() {
      this.BookmarkRowItem(item, index)
    }
    .bindPopup(
      this.showActions && !this.appState.selectionMode && this.actionTarget.id === item.id,
      {
        builder: this.QuickActionPanel,
        placement: Placement.Bottom,
        popupColor: $r('app.color.surface'),
        enableArrow: true,
        autoCancel: true,
        radius: 12,
        targetSpace: 8,
        onStateChange: (event: PopupStateChangeParam) => {
          if (!event.isVisible && this.actionTarget.id === item.id) {
            this.showActions = false;
          }
        }
      }
    )
    .swipeAction(this.swipeOptions(item))
  }

  @Builder
  LetterHeader(initial: string) {
    Row() {
      Text(initial)
        .fontSize(12)
        .fontWeight(FontWeight.Medium)
        .fontColor($r('app.color.ink_tertiary'))
    }
    .width('100%')
    .height(28)
    .padding({ left: 20 })
    .backgroundColor($r('app.color.paper'))
  }

  @Builder
  LetterIndexBar() {
    Column() {
      ForEach(LETTER_INDEX, (letter: string) => {
        Text(letter)
          .fontSize(10)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.isInitialAvailable(letter)
            ? $r('app.color.ink_secondary')
            : $r('app.color.ink_tertiary'))
          .opacity(this.isInitialAvailable(letter) ? 1 : 0.35)
          .height(14)
          .width(22)
          .textAlign(TextAlign.Center)
          .focusable(true)
          .accessibilityText(`跳转到 ${letter} 分组`)
          .onClick(() => this.onInitialTap(letter))
      }, (letter: string) => letter)
    }
    .width(22)
    .height('100%')
    .justifyContent(FlexAlign.Center)
    .margin({ right: 2 })
  }

  build() {
    Column() {
      // >=1000vp only: the hamburger toggles the docked rail. Below that
      // breakpoint the floating mini bar owns the library entry (design
      // D12), so the header carries no drawer button at all. In a freeform
      // window the title strip absorbs this whole row -- hamburger and
      // trailing count alike (design D4) -- but the 44vp band stays as an
      // empty placeholder so the brand title keeps the vertical offset the
      // full header produced.
      // The glyph sits in a centered Stack: a sized SymbolGlyph paints its
      // background on the placeholder box, which does not follow the glyph
      // anchor and reads as misaligned.
      if (this.folderDocked && !this.appState.freeWindow) {
        Row() {
          Stack({ alignContent: Alignment.Center }) {
            SymbolGlyph(this.appState.sideNavOpen
              ? $r('sys.symbol.open_sidebar')
              : $r('sys.symbol.close_sidebar'))
              .fontSize(20)
              .fontColor([$r('app.color.ink_secondary')])
          }
          .width(44)
          .height(44)
          .backgroundColor(this.hamburgerPressed || this.hamburgerHovered
            ? $r('app.color.surface_alt')
            : Color.Transparent)
          .borderRadius(8)
          .accessibilityText(this.appState.sideNavOpen ? '收起侧边栏' : '展开侧边栏')
          .focusable(true)
          .onHover((isHover: boolean) => {
            this.hamburgerHovered = isHover;
          })
          .onTouch((event: TouchEvent) => {
            if (event.type === TouchType.Down) {
              this.hamburgerPressed = true;
            } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
              this.hamburgerPressed = false;
            }
          })
          .onClick(() => {
            this.appState.sideNavOpen = !this.appState.sideNavOpen;
          })
          Blank()
          this.CountTrailing()
        }
        .width('100%')
        .padding({ left: 20, right: 20 })
      } else if (!this.folderDocked) {
        // Mirror the tab pages' PageHeader anatomy so the 34fp brand title
        // top-aligns with the destination titles; the count status takes
        // the same trailing slot as "N 个标签" / "已连接".
        PageHeader({
          // A custom component constructor inside this lambda runs outside
          // the component-creation context and throws "class constructor
          // cannot called without 'new'" (crash on phone-breakpoint mount).
          // Route through a @Builder method, matching HeaderTrailing usage
          // in Tags/Sync/Settings pages.
          trailing: () => {
            this.CountTrailing()
          }
        })
      } else {
        // Freeform docked: the strip took the hamburger row over. Reserve the
        // PageHeader status band (12vp padding + 12fp status line ~= 26vp) so
        // the 34fp brand title top-aligns with the destination page titles
        // rendered in the pane column (the <1000vp alignment delta).
        Row().height(26)
      }

      // The home header carries the brand on every breakpoint; the docked
      // rail shows none. Below 1000vp the header holds brand and compose
      // only -- the library lives in the floating mini bar.
      Row() {
        Text('流笺')
          .fontSize(34)
          .fontWeight(FontWeight.Bold)
          .fontColor($r('app.color.ink'))
          .layoutWeight(1)

        this.ComposeButton()
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: 20, right: 20, top: 14 })

      Row({ space: 8 }) {
        TextInput({ placeholder: '搜索标题、域名或正文', text: this.keyword })
          .fontSize(14)
          .fontColor($r('app.color.ink'))
          .placeholderColor($r('app.color.ink_tertiary'))
          .backgroundColor($r('app.color.surface'))
          .borderRadius(6)
          .height(44)
          .layoutWeight(1)
          .accessibilityText('搜索')
          .onChange((value: string) => this.onKeywordChange(value))
      }
      .width('100%')
      .padding({ left: 20, right: 20, top: 18 })

      Row({ space: 8 }) {
        Row({ space: 6 }) {
          Text(sortLabelOf(this.sort))
            .fontSize(12)
            .fontColor($r('app.color.ink'))
          SymbolGlyph($r('sys.symbol.chevron_down'))
            .fontSize(12)
            .fontColor([$r('app.color.ink_secondary')])
        }
        .height(44)
        .padding({ left: 10, right: 10 })
        .borderRadius(8)
        .backgroundColor(this.sortPressed || this.sortHovered || this.showSortMenu
          ? $r('app.color.surface_alt')
          : Color.Transparent)
        .accessibilityText(`排序：${sortLabelOf(this.sort)}`)
        .focusable(true)
        .onHover((isHover: boolean) => {
          this.sortHovered = isHover;
        })
        .onTouch((event: TouchEvent) => {
          if (event.type === TouchType.Down) {
            this.sortPressed = true;
          } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
            this.sortPressed = false;
          }
        })
        .onClick(() => {
          this.showSortMenu = !this.showSortMenu;
        })
        .onKeyEvent((event: KeyEvent) => {
          if (event.type === KeyType.Down &&
            (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
            this.showSortMenu = !this.showSortMenu;
          }
        })
        .bindPopup(this.showSortMenu, {
          builder: this.SortMenu,
          placement: Placement.Bottom,
          popupColor: $r('app.color.surface'),
          enableArrow: true,
          autoCancel: true,
          radius: 12,
          targetSpace: 8,
          onStateChange: (event: PopupStateChangeParam) => {
            if (!event.isVisible) {
              this.showSortMenu = false;
            }
          }
        })
        Blank()
        this.BatchButton()
      }
      .width('100%')
      .padding({ left: 20, right: 12 })
      .alignItems(VerticalAlign.Center)

      if (this.appState.tagFilter.length > 0) {
        Row({ space: 6 }) {
          Text(`标签：${this.appState.tagFilter}`)
            .fontSize(12)
            .fontColor($r('app.color.ink_secondary'))
          Stack({ alignContent: Alignment.Center }) {
            SymbolGlyph($r('sys.symbol.xmark'))
              .fontSize(16)
              .fontColor([$r('app.color.ink_secondary')])
          }
          .width(44)
          .height(44)
          .backgroundColor(this.clearTagPressed || this.clearTagHovered
            ? $r('app.color.surface_alt')
            : Color.Transparent)
          .borderRadius(8)
          .accessibilityText('清除标签筛选')
          .focusable(true)
          .onHover((isHover: boolean) => {
            this.clearTagHovered = isHover;
          })
          .onTouch((event: TouchEvent) => {
            if (event.type === TouchType.Down) {
              this.clearTagPressed = true;
            } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
              this.clearTagPressed = false;
            }
          })
          .onClick(() => {
            this.appState.tagFilter = '';
          })
        }
        .padding({ left: 20, right: 20 })
      }

      if (this.appState.folderFilter.length > 0) {
        Row({ space: 6 }) {
          Text(`文件夹：${this.folderLabel}`)
            .fontSize(12)
            .fontColor($r('app.color.ink_secondary'))
          Stack({ alignContent: Alignment.Center }) {
            SymbolGlyph($r('sys.symbol.xmark'))
              .fontSize(16)
              .fontColor([$r('app.color.ink_secondary')])
          }
          .width(44)
          .height(44)
          .backgroundColor(this.clearFolderPressed || this.clearFolderHovered
            ? $r('app.color.surface_alt')
            : Color.Transparent)
          .borderRadius(8)
          .accessibilityText('清除文件夹筛选')
          .focusable(true)
          .onHover((isHover: boolean) => {
            this.clearFolderHovered = isHover;
          })
          .onTouch((event: TouchEvent) => {
            if (event.type === TouchType.Down) {
              this.clearFolderPressed = true;
            } else if (event.type === TouchType.Up || event.type === TouchType.Cancel) {
              this.clearFolderPressed = false;
            }
          })
          .onClick(() => {
            this.appState.folderFilter = '';
          })
        }
        .padding({ left: 20, right: 20 })
      }

      if (this.loading) {
        this.SkeletonList()
      } else if (this.filtered.length === 0) {
        this.EmptyView()
      } else {
        Stack({ alignContent: Alignment.End }) {
          List({ space: 0, scroller: this.streamScroller }) {
            if (this.sort === BookmarkSort.TITLE_ASC) {
              ForEach(this.grouped(), (group: BookmarkGroup) => {
                ListItemGroup({ header: this.LetterHeader(group.initial) }) {
                  ForEach(group.items, (entry: GroupEntry) => {
                    this.ListRow(entry.bookmark, entry.index)
                  }, (entry: GroupEntry) => this.rowKey(entry.bookmark))
                }
              }, (group: BookmarkGroup) => `${group.initial}|${group.signature}`)
            } else {
              ForEach(this.filtered, (item: Bookmark, index: number) => {
                this.ListRow(item, index)
              }, (item: Bookmark) => this.rowKey(item))
            }
          }
          .width('100%')
          .height('100%')
          .sticky(StickyStyle.Header)
          .edgeEffect(EdgeEffect.None)
          .scrollBar(BarState.Off)
          .padding({
            bottom: this.bottomReserve,
            right: this.sort === BookmarkSort.TITLE_ASC ? 22 : 0
          })
          .onReachEnd(() => {
            this.loadMore();
          })

          if (this.sort === BookmarkSort.TITLE_ASC) {
            this.LetterIndexBar()
          }
        }
        .width('100%')
        .layoutWeight(1)
      }

      if (this.appState.selectionMode) {
        this.BatchActionBar()
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor($r('app.color.paper'))
    .allowDrop([uniformTypeDescriptor.UniformDataType.HYPERLINK, uniformTypeDescriptor.UniformDataType.PLAIN_TEXT])
    .onDrop((event: DragEvent) => {
      this.dropExternalLinks(event);
    })
  }

  // Labels are providers so the Text update function reads selection state itself;
  // a precomputed string would freeze when only the selection changes.
  @Builder
  ActionChip(label: () => string, danger: boolean, action: () => void) {
    Text(label())
      .fontSize(13)
      .fontColor(danger ? $r('app.color.danger') : $r('app.color.ink'))
      .backgroundColor($r('app.color.surface_alt'))
      .borderRadius(6)
      .height(40)
      .padding({ left: 14, right: 14 })
      .textAlign(TextAlign.Center)
      .margin({ right: 8, top: 4 })
      .accessibilityText(label())
      .focusable(true)
      .onClick(action)
      .onKeyEvent((event: KeyEvent) => {
        if (event.type === KeyType.Down &&
          (event.keyCode === KeyCode.KEYCODE_ENTER || event.keyCode === KeyCode.KEYCODE_SPACE)) {
          action();
        }
      })
  }

  // Revealed swipe area: share mirrors the menu entry (single HYPERLINK
  // record); delete reuses the swipeDelete path (soft delete + undo toast).
  // Share collapses the reveal via the ListScroller afterwards.
  @Builder
  SwipeActionButtons(item: Bookmark) {
    Row() {
      Column() {
        SymbolGlyph($r('sys.symbol.share'))
          .fontSize(20)
          .fontColor([$r('app.color.ink')])
      }
      .justifyContent(FlexAlign.Center)
      .width(64)
      .height('100%')
      .backgroundColor($r('app.color.surface_alt'))
      .accessibilityText(`分享${item.title.length > 0 ? item.title : item.url}`)
      .onClick(() => {
        ShareOut.shareBookmarks([this.shareLinkOf(item)]);
        this.streamScroller.closeAllSwipeActions();
      })

      Column() {
        SymbolGlyph($r('sys.symbol.trash'))
          .fontSize(20)
          .fontColor([$r('app.color.danger')])
      }
      .justifyContent(FlexAlign.Center)
      .width(64)
      .height('100%')
      .backgroundColor($r('app.color.surface_alt'))
      .accessibilityText(`删除${item.title.length > 0 ? item.title : item.url}`)
      .onClick(() => {
        this.swipeDelete(item);
      })
    }
    .height('100%')
  }

  @Builder
  QuickActionPanel() {
    // Single-column menu (stream-row-actions): open/star stay on the row
    // itself (tap body / trailing star), so the popup carries the rest.
    Column() {
      if (this.actionTarget.deleted) {
        MenuRow({ label: '恢复', onTap: () => {
          this.restoreItems([this.actionTarget.id]);
        } })
        MenuRow({ label: '彻底删除', danger: true, onTap: () => {
          this.confirmPurge([this.actionTarget.id]);
        } })
        MenuRow({ label: '多选', onTap: () => this.enterSelection(this.actionTarget.id) })
      } else {
        MenuRow({ label: '分享', onTap: () => {
          this.shareActionTarget();
        } })
        MenuRow({ label: '多选', onTap: () => this.enterSelection(this.actionTarget.id) })
        MenuRow({ label: '移动到文件夹', onTap: () => {
          this.openMoveTarget();
        } })
        MenuRow({ label: this.actionTarget.archived ? '取消归档' : '归档', onTap: () => {
          this.quickToggleArchive();
        } })
        MenuRow({ label: this.actionTarget.readState === ReadState.READ ? '标记未读' : '标记已读', onTap: () => {
          this.quickToggleRead();
        } })
        MenuRow({ label: '删除', danger: true, onTap: () => {
          this.confirmTrash([this.actionTarget.id]);
        } })
      }
    }
    .width(248)
    .padding({ left: 8, right: 8, top: 6, bottom: 6 })
  }

  @Builder
  BatchActionBar() {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        Text(`已选 ${this.selectedCount()} 项`)
          .fontSize(13)
          .fontColor($r('app.color.ink'))
        if (this.appState.selectedFolderIds.length > 0) {
          Text(`含 ${this.appState.selectedFolderIds.length} 个文件夹`)
            .fontSize(11)
            .fontColor($r('app.color.ink_tertiary'))
        }
        Blank()
        Text(this.appState.selectedBookmarkIds.length === this.filtered.length ? '取消全选' : '全选')
          .fontSize(12)
          .fontColor($r('app.color.ink_secondary'))
          .height(36)
          .padding({ left: 8, right: 8 })
          .responseRegion({ x: -8, y: -4, width: 48, height: 44 })
          .accessibilityText(this.appState.selectedBookmarkIds.length === this.filtered.length ? '取消全选当前列表' : '全选当前列表')
          .onClick(() => this.selectAllLoaded())
        Text('完成')
          .fontSize(12)
          .fontColor($r('app.color.ink'))
          .height(36)
          .padding({ left: 8, right: 8 })
          .responseRegion({ x: -8, y: -4, width: 48, height: 44 })
          .accessibilityText('退出多选')
          .onClick(() => this.exitSelection())
      }
      .width('100%')

      if (this.batchMoveOpen) {
        Column({ space: 6 }) {
          Row() {
            Text('移动所选项到…')
              .fontSize(12)
              .fontColor($r('app.color.ink_secondary'))
              .layoutWeight(1)
            Text('取消')
              .fontSize(12)
              .fontColor($r('app.color.ink_secondary'))
              .height(32)
              .padding({ left: 8, right: 8 })
              .responseRegion({ x: -8, y: -6, width: 48, height: 44 })
              .accessibilityText('取消批量移动')
              .onClick(() => {
                this.batchMoveOpen = false;
              })
          }
          .width('100%')

          FolderPicker({
            rootLabel: '根目录',
            pickerHeight: 170,
            excludeSubtreeOfIds: this.appState.selectedFolderIds.slice(0),
            onPick: (folderId: string, label: string): void => {
              this.runBatchMove(folderId, label);
            }
          })
            .width('100%')
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)
      }

      Flex({ wrap: FlexWrap.Wrap }) {
        if (this.appState.homeFilter === StreamFilter.TRASH) {
          this.ActionChip(() => '恢复', false, () => {
            this.restoreItems(this.appState.selectedBookmarkIds.slice());
          })
          this.ActionChip(() => '彻底删除', true, () => {
            this.confirmPurge(this.appState.selectedBookmarkIds.slice());
          })
        } else {
          if (this.appState.selectedBookmarkIds.length > 0) {
            this.ActionChip(() => this.starActionLabel(), false, () => {
              this.batchStar();
            })
            this.ActionChip(() => this.archiveActionLabel(), false, () => {
              this.batchArchive();
            })
            this.ActionChip(() => this.readActionLabel(), false, () => {
              this.batchRead();
            })
            this.ActionChip(() => '分享', false, () => {
              this.shareSelected();
            })
          }
          this.ActionChip(() => '移动到…', false, () => {
            this.batchMoveOpen = !this.batchMoveOpen;
          })
          this.ActionChip(() => '移出一级', false, () => {
            this.runBatchMoveOut();
          })
          this.ActionChip(() => '删除', true, () => {
            this.confirmBatchDelete();
          })
        }
      }
      .width('100%')
    }
    .width('100%')
    .padding({ left: 20, right: 20, top: 12, bottom: 12 })
    .backgroundColor($r('app.color.surface'))
    .border({ width: { top: 1 }, color: $r('app.color.line') })
  }

  @Builder
  SkeletonList() {
    Column({ space: 20 }) {
      ForEach([1, 2, 3], (item: number) => {
        Column({ space: 8 }) {
          Row()
            .width('72%')
            .height(14)
            .backgroundColor($r('app.color.surface_alt'))
            .borderRadius(2)
          Row()
            .width('46%')
            .height(10)
            .backgroundColor($r('app.color.surface_alt'))
            .borderRadius(2)
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
      }, (item: number) => `${item}`)
    }
    .padding({ left: 20, right: 20, top: 24 })
    .layoutWeight(1)
  }

  @Builder
  EmptyView() {
    Column({ space: 10 }) {
      Text(this.emptyTitle())
        .fontSize(17)
        .fontColor($r('app.color.ink'))
      if (this.emptyHint().length > 0) {
        Text(this.emptyHint())
          .fontSize(13)
          .fontColor($r('app.color.ink_secondary'))
          .textAlign(TextAlign.Center)
          .lineHeight(21)
      }
      if (this.appState.homeFilter !== StreamFilter.TRASH) {
        Row({ space: 12 }) {
          Text('收第一笺')
            .fontSize(13)
            .fontColor($r('app.color.inverse_ink'))
            .backgroundColor($r('app.color.ink'))
            .borderRadius(6)
            .height(44)
            .padding({ left: 14, right: 14 })
            .textAlign(TextAlign.Center)
            .accessibilityText('收第一笺')
            .onClick(() => this.onCompose())
          Text('导入书签')
            .fontSize(13)
            .fontColor($r('app.color.ink'))
            .border({ width: 1, color: $r('app.color.line_strong') })
            .borderRadius(6)
            .height(44)
            .padding({ left: 14, right: 14 })
            .textAlign(TextAlign.Center)
            .accessibilityText('导入书签')
            .onClick(() => this.onOpenPane('settings'))
        }
        .margin({ top: 8 })
      }
    }
    .width('100%')
    .layoutWeight(1)
    .justifyContent(FlexAlign.Center)
    .padding({ left: 40, right: 40 })
  }

  private emptyTitle(): string {
    if (this.keyword.length > 0) {
      return '没有找到';
    }
    if (this.appState.homeFilter === StreamFilter.TRASH) {
      return '回收站是空的';
    }
    return '纸还空着';
  }

  private emptyHint(): string {
    if (this.keyword.length > 0) {
      return '换个词试试。';
    }
    if (this.appState.homeFilter === StreamFilter.TRASH) {
      return '删掉的笺会在这里留 30 天。';
    }
    return '';
  }
}
