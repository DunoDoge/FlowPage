import { common } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Bookmark } from '../model/Bookmark';
import { BookmarkPage, BookmarkQuery } from '../model/BookmarkQuery';
import { ArticleDocument } from '../model/Article';
import { classifyMetadataWrite, MetadataApplyResult, MetadataResult } from '../model/MetadataResult';
import { ConflictRecord } from '../model/Conflict';
import { ImportPreview } from '../model/ImportPreview';
import { ImportResult } from '../model/ImportResult';
import { Folder, FolderNode } from '../model/Folder';
import { TagCount } from '../model/Tag';
import { Tombstone } from '../model/Tombstone';
import { BookmarkDao } from '../core/db/BookmarkDao';
import { BodyIndexDao, BodyIndexEntry, BodySnapshotRow, BodyTextRow } from '../core/db/BodyIndexDao';
import { FolderDao, buildFolderTree } from '../core/db/FolderDao';
import { Database } from '../core/db/Database';
import { MetadataService } from '../core/service/MetadataService';
import { BilibiliMetadata } from '../core/service/BilibiliMetadata';
import { PlatformLinkResolver } from '../core/service/PlatformLinkResolver';
import { SnapshotStore } from '../core/service/SnapshotStore';
import { BodyTextService } from '../core/service/BodyTextService';
import { BookmarkHtmlParser } from '../core/parser/BookmarkHtmlParser';
import { FolderSyncRecord } from '../core/sync/FolderSyncRecord';
import {
  carryExtensionLocalFields,
  carrySnapshotFields,
  isExtensionDevice,
  remoteWinsUrlKeyCollision
} from '../core/sync/ExtensionPeer';
import { SyncRecord } from '../core/sync/SyncRecord';
import { SyncTransport } from '../core/sync/SyncTransport';
import { SnapshotSyncService } from '../core/sync/SnapshotSyncService';
import { AppState } from '../common/AppState';
import { BookmarkSource, SnapshotStatus } from '../common/Constants';
import { ReaderPrefs } from '../common/ReaderPrefs';
import { ArticleSignature } from '../common/ArticleSignature';
import { cardLineOf, cardTitleOf } from '../common/CardFormat';
import { domainOf, normalizeUrl } from '../common/UrlUtil';
import { extractSnippet } from '../common/Snippet';
import { isBlockedPage } from '../common/BlockedPage';
import { canReplaceMetadataTitle } from '../common/XhsNote';
import { shouldWriteBilibiliOpusSnapshot } from '../common/BilibiliOpus';
import { CardPublisher } from '../core/service/CardPublisher';
import {
  PlatformKind,
  canonicalize,
  detectPlatform,
  folderNameOf,
  isBilibiliOpusUrl,
  needsVisibleExtract,
  platformKeyOf,
  platformKindTag,
  platformTokenOf
} from '../common/PlatformLink';
import {
  CARD_KEY_CANDIDATES,
  CARD_KEY_PICK_DATE,
  CARD_KEY_RECENT_LINES,
  CARD_KEY_TODAY_DOMAIN,
  CARD_KEY_TODAY_ID,
  CARD_KEY_TODAY_PICK_ID,
  CARD_KEY_TODAY_TITLE,
  CARD_KEY_TOTAL_COUNT,
  CARD_PREFERENCES_NAME
} from '../core/service/CardSnapshot';
import { dateKeyOf, resolvePick } from '../common/DailyPick';

const SETTINGS_NAME: string = 'flowpage_settings';
const AUTO_SNAPSHOT_KEY: string = 'auto_snapshot';
const PLATFORM_FOLDER_KEY: string = 'platform_folder_auto_create';

export class SaveOutcome {
  bookmark: Bookmark = new Bookmark();
  created: boolean = false;
  // Folder the row landed in (or already lived in); empty means unfiled.
  folderName: string = '';
}

export class LibrarySummary {
  total: number = 0;
  unread: number = 0;
  starred: number = 0;
  archived: number = 0;
  trash: number = 0;
}

export class ImportOptions {
  onProgress: (done: number, total: number) => void = (done: number, total: number) => {};
  shouldCancel: () => boolean = () => false;
  // Merge mode: existing browser-imported bookmarks follow the file's folder
  // placement; manually collected ones are never moved.
  mergeFolders: boolean = false;
}

export class BatchOutcome {
  done: number = 0;
  skipped: number = 0;
}

export class BatchImpact {
  folders: number = 0;
  looseBooks: number = 0;
  subtreeBooks: number = 0;
}

class ExportFolder {
  id: string = '';
  parentId: string = '';
  name: string = '';
  position: number = 0;
  kind: string = '';
  createdAt: number = 0;
}

// Plain DTO: @ObservedV2 / @Trace instances do not JSON.stringify their
// fields, so bookmarks must be copied into a plain shape before export.
class ExportBookmark {
  id: string = '';
  url: string = '';
  title: string = '';
  description: string = '';
  siteName: string = '';
  note: string = '';
  excerpt: string = '';
  tags: string[] = [];
  folderId: string = '';
  source: number = 0;
  createdAt: number = 0;
  updatedAt: number = 0;
  readState: number = 0;
  readAt: number = 0;
  starred: boolean = false;
  archived: boolean = false;
  deleted: boolean = false;
}

class ExportDocument {
  schema: number = 2;
  exportedAt: number = 0;
  items: ExportBookmark[] = [];
  folders: ExportFolder[] = [];
}

function escapeHtml(input: string): string {
  let text = input;
  text = text.replace(new RegExp('&', 'g'), '&amp;');
  text = text.replace(new RegExp('<', 'g'), '&lt;');
  text = text.replace(new RegExp('>', 'g'), '&gt;');
  text = text.replace(new RegExp('"', 'g'), '&quot;');
  return text;
}

export class FlowRepository {
  private static readonly instance: FlowRepository = new FlowRepository();
  private dao: BookmarkDao = new BookmarkDao();
  private bodyIndexDao: BodyIndexDao = new BodyIndexDao();
  private folderDao: FolderDao = new FolderDao();
  private context: common.Context | undefined = undefined;
  private cardSnapshotRunning: boolean = false;
  private cardSnapshotPending: boolean = false;
  private bodyBackfillRunning: boolean = false;
  private sortKeyBackfillRunning: boolean = false;
  private sortKeyBackfillScheduled: boolean = false;

  static get(): FlowRepository {
    return FlowRepository.instance;
  }

  async init(context: common.Context): Promise<void> {
    this.context = context;
    await Database.init(context);
    await this.dao.backfillDomains();
    await this.purgeExpired();
    this.scheduleCardSnapshot();
    this.scheduleBodyBackfill();
    this.scheduleSortKeyBackfill();
  }

  private scheduleSortKeyBackfill(): void {
    // One pass per process: new rows get keys on write, so a second init (test
    // suites do this) must not start another pass racing Database.reset().
    if (this.sortKeyBackfillScheduled) {
      return;
    }
    this.sortKeyBackfillScheduled = true;
    this.sortKeyBackfillRunning = true;
    this.backfillSortKeys().then((): void => {
      this.sortKeyBackfillRunning = false;
    }).catch((error: Object): void => {
      this.sortKeyBackfillRunning = false;
      this.sortKeyBackfillScheduled = false;
      hilog.warn(0x0000, 'flowpage', 'Sort key backfill failed reason=%{public}s', JSON.stringify(error));
    });
  }

  // Idempotent: a second pass over a fully keyed library writes zero rows.
  async backfillSortKeys(): Promise<number> {
    let written = 0;
    for (;;) {
      const touched = await this.dao.backfillSortKeys(200);
      if (touched === 0) {
        break;
      }
      written += touched;
    }
    return written;
  }

  private requireContext(): common.Context {
    if (this.context === undefined) {
      throw new Error('Repository is not initialized');
    }
    return this.context;
  }

  autoSnapshotEnabled(): boolean {
    if (this.context === undefined) {
      return true;
    }
    try {
      const store = preferences.getPreferencesSync(this.context, { name: SETTINGS_NAME });
      const value = store.getSync(AUTO_SNAPSHOT_KEY, true);
      return typeof value === 'boolean' ? value : true;
    } catch (error) {
      return true;
    }
  }

  platformFolderAutoCreateEnabled(): boolean {
    if (this.context === undefined) {
      return false;
    }
    try {
      const store = preferences.getPreferencesSync(this.context, { name: SETTINGS_NAME });
      const value = store.getSync(PLATFORM_FOLDER_KEY, false);
      return typeof value === 'boolean' ? value : false;
    } catch (error) {
      return false;
    }
  }

  async setPlatformFolderAutoCreate(enabled: boolean): Promise<void> {
    const context = this.requireContext();
    const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
    store.putSync(PLATFORM_FOLDER_KEY, enabled);
    await store.flush();
  }

  // Platform identity fallback: a legacy row stores the share-parameter url, so
  // its url_key cannot match the canonical one. Compare the stable key instead
  // of the raw text, and keep P1/P3 as distinct entries.
  private async findPlatformDuplicate(url: string): Promise<Bookmark | undefined> {
    const key = platformKeyOf(url);
    const token = platformTokenOf(url);
    if (key.length === 0 || token.length === 0) {
      return undefined;
    }
    const candidates = await this.dao.findByPlatformToken('', token);
    for (let i = 0; i < candidates.length; i++) {
      if (platformKeyOf(candidates[i].url) === key) {
        return candidates[i];
      }
    }
    return undefined;
  }

  private async folderNameById(id: string): Promise<string> {
    if (id.length === 0) {
      return '';
    }
    const folder = await this.folderDao.findById(id);
    return folder !== undefined ? folder.name : '';
  }

  // Reuse an existing platform folder; never create one unless the user opted
  // in. A same-named manual folder is only reused when that opt-in is on, and
  // its kind stays untouched so it never becomes a platform folder.
  private async resolvePlatformFolder(url: string): Promise<string> {
    const kind = detectPlatform(url);
    if (kind === PlatformKind.NONE) {
      return '';
    }
    const tag = platformKindTag(kind);
    const existing = await this.folderDao.findRootByKind(tag);
    if (existing !== undefined) {
      return existing.id;
    }
    if (!this.platformFolderAutoCreateEnabled()) {
      return '';
    }
    const name = folderNameOf(kind);
    const sameName = await this.folderDao.findByParentAndName('', name);
    if (sameName !== undefined) {
      return sameName.id;
    }
    const id = await this.folderDao.findOrCreate('', name);
    await this.folderDao.setKind(id, tag);
    return id;
  }

  private notify(): void {
    AppState.shared.notifyChanged();
    this.scheduleCardSnapshot();
  }

  private scheduleCardSnapshot(): void {
    if (this.context === undefined) {
      return;
    }
    if (this.cardSnapshotRunning) {
      this.cardSnapshotPending = true;
      return;
    }
    this.cardSnapshotRunning = true;
    this.runCardSnapshot();
  }

  private async runCardSnapshot(): Promise<void> {
    if (this.context === undefined) {
      return;
    }
    try {
      await this.writeCardSnapshot();
      await CardPublisher.publish(this.requireContext());
    } catch (error) {
      hilog.warn(
        0x0000,
        'flowpage',
        'Failed to refresh card snapshot or push cards reason=%{public}s',
        JSON.stringify(error)
      );
    } finally {
      this.cardSnapshotRunning = false;
      if (this.cardSnapshotPending) {
        this.cardSnapshotPending = false;
        this.scheduleCardSnapshot();
      }
    }
  }

  // Fire-and-forget: init() must not wait for a minute-scale conversion of the
  // existing snapshot library. The pass is idempotent and resumes next launch.
  private scheduleBodyBackfill(): void {
    if (this.bodyBackfillRunning) {
      return;
    }
    this.bodyBackfillRunning = true;
    this.backfillBodyIndex().then((): void => {
      this.bodyBackfillRunning = false;
    }).catch((error: Object): void => {
      this.bodyBackfillRunning = false;
      hilog.warn(0x0000, 'flowpage', 'Body index backfill failed reason=%{public}s', JSON.stringify(error));
    });
  }

  // Indexes snapshots that predate bookmark_body (or lost their row). Returns
  // the number of rows written; a second run over the same data writes zero.
  async backfillBodyIndex(): Promise<number> {
    if (this.context === undefined) {
      return 0;
    }
    let written = 0;
    for (;;) {
      const candidates = await this.bodyIndexDao.listSnapshottedRows();
      if (candidates.length === 0) {
        break;
      }
      const indexedAt = await this.bodyIndexDao.indexedSnapshotAtById();
      const missing: BodySnapshotRow[] = [];
      for (let i = 0; i < candidates.length; i++) {
        const known = indexedAt.get(candidates[i].id);
        if (known === undefined || known < candidates[i].snapshotAt) {
          missing.push(candidates[i]);
        }
      }
      if (missing.length === 0) {
        break;
      }
      let wroteThisPass = false;
      for (let start = 0; start < missing.length; start = start + 100) {
        const end = start + 100 < missing.length ? start + 100 : missing.length;
        const batch = missing.slice(start, end);
        const entries: BodyIndexEntry[] = [];
        for (let i = 0; i < batch.length; i++) {
          const content = SnapshotStore.read(batch[i].snapshotPath);
          if (content.length === 0) {
            continue;
          }
          const text = await BodyTextService.extractAsync(content);
          const entry = new BodyIndexEntry();
          entry.id = batch[i].id;
          entry.body = text;
          entry.snapshotAt = batch[i].snapshotAt;
          entries.push(entry);
        }
        if (entries.length === 0) {
          continue;
        }
        await this.bodyIndexDao.upsertManyGuarded(entries);
        written = written + entries.length;
        wroteThisPass = true;
      }
      // Unreadable files can never be indexed; stop instead of looping forever.
      if (!wroteThisPass) {
        break;
      }
    }
    return written;
  }

  private async writeCardSnapshot(): Promise<void> {
    if (this.context === undefined) {
      return;
    }
    // The "最近" 2x4 card keeps the newest items; the today pick prefers the
    // dust pool and only falls back to the newest list when all are read.
    const recent = await this.dao.listForCard(10);
    const dust = await this.dao.listDustPool(50);
    const pool: Bookmark[] = dust.length > 0 ? dust : recent;
    const counts = await this.dao.summaryCounts();
    const store = preferences.getPreferencesSync(this.context, { name: CARD_PREFERENCES_NAME });
    const now = Date.now();
    const poolIds: string[] = [];
    const poolLines: string[] = [];
    for (let i = 0; i < pool.length; i++) {
      poolIds.push(pool[i].id);
      poolLines.push(cardLineOf(pool[i].title, domainOf(pool[i].url), pool[i].id));
    }
    const lastPickRaw = store.getSync(CARD_KEY_TODAY_PICK_ID, '');
    const lastDateRaw = store.getSync(CARD_KEY_PICK_DATE, '');
    const lastPickId = typeof lastPickRaw === 'string' ? lastPickRaw : '';
    const lastPickDate = typeof lastDateRaw === 'string' ? lastDateRaw : '';
    const pickId = resolvePick(poolIds, lastPickId, lastPickDate, now);
    let today: Bookmark | undefined = undefined;
    for (let i = 0; i < pool.length; i++) {
      if (pool[i].id === pickId) {
        today = pool[i];
        break;
      }
    }
    store.putSync(CARD_KEY_TODAY_TITLE, today !== undefined ? cardTitleOf(today.title) : '纸还空着');
    store.putSync(CARD_KEY_TODAY_DOMAIN, today !== undefined ? domainOf(today.url) : '');
    store.putSync(CARD_KEY_TODAY_ID, today !== undefined ? today.id : '');
    store.putSync(CARD_KEY_TODAY_PICK_ID, pickId);
    store.putSync(CARD_KEY_PICK_DATE, dateKeyOf(now));
    store.putSync(CARD_KEY_TOTAL_COUNT, `${counts.total}`);
    const recentLines: string[] = [];
    for (let i = 0; i < recent.length; i++) {
      recentLines.push(cardLineOf(recent[i].title, domainOf(recent[i].url), recent[i].id));
    }
    const recentLimit = recentLines.length < 3 ? recentLines.length : 3;
    store.putSync(CARD_KEY_RECENT_LINES, recentLines.slice(0, recentLimit).join('\n'));
    store.putSync(CARD_KEY_CANDIDATES, poolLines.join('\n'));
    await store.flush();
  }

  // A remote-wins overwrite keeps local-only snapshot fields. Schema 1 records
  // predate folderId/source, schema 2 predate folderId; those stay local until
  // the peer upgrades.
  private carryLocalFields(target: Bookmark, existing: Bookmark, schema: number): void {
    target.snapshotPath = existing.snapshotPath;
    target.snapshotStatus = existing.snapshotStatus;
    target.snapshotAt = existing.snapshotAt;
    if (schema < 2) {
      target.source = existing.source;
    }
    if (schema < 3) {
      target.folderId = existing.folderId;
    }
  }

  async upsertFromRemote(record: SyncRecord, etag: string): Promise<boolean> {
    const tombstone = await this.dao.findTombstone(record.id);
    if (tombstone !== undefined) {
      return false;
    }
    const existing = await this.dao.findById(record.id);
    const bookmark = record.toBookmark();
    if (bookmark.urlKey.length === 0) {
      return false;
    }
    bookmark.remoteEtag = etag;
    bookmark.dirty = false;
    if (existing !== undefined) {
      if (existing.dirty) {
        await this.dao.insertConflict(
          existing.id,
          SyncRecord.fromBookmark(existing).toJson(),
          record.toJson(),
          'lww-remote-wins'
        );
      }
      if (bookmark.linkStatus === 0 && existing.linkStatus !== 0) {
        bookmark.linkStatus = existing.linkStatus;
        bookmark.linkCheckedAt = existing.linkCheckedAt;
      }
      this.carryLocalFields(bookmark, existing, record.schema);
      // The extension only transmits browser-expressible fields; keep the
      // app-only state instead of applying the record's defaults.
      if (isExtensionDevice(record.deviceId)) {
        carryExtensionLocalFields(bookmark, existing);
      }
      bookmark.rev = existing.rev + 1;
      if (bookmark.urlKey !== existing.urlKey) {
        // Moving an existing id onto a URL that another local row owns hits the
        // same unique index as the insert path; converge instead of failing.
        const updateClash = await this.dao.findByUrlKey(bookmark.urlKey);
        if (updateClash !== undefined && updateClash.id !== existing.id) {
          return await this.resolveUrlKeyCollisionOnUpdate(existing, updateClash, record, bookmark);
        }
      }
      await this.dao.update(bookmark);
    } else {
      const collision = await this.dao.findByUrlKey(bookmark.urlKey);
      if (collision !== undefined && collision.id !== bookmark.id) {
        const keptRemote = await this.resolveUrlKeyCollision(collision, record, bookmark);
        if (!keptRemote) {
          return false;
        }
      } else {
        await this.dao.insert(bookmark);
      }
    }
    // A remote record that lands a bookmark live (peer restore, or an edit
    // newer than a local cascade delete) must also un-dangle its folder
    // chain, or the revived bookmark hides forever under a soft-deleted
    // folder. No notify(): sync methods refresh once via afterSync().
    if (!bookmark.deleted && bookmark.folderId.length > 0) {
      await this.folderDao.restoreChain(bookmark.folderId);
    }
    return true;
  }

  // Two clients can describe the same URL under different ids: url_key is a
  // unique index, so without this convergence the loser's insert would fail
  // the whole sync round (design D6). LWW picks the survivor; the loser gets a
  // tombstone so the peer deletes its copy on a later round. Returns true when
  // the remote row was kept and inserted.
  private async resolveUrlKeyCollision(
    local: Bookmark,
    record: SyncRecord,
    bookmark: Bookmark
  ): Promise<boolean> {
    await this.dao.insertConflict(
      local.id,
      SyncRecord.fromBookmark(local).toJson(),
      record.toJson(),
      'url-key-collision'
    );
    if (!remoteWinsUrlKeyCollision(local.updatedAt, record.updatedAt)) {
      // Local wins. The remote file is skipped from now on because the id is
      // tombstoned; the tombstone phase uploads it and removes the file on the
      // next round.
      await this.dao.addTombstone(record.id, record.id);
      return false;
    }
    if (isExtensionDevice(record.deviceId)) {
      carryExtensionLocalFields(bookmark, local);
    }
    // Keep the loser's snapshot file and body index with the survivor (the
    // path is id-keyed but remains readable), then drop the losing row so the
    // unique url_key index accepts the winner.
    carrySnapshotFields(bookmark, local);
    await this.bodyIndexDao.copyTo(local.id, bookmark.id);
    await this.bodyIndexDao.deleteById(local.id);
    await this.dao.purge(local.id);
    await this.dao.insert(bookmark);
    return true;
  }

  // The remote record's id already exists locally but its URL now collides
  // with another local row. LWW picks between the incoming record and the row
  // that owns the URL; the loser leaves a tombstone either way.
  private async resolveUrlKeyCollisionOnUpdate(
    existing: Bookmark,
    clash: Bookmark,
    record: SyncRecord,
    bookmark: Bookmark
  ): Promise<boolean> {
    await this.dao.insertConflict(
      existing.id,
      SyncRecord.fromBookmark(existing).toJson(),
      record.toJson(),
      'url-key-collision'
    );
    if (!remoteWinsUrlKeyCollision(clash.updatedAt, record.updatedAt)) {
      // The row that already owns the URL wins. The incoming identity had the
      // same id as `existing`, so that row (and its remote file) must go.
      await this.dao.purge(existing.id);
      return false;
    }
    if (isExtensionDevice(record.deviceId)) {
      carryExtensionLocalFields(bookmark, clash);
    }
    carrySnapshotFields(bookmark, clash);
    await this.bodyIndexDao.copyTo(clash.id, existing.id);
    await this.bodyIndexDao.deleteById(clash.id);
    await this.dao.purge(clash.id);
    await this.dao.update(bookmark);
    return true;
  }

  async setLinkStatus(id: string, status: number): Promise<void> {
    await this.dao.setLinkStatus(id, status, Date.now());
  }

  async setRemoteEtagIfUnchanged(
    id: string,
    etag: string,
    expectedRev: number,
    expectedUpdatedAt: number
  ): Promise<boolean> {
    return this.dao.setRemoteEtagIfUnchanged(id, etag, expectedRev, expectedUpdatedAt);
  }

  async clearRemoteEtags(): Promise<void> {
    await this.dao.clearRemoteEtags();
    await this.folderDao.clearRemoteEtags();
  }

  async listAllFolders(): Promise<Folder[]> {
    return this.folderDao.listAll(true);
  }

  async getFolder(id: string): Promise<Folder | undefined> {
    return this.folderDao.findById(id);
  }

  async folderTree(): Promise<FolderNode[]> {
    const folders = await this.folderDao.listAll(false);
    const counts = await this.folderDao.countByFolder();
    return buildFolderTree(folders, counts);
  }

  async createFolder(parentId: string, name: string): Promise<Folder | undefined> {
    const folder = await this.folderDao.create(parentId, name);
    if (folder !== undefined) {
      this.notify();
    }
    return folder;
  }

  async renameFolder(id: string, name: string): Promise<boolean> {
    const renamed = await this.folderDao.rename(id, name);
    if (renamed) {
      this.notify();
    }
    return renamed;
  }

  async moveFolder(id: string, newParentId: string): Promise<boolean> {
    const moved = await this.folderDao.move(id, newParentId);
    if (moved) {
      this.notify();
    }
    return moved;
  }

  async deleteFolderCascade(id: string): Promise<number> {
    const affected = await this.folderDao.cascadeSoftDelete(id);
    this.notify();
    return affected;
  }

  async setBookmarkFolder(id: string, folderId: string): Promise<void> {
    await this.dao.setFolder(id, folderId);
    this.notify();
  }

  // Folder subtree as a filter id set: the folder itself plus live descendants.
  async subtreeFolderIds(id: string): Promise<string[]> {
    return [id].concat(await this.folderDao.descendantIds(id));
  }

  async countFolderBookmarks(id: string): Promise<number> {
    const ids = await this.subtreeFolderIds(id);
    const counts = await this.folderDao.countByFolder();
    let total = 0;
    for (let i = 0; i < ids.length; i++) {
      const count = counts.get(ids[i]);
      total = total + (count !== undefined ? count : 0);
    }
    return total;
  }

  // Batch operations for the folder page multi-select mode: DAO calls loop
  // here and notify() fires once, so the UI and cards refresh a single time.
  async batchMove(bookmarkIds: string[], folderIds: string[], targetFolderId: string): Promise<BatchOutcome> {
    const outcome = new BatchOutcome();
    for (let i = 0; i < bookmarkIds.length; i++) {
      await this.dao.setFolder(bookmarkIds[i], targetFolderId);
      outcome.done = outcome.done + 1;
    }
    for (let i = 0; i < folderIds.length; i++) {
      const moved = await this.folderDao.move(folderIds[i], targetFolderId, true);
      if (moved) {
        outcome.done = outcome.done + 1;
      } else {
        outcome.skipped = outcome.skipped + 1;
      }
    }
    if (outcome.done > 0) {
      this.notify();
    }
    return outcome;
  }

  // One level up for every selected item: a bookmark lands in its folder's
  // parent, a folder in its parent's parent. Root-level items are skipped.
  async batchMoveOut(bookmarkIds: string[], folderIds: string[]): Promise<BatchOutcome> {
    const outcome = new BatchOutcome();
    for (let i = 0; i < bookmarkIds.length; i++) {
      const bookmark = await this.dao.findById(bookmarkIds[i]);
      if (bookmark === undefined || bookmark.deleted || bookmark.folderId.length === 0) {
        outcome.skipped = outcome.skipped + 1;
        continue;
      }
      const folder = await this.folderDao.findById(bookmark.folderId);
      if (folder === undefined || folder.deleted) {
        outcome.skipped = outcome.skipped + 1;
        continue;
      }
      await this.dao.setFolder(bookmark.id, folder.parentId);
      outcome.done = outcome.done + 1;
    }
    for (let i = 0; i < folderIds.length; i++) {
      const folder = await this.folderDao.findById(folderIds[i]);
      if (folder === undefined || folder.deleted || folder.parentId.length === 0) {
        outcome.skipped = outcome.skipped + 1;
        continue;
      }
      const parent = await this.folderDao.findById(folder.parentId);
      if (parent === undefined || parent.deleted) {
        outcome.skipped = outcome.skipped + 1;
        continue;
      }
      const moved = await this.folderDao.move(folder.id, parent.parentId, true);
      if (moved) {
        outcome.done = outcome.done + 1;
      } else {
        outcome.skipped = outcome.skipped + 1;
      }
    }
    if (outcome.done > 0) {
      this.notify();
    }
    return outcome;
  }

  // Impact summary for the mixed-selection delete confirmation: loose books
  // sitting inside a selected subtree are counted once, with the subtree.
  async batchDeleteImpact(bookmarkIds: string[], folderIds: string[]): Promise<BatchImpact> {
    const impact = new BatchImpact();
    impact.folders = folderIds.length;
    const subtreeIds = new Set<string>();
    for (let i = 0; i < folderIds.length; i++) {
      const ids = await this.subtreeFolderIds(folderIds[i]);
      for (let j = 0; j < ids.length; j++) {
        subtreeIds.add(ids[j]);
      }
    }
    const counts = await this.folderDao.countByFolder();
    let subtreeBooks = 0;
    subtreeIds.forEach((folderId: string): void => {
      const count = counts.get(folderId);
      subtreeBooks = subtreeBooks + (count !== undefined ? count : 0);
    });
    let looseBooks = 0;
    for (let i = 0; i < bookmarkIds.length; i++) {
      const bookmark = await this.dao.findById(bookmarkIds[i]);
      if (bookmark !== undefined && bookmark.folderId.length > 0 && subtreeIds.has(bookmark.folderId)) {
        continue;
      }
      looseBooks = looseBooks + 1;
    }
    impact.looseBooks = looseBooks;
    impact.subtreeBooks = subtreeBooks;
    return impact;
  }

  // Soft delete only, trash + purge-tombstone semantics unchanged: folders
  // cascade through FolderDao, bookmarks reuse softDeleteMany.
  async batchDelete(bookmarkIds: string[], folderIds: string[]): Promise<BatchOutcome> {
    const outcome = new BatchOutcome();
    if (bookmarkIds.length > 0) {
      await this.dao.softDeleteMany(bookmarkIds);
      outcome.done = outcome.done + bookmarkIds.length;
    }
    for (let i = 0; i < folderIds.length; i++) {
      const folder = await this.folderDao.findById(folderIds[i]);
      if (folder === undefined || folder.deleted) {
        outcome.skipped = outcome.skipped + 1;
        continue;
      }
      await this.folderDao.cascadeSoftDelete(folderIds[i]);
      outcome.done = outcome.done + 1;
    }
    if (outcome.done > 0) {
      this.notify();
    }
    return outcome;
  }

  async setFolderEtagIfUnchanged(
    id: string,
    etag: string,
    expectedRev: number,
    expectedUpdatedAt: number
  ): Promise<boolean> {
    return this.folderDao.setFolderEtagIfUnchanged(id, etag, expectedRev, expectedUpdatedAt);
  }

  // Folders resolve LWW without conflict records: the bookmark conflict UI has
  // no folder shape, and a lost rename is recoverable by renaming again.
  async upsertFolderFromRemote(record: FolderSyncRecord, etag: string): Promise<boolean> {
    const tombstone = await this.dao.findTombstone(record.id);
    if (tombstone !== undefined) {
      return false;
    }
    const folder = record.toFolder();
    if (folder.name.length === 0) {
      return false;
    }
    folder.remoteEtag = etag;
    folder.dirty = false;
    // Two devices (or two imports of the same HTML) can create same-name
    // siblings with different ids; land the loser under a deduped name
    // instead of tripping the partial unique index on every sync.
    folder.name = await this.folderDao.dedupedName(folder.parentId, folder.name, folder.id);
    const existing = await this.folderDao.findById(folder.id);
    if (existing !== undefined) {
      folder.rev = existing.rev + 1;
      await this.folderDao.update(folder);
    } else {
      await this.folderDao.insert(folder);
    }
    return true;
  }

  async purgeFolderFromRemote(id: string): Promise<void> {
    await this.folderDao.purgeLocal(id);
    await this.dao.removeTombstone(id);
  }

  afterSync(): void {
    this.notify();
  }

  async listAll(includeDeleted: boolean): Promise<Bookmark[]> {
    return this.dao.listAll(includeDeleted);
  }

  async queryPage(query: BookmarkQuery, offset: number, limit: number): Promise<BookmarkPage> {
    const rows = await this.dao.queryPage(query, offset, limit);
    const page = new BookmarkPage();
    page.hasMore = rows.length > limit;
    if (page.hasMore) {
      rows.pop();
    }
    page.items = rows;
    const keyword = query.keyword.trim();
    if (keyword.length > 0 && rows.length > 0) {
      const ids: string[] = [];
      for (let i = 0; i < rows.length; i++) {
        ids.push(rows[i].id);
      }
      const hits: BodyTextRow[] = await this.bodyIndexDao.searchBodies(ids, keyword);
      const snippets = new Map<string, string>();
      for (let i = 0; i < hits.length; i++) {
        snippets.set(hits[i].id, extractSnippet(hits[i].body, keyword));
      }
      page.bodyHits = snippets;
    }
    return page;
  }

  async listInitialCounts(query: BookmarkQuery): Promise<Map<string, number>> {
    return this.dao.listInitialCounts(query);
  }

  async countBeforeInitial(query: BookmarkQuery, initial: string): Promise<number> {
    return this.dao.countBeforeInitial(query, initial);
  }

  async countToday(): Promise<number> {
    const start = new Date();
    start.setHours(0, 0, 0, 0);
    return this.dao.countCreatedSince(start.getTime());
  }

  // Snapshot is the source of truth; a failed index write must not sink the
  // metadata/extract write. The startup backfill repairs the missing row.
  private async indexSnapshotBody(id: string, article: ArticleDocument, snapshotAt: number): Promise<void> {
    try {
      await this.bodyIndexDao.upsertGuardedBySnapshotAt(id, article.plainText().toLowerCase(), snapshotAt);
    } catch (error) {
      hilog.warn(0x0000, 'flowpage', 'Failed to index snapshot body id=%{public}s', id);
    }
  }

  async get(id: string): Promise<Bookmark | undefined> {
    return this.dao.findById(id);
  }

  async summary(): Promise<LibrarySummary> {
    const counts = await this.dao.summaryCounts();
    const summary = new LibrarySummary();
    summary.total = counts.total;
    summary.unread = counts.unread;
    summary.starred = counts.starred;
    summary.archived = counts.archived;
    summary.trash = counts.trash;
    return summary;
  }

  async saveUrl(
    rawUrl: string,
    title: string,
    tags: string[],
    note: string,
    source: number
  ): Promise<SaveOutcome> {
    // The intake already owns short-link expansion (platform-link spec); doing
    // it here covers every single-link entrance, not just the share sheet.
    // Expansion is a no-op for non-short links and falls back to the raw value.
    const expanded = await PlatformLinkResolver.expand(rawUrl);
    const canonical = canonicalize(expanded);
    const normalized = normalizeUrl(canonical);
    if (normalized.length === 0) {
      throw new Error('Invalid URL');
    }
    const existing = await this.dao.findByUrlKey(normalized);
    const outcome = new SaveOutcome();
    if (existing !== undefined) {
      // Re-saving is the only path an already-captured row takes, so a
      // visitor-wall title captured before the guard must be healed here too.
      if (isBlockedPage(existing.title, '')) {
        existing.title = domainOf(existing.url);
        existing.updatedAt = Date.now();
        existing.rev = existing.rev + 1;
        existing.dirty = true;
        await this.dao.update(existing);
        this.notify();
      }
      if (existing.deleted) {
        existing.deleted = false;
        existing.updatedAt = Date.now();
        existing.rev = existing.rev + 1;
        existing.dirty = true;
        await this.dao.update(existing);
        outcome.bookmark = existing;
        outcome.created = true;
        outcome.folderName = await this.folderNameById(existing.folderId);
        this.notify();
        return outcome;
      }
      outcome.bookmark = existing;
      outcome.created = false;
      outcome.folderName = await this.folderNameById(existing.folderId);
      return outcome;
    }

    const duplicate = await this.findPlatformDuplicate(canonical);
    if (duplicate !== undefined) {
      // A legacy row that still carries share params only reaches this
      // platform-key fallback, never the exact url_key branch above, so heal
      // its visitor-wall title here too.
      if (isBlockedPage(duplicate.title, '')) {
        duplicate.title = domainOf(duplicate.url);
        duplicate.updatedAt = Date.now();
        duplicate.rev = duplicate.rev + 1;
        duplicate.dirty = true;
        await this.dao.update(duplicate);
        this.notify();
      }
      outcome.bookmark = duplicate;
      outcome.created = false;
      outcome.folderName = await this.folderNameById(duplicate.folderId);
      return outcome;
    }

    // A share sheet can hand over the page title of a login/visitor wall;
    // never let that become the bookmark title.
    const bookmark = Bookmark.create(canonical, isBlockedPage(title, '') ? '' : title, source);
    bookmark.tags = tags;
    bookmark.note = note;
    bookmark.siteName = domainOf(canonical);
    const platformFolderId = await this.resolvePlatformFolder(canonical);
    if (platformFolderId.length > 0) {
      bookmark.folderId = platformFolderId;
    }
    bookmark.rebuildSearch();
    await this.dao.insert(bookmark);
    outcome.bookmark = bookmark;
    outcome.created = true;
    outcome.folderName = await this.folderNameById(bookmark.folderId);
    this.notify();
    return outcome;
  }

  // Batch intake (multi-URL paste / drag-in): same per-URL dedupe semantics
  // as saveUrl, one notify() for the whole batch. Metadata is deliberately
  // not fetched here — a dropped batch must not fire N network requests;
  // rows surface the domain via siteName until opened.
  async saveUrls(rawUrls: string[], source: number): Promise<BatchOutcome> {
    const outcome = new BatchOutcome();
    let changed = false;
    for (let i = 0; i < rawUrls.length; i++) {
      // Explicit-scheme gate: normalizeUrl would happily promote bare CJK
      // text to a https:// hostname, which must never land in the library.
      const lower = rawUrls[i].toLowerCase();
      if (!lower.startsWith('http://') && !lower.startsWith('https://')) {
        continue;
      }
      const normalized = normalizeUrl(rawUrls[i]);
      if (normalized.length === 0) {
        continue;
      }
      const existing = await this.dao.findByUrlKey(normalized);
      if (existing !== undefined && !existing.deleted) {
        outcome.skipped = outcome.skipped + 1;
        continue;
      }
      if (existing !== undefined) {
        existing.deleted = false;
        existing.updatedAt = Date.now();
        existing.rev = existing.rev + 1;
        existing.dirty = true;
        await this.dao.update(existing);
      } else {
        const bookmark = Bookmark.create(rawUrls[i], '', source);
        bookmark.siteName = domainOf(rawUrls[i]);
        bookmark.rebuildSearch();
        await this.dao.insert(bookmark);
      }
      outcome.done = outcome.done + 1;
      changed = true;
    }
    if (changed) {
      this.notify();
    }
    return outcome;
  }

  async applyMetadata(id: string): Promise<MetadataApplyResult> {
    const bookmark = await this.dao.findById(id);
    if (bookmark === undefined) {
      return MetadataApplyResult.FAILED;
    }
    const autoSnapshot = this.autoSnapshotEnabled();
    let metadata = new MetadataResult();
    // Weibo answers logged-out raw HTTP with a visitor wall (HTTP 200), so a
    // plain fetch can only pollute the row. Body completion belongs to the
    // device-side visible-session extractor, the same split as Zhihu.
    if (detectPlatform(bookmark.url) === PlatformKind.WEIBO) {
      hilog.info(0x0000, 'flowpage', 'applyMetadata weibo visitor-wall skip url=%{public}s', bookmark.url);
      return MetadataApplyResult.FAILED;
    }
    // Douyin answers logged-out raw HTTP with a 200 error shell (slogan
    // title + "open in app" body), so a plain fetch can only pollute the
    // row. Body completion belongs to the device-side visible-session
    // extractor, the same split as Zhihu/Weibo.
    if (detectPlatform(bookmark.url) === PlatformKind.DOUYIN) {
      hilog.info(0x0000, 'flowpage', 'applyMetadata douyin error-shell skip url=%{public}s', bookmark.url);
      return MetadataApplyResult.FAILED;
    }
    const bilibiliVisible = detectPlatform(bookmark.url) === PlatformKind.BILIBILI &&
      needsVisibleExtract(bookmark.url);
    // Opus pages are SSR, so the body can be fetched and parsed now. Legacy
    // dynamics (t.bilibili.com) stay shell-only and keep the deferred path.
    const bilibiliOpus = bilibiliVisible && isBilibiliOpusUrl(bookmark.url);
    if (detectPlatform(bookmark.url) === PlatformKind.BILIBILI) {
      if (bilibiliVisible) {
        metadata = await MetadataService.fetch(bookmark.url, bilibiliOpus ? autoSnapshot : false, true);
      } else {
        metadata = await BilibiliMetadata.fetch(platformTokenOf(bookmark.url));
      }
    }
    const bilibiliHit = metadata.success && detectPlatform(bookmark.url) === PlatformKind.BILIBILI &&
      !needsVisibleExtract(bookmark.url);
    if (!bilibiliHit && !bilibiliVisible) {
      metadata = await MetadataService.fetch(bookmark.url, autoSnapshot, true);
    }
    if (!metadata.success) {
      hilog.warn(0x0000, 'flowpage', 'applyMetadata failed url=%{public}s', bookmark.url);
      return MetadataApplyResult.FAILED;
    }
    const currentTitle = bookmark.title.trim();
    const fallback = domainOf(bookmark.url);
    if (metadata.title.length > 0 && canReplaceMetadataTitle(bookmark.url, currentTitle, fallback)) {
      bookmark.title = metadata.title;
    }
    if (metadata.description.length > 0) {
      bookmark.description = metadata.description;
    }
    if (metadata.siteName.length > 0) {
      bookmark.siteName = metadata.siteName;
    }
    if (metadata.faviconUrl.length > 0) {
      bookmark.faviconUrl = metadata.faviconUrl;
    }
    if (metadata.coverUrl.length > 0) {
      bookmark.coverUrl = metadata.coverUrl;
    }
    // Legacy dynamics still hand the body to the visible-session extractor.
    // An opus row whose SSR body parsed now falls through to the normal
    // snapshot write below instead of deferring.
    if (bilibiliVisible &&
      !shouldWriteBilibiliOpusSnapshot(bilibiliOpus, autoSnapshot, metadata.article.blocks.length > 0)) {
      bookmark.updatedAt = Date.now();
      bookmark.rev = bookmark.rev + 1;
      bookmark.dirty = true;
      bookmark.rebuildSearch();
      await this.dao.update(bookmark);
      this.notify();
      hilog.info(0x0000, 'flowpage',
        'applyMetadata bilibili visible-extract deferred url=%{public}s', bookmark.url);
      return MetadataApplyResult.EMPTY;
    }
    // A view-endpoint hit now carries a video block as its article body, so a
    // B站 video row flows through the normal snapshot write below (the reader
    // renders the video card) instead of being marked OFF.
    const hadSnapshot = SnapshotStore.isReadable(bookmark.snapshotPath);
    const outcome = classifyMetadataWrite(
      true,
      autoSnapshot,
      hadSnapshot,
      metadata.article.blocks.length > 0
    );
    if (outcome === MetadataApplyResult.WROTE_SNAPSHOT) {
      const previous = hadSnapshot ? SnapshotStore.readArticle(bookmark.snapshotPath) : new ArticleDocument();
      const path = SnapshotStore.saveArticle(this.requireContext(), bookmark.id, metadata.article);
      bookmark.snapshotPath = path;
      bookmark.snapshotStatus = SnapshotStatus.DONE;
      bookmark.snapshotAt = Date.now();
      await this.indexSnapshotBody(bookmark.id, metadata.article, bookmark.snapshotAt);
      if (ArticleSignature.differs(previous, metadata.article)) {
        ReaderPrefs.clearPosition(this.requireContext(), bookmark.id);
      }
    } else if (outcome === MetadataApplyResult.KEPT_OLD) {
      bookmark.snapshotStatus = SnapshotStatus.DONE;
    } else if (outcome === MetadataApplyResult.EMPTY) {
      bookmark.snapshotStatus = autoSnapshot ? SnapshotStatus.FAILED : SnapshotStatus.OFF;
    }
    bookmark.updatedAt = Date.now();
    bookmark.rev = bookmark.rev + 1;
    bookmark.dirty = true;
    bookmark.rebuildSearch();
    await this.dao.update(bookmark);
    this.notify();
    if (outcome === MetadataApplyResult.EMPTY) {
      hilog.info(0x0000, 'flowpage', 'applyMetadata no article url=%{public}s', bookmark.url);
    }
    return outcome;
  }

  // D14 device-side body path: the reading layer extracts the live DOM for a
  // bookmark URL and writes the snapshot back so the row reopens in reader
  // mode without another fetch. The caller gates on the live page URL
  // matching the bookmark URL; OFF rows (no article body exists) are skipped.
  // Extracted hashtags (douyin topics) union-merge into the existing tags:
  // idempotent, never removes, riding the same rev/dirty/notify write.
  async applyWebExtract(id: string, article: ArticleDocument, title: string,
    tags: string[] = []): Promise<boolean> {
    const bookmark = await this.dao.findById(id);
    if (bookmark === undefined || article.blocks.length === 0 || bookmark.snapshotStatus === SnapshotStatus.OFF) {
      return false;
    }
    const previous = SnapshotStore.isReadable(bookmark.snapshotPath)
      ? SnapshotStore.readArticle(bookmark.snapshotPath)
      : new ArticleDocument();
    const path = SnapshotStore.saveArticle(this.requireContext(), bookmark.id, article);
    bookmark.snapshotPath = path;
    bookmark.snapshotStatus = SnapshotStatus.DONE;
    bookmark.snapshotAt = Date.now();
    await this.indexSnapshotBody(bookmark.id, article, bookmark.snapshotAt);
    const currentTitle = bookmark.title.trim();
    const fallback = domainOf(bookmark.url);
    const providedTitle = title.trim();
    // A wall/generic current title yields to a clean extracted title first
    // (the douyin caption becomes the bookmark title on visible extract);
    // rows captured before the visitor-wall guard keep the restore-to-fallback
    // behavior when no clean title is available. The provided title itself
    // must not be a wall title: some callers forward entry.title, which may
    // still carry the wall.
    if (providedTitle.length > 0 && !isBlockedPage(providedTitle, '') &&
      (isBlockedPage(currentTitle, '') ||
        canReplaceMetadataTitle(bookmark.url, currentTitle, fallback))) {
      bookmark.title = providedTitle;
    } else if (isBlockedPage(currentTitle, '')) {
      bookmark.title = fallback;
    }
    if (tags.length > 0) {
      const merged = bookmark.tags.slice();
      const seen = new Set<string>();
      for (let i = 0; i < merged.length; i++) {
        seen.add(merged[i]);
      }
      for (let i = 0; i < tags.length; i++) {
        const name = tags[i].trim();
        if (name.length > 0 && !seen.has(name)) {
          seen.add(name);
          merged.push(name);
        }
      }
      if (merged.length !== bookmark.tags.length) {
        bookmark.tags = merged;
      }
    }
    if (ArticleSignature.differs(previous, article)) {
      ReaderPrefs.clearPosition(this.requireContext(), bookmark.id);
    }
    bookmark.updatedAt = Date.now();
    bookmark.rev = bookmark.rev + 1;
    bookmark.dirty = true;
    bookmark.rebuildSearch();
    await this.dao.update(bookmark);
    this.notify();
    return true;
  }

  async loadArticle(bookmark: Bookmark, transport?: SyncTransport): Promise<ArticleDocument> {
    if (bookmark.snapshotPath.length > 0 && SnapshotStore.isReadable(bookmark.snapshotPath)) {
      return SnapshotStore.readArticle(bookmark.snapshotPath);
    }
    if (this.context === undefined) {
      return new ArticleDocument();
    }
    // Local-first: an existing canonical file on disk blocks any remote fetch,
    // even when the DB path column is stale/empty.
    const canonical = SnapshotStore.pathFor(this.context, bookmark.id);
    if (SnapshotStore.isReadable(canonical)) {
      return SnapshotStore.readArticle(canonical);
    }
    // Respect a user who turned auto-snapshot off for this bookmark.
    if (bookmark.snapshotStatus === SnapshotStatus.OFF) {
      return new ArticleDocument();
    }
    // Only fetch when no readable local snapshot exists and the remote index
    // (switch on) lists one. Existing snapshots are never replaced.
    const fetched = await SnapshotSyncService.tryFetch(this.context, bookmark.id, transport);
    if (fetched.path.length === 0) {
      if (fetched.failed) {
        AppState.shared.toast('正文快照下载失败，稍后再试');
      }
      return new ArticleDocument();
    }
    const article = SnapshotStore.readArticle(fetched.path);
    const snapshotAt = Date.now();
    await this.dao.setSnapshot(bookmark.id, fetched.path, SnapshotStatus.DONE, snapshotAt);
    bookmark.snapshotPath = fetched.path;
    bookmark.snapshotStatus = SnapshotStatus.DONE;
    bookmark.snapshotAt = snapshotAt;
    if (article.blocks.length > 0) {
      await this.indexSnapshotBody(bookmark.id, article, snapshotAt);
    }
    this.notify();
    return article;
  }

  async setStarred(id: string, starred: boolean): Promise<void> {
    await this.dao.setStarred(id, starred);
    this.notify();
  }

  async setStarredMany(ids: string[], starred: boolean): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    await this.dao.setStarredMany(ids, starred);
    this.notify();
  }

  async setArchived(id: string, archived: boolean): Promise<void> {
    await this.dao.setArchived(id, archived);
    this.notify();
  }

  async setArchivedMany(ids: string[], archived: boolean): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    await this.dao.setArchivedMany(ids, archived);
    this.notify();
  }

  async setRead(id: string, state: number): Promise<void> {
    await this.dao.setReadState(id, state);
    this.notify();
  }

  async setReadMany(ids: string[], state: number): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    await this.dao.setReadStateMany(ids, state);
    this.notify();
  }

  async setTitle(id: string, title: string): Promise<void> {
    await this.dao.setTitle(id, title);
    this.notify();
  }

  async setNote(id: string, note: string): Promise<void> {
    await this.dao.setNote(id, note);
    this.notify();
  }

  async appendExcerpt(id: string, text: string): Promise<string> {
    const next = await this.dao.appendExcerpt(id, text);
    if (next.length > 0) {
      this.notify();
    }
    return next;
  }

  async setTags(id: string, tags: string[]): Promise<void> {
    const bookmark = await this.dao.findById(id);
    if (bookmark === undefined) {
      return;
    }
    bookmark.tags = tags;
    bookmark.updatedAt = Date.now();
    bookmark.rev = bookmark.rev + 1;
    bookmark.dirty = true;
    bookmark.rebuildSearch();
    await this.dao.update(bookmark);
    this.notify();
  }

  async saveEdits(id: string, title: string, note: string, excerpt: string, tags: string[]): Promise<void> {
    const updated = await this.dao.editContent(id, title, note, excerpt, tags);
    if (updated !== undefined) {
      this.notify();
    }
  }

  async delete(id: string): Promise<void> {
    await this.dao.softDelete(id);
    this.notify();
  }

  async deleteMany(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    await this.dao.softDeleteMany(ids);
    this.notify();
  }

  async restore(id: string): Promise<void> {
    await this.restoreWithFolderChains([id]);
    this.notify();
  }

  async restoreMany(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    await this.restoreWithFolderChains(ids);
    this.notify();
  }

  // Folder ids are read before the bookmark flip (it never touches
  // folder_id, but reading first keeps that an implementation detail) and
  // each distinct chain is revived once; restoreChain is idempotent for
  // already-live folders.
  private async restoreWithFolderChains(ids: string[]): Promise<void> {
    const folderIds = new Set<string>();
    for (let i = 0; i < ids.length; i++) {
      const bookmark = await this.dao.findById(ids[i]);
      if (bookmark !== undefined && bookmark.folderId.length > 0) {
        folderIds.add(bookmark.folderId);
      }
    }
    await this.dao.restoreMany(ids);
    const chains: string[] = [];
    folderIds.forEach((folderId: string): void => {
      chains.push(folderId);
    });
    for (let i = 0; i < chains.length; i++) {
      await this.folderDao.restoreChain(chains[i]);
    }
  }

  private async purgeOne(id: string): Promise<void> {
    const bookmark = await this.dao.findById(id);
    if (bookmark !== undefined) {
      SnapshotStore.remove(bookmark.snapshotPath);
    }
    if (this.context !== undefined) {
      SnapshotStore.removeById(this.context, id);
      ReaderPrefs.clearPosition(this.context, id);
    }
    await this.bodyIndexDao.deleteById(id);
    await this.dao.purge(id);
  }

  async purge(id: string): Promise<void> {
    await this.purgeOne(id);
    this.notify();
  }

  async purgeMany(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    for (let i = 0; i < ids.length; i++) {
      await this.purgeOne(ids[i]);
    }
    this.notify();
  }

  async purgeExpired(): Promise<number> {
    const ids = await this.dao.listExpiredIds(30);
    for (let i = 0; i < ids.length; i++) {
      await this.purgeOne(ids[i]);
    }
    // Folder rows leave after their bookmarks: tombstone first so the delete
    // cannot resurrect on a peer.
    const folderIds = await this.folderDao.listExpiredFolderIds(30);
    for (let i = 0; i < folderIds.length; i++) {
      await this.dao.addTombstone(folderIds[i], folderIds[i]);
      await this.folderDao.purgeLocal(folderIds[i]);
    }
    if (ids.length > 0 || folderIds.length > 0) {
      this.notify();
    }
    return ids.length;
  }

  async purgeFromRemote(id: string): Promise<void> {
    const bookmark = await this.dao.findById(id);
    if (bookmark !== undefined) {
      SnapshotStore.remove(bookmark.snapshotPath);
      await this.dao.purgeLocal(id);
    }
    if (this.context !== undefined) {
      SnapshotStore.removeById(this.context, id);
      ReaderPrefs.clearPosition(this.context, id);
    }
    await this.bodyIndexDao.deleteById(id);
    await this.dao.removeTombstone(id);
  }

  async listTombstones(): Promise<Tombstone[]> {
    return this.dao.listTombstones();
  }

  async removeTombstone(id: string): Promise<void> {
    await this.dao.removeTombstone(id);
  }

  async markTombstoneFailed(id: string, message: string): Promise<void> {
    await this.dao.markTombstoneFailed(id, message);
  }

  async listTags(): Promise<TagCount[]> {
    return this.dao.listTags();
  }

  async renameTag(id: string, name: string): Promise<boolean> {
    const merged = await this.dao.renameTag(id, name);
    this.notify();
    return merged;
  }

  async deleteTag(id: string): Promise<void> {
    await this.dao.deleteTag(id);
    this.notify();
  }

  async mergeTags(sourceId: string, targetId: string): Promise<void> {
    if (sourceId === targetId) {
      return;
    }
    await this.dao.mergeTags(sourceId, targetId);
    this.notify();
  }

  async countConflicts(): Promise<number> {
    return this.dao.countConflicts();
  }

  async listConflicts(): Promise<ConflictRecord[]> {
    return this.dao.listConflicts();
  }

  async resolveConflict(conflictId: string, useLocal: boolean): Promise<boolean> {
    const conflicts = await this.dao.listConflicts();
    let target: ConflictRecord | undefined = undefined;
    for (let i = 0; i < conflicts.length; i++) {
      if (conflicts[i].id === conflictId) {
        target = conflicts[i];
        break;
      }
    }
    if (target === undefined) {
      return false;
    }
    const record = SyncRecord.parse(useLocal ? target.localJson : target.remoteJson);
    const chosen = record.toBookmark();
    if (chosen.urlKey.length === 0) {
      return false;
    }
    const existing = await this.dao.findById(target.bookmarkId);
    if (existing === undefined) {
      const tombstone = await this.dao.findTombstone(target.bookmarkId);
      if (tombstone !== undefined) {
        return false;
      }
      chosen.rev = chosen.rev + 1;
      chosen.updatedAt = Date.now();
      chosen.dirty = true;
      await this.dao.insert(chosen);
    } else {
      this.carryLocalFields(chosen, existing, record.schema);
      chosen.remoteEtag = existing.remoteEtag;
      chosen.rev = existing.rev + 1;
      chosen.updatedAt = Date.now();
      chosen.dirty = true;
      await this.dao.update(chosen);
    }
    await this.dao.deleteConflict(conflictId);
    this.notify();
    return true;
  }

  async previewHtml(html: string): Promise<ImportPreview> {
    const parsed = BookmarkHtmlParser.parseAll(html);
    const preview = new ImportPreview();
    preview.total = parsed.items.length;
    preview.folderCount = BookmarkHtmlParser.countFolders(parsed.items);
    preview.invalidCount = parsed.invalidCount;
    preview.duplicateCount = parsed.inFileDuplicates;
    const existingSources = await this.dao.listUrlKeySources();
    for (let i = 0; i < parsed.items.length; i++) {
      const normalized = normalizeUrl(parsed.items[i].url);
      if (normalized.length === 0) {
        preview.invalidCount = preview.invalidCount + 1;
        continue;
      }
      const source = existingSources.get(normalized);
      if (source !== undefined) {
        preview.duplicateCount = preview.duplicateCount + 1;
        if (source === BookmarkSource.IMPORT) {
          preview.mergeableCount = preview.mergeableCount + 1;
        }
        continue;
      }
      preview.importable = preview.importable + 1;
    }
    return preview;
  }

  // Resolves one imported path into a folder chain, creating missing levels.
  // Shared cache keys make an import batch O(distinct paths) in DB round trips.
  private async resolveFolderChain(segments: string[], cache: Map<string, string>): Promise<string> {
    let parentId = '';
    for (let i = 0; i < segments.length; i++) {
      if (segments[i].length === 0) {
        continue;
      }
      parentId = await this.folderDao.findOrCreate(parentId, segments[i], cache);
    }
    return parentId;
  }

  // Applies the browser semantic marker (toolbar/unfiled) to the top folder
  // once per import batch; setKind is idempotent, repeated imports stay
  // sync-silent (D13).
  private async applyTopFolderMark(
    topName: string,
    topId: string,
    marks: Map<string, string>,
    markedFolderIds: Set<string>
  ): Promise<void> {
    const kind = marks.get(topName);
    if (kind !== undefined && !markedFolderIds.has(topId)) {
      markedFolderIds.add(topId);
      await this.folderDao.setKind(topId, kind);
    }
  }

  async importHtml(html: string, options: ImportOptions): Promise<ImportResult> {
    const parsed = BookmarkHtmlParser.parseAll(html);
    const items = parsed.items;
    const result = new ImportResult();
    result.total = items.length;
    result.folderCount = BookmarkHtmlParser.countFolders(items);
    result.failed = parsed.invalidCount;
    for (let i = 0; i < parsed.invalidUrls.length; i++) {
      result.failedUrls.push(parsed.invalidUrls[i]);
    }
    const existingKeys = await this.dao.listUrlKeys();
    const folderCache = new Map<string, string>();
    const markedFolderIds = new Set<string>();

    let pending: Bookmark[] = [];
    const flush = async (): Promise<void> => {
      if (pending.length === 0) {
        return;
      }
      try {
        await this.dao.insertBatch(pending);
        result.imported = result.imported + pending.length;
      } catch (error) {
        for (let i = 0; i < pending.length; i++) {
          try {
            await this.dao.insert(pending[i]);
            result.imported = result.imported + 1;
          } catch (inner) {
            result.failed = result.failed + 1;
            result.failedUrls.push(pending[i].url);
          }
        }
      }
      pending = [];
    };

    for (let i = 0; i < items.length; i++) {
      if (options.shouldCancel()) {
        result.cancelled = true;
        break;
      }
      const item = items[i];
      const normalized = normalizeUrl(item.url);
      if (normalized.length === 0) {
        result.failed = result.failed + 1;
        result.failedUrls.push(item.url);
        continue;
      }
      if (existingKeys.has(normalized)) {
        if (options.mergeFolders && item.segments.length > 0) {
          const existing = await this.dao.findByUrlKey(normalized);
          if (existing !== undefined && !existing.deleted && existing.source === BookmarkSource.IMPORT) {
            const topId = await this.folderDao.findOrCreate('', item.segments[0], folderCache);
            const targetId = await this.resolveFolderChain(item.segments, folderCache);
            await this.applyTopFolderMark(item.segments[0], topId, parsed.topMarks, markedFolderIds);
            // Compare first, write only on a real move: re-merging the same
            // file must stay sync-silent (no dirty, no upload).
            if (existing.folderId !== targetId) {
              await this.dao.setFolder(existing.id, targetId);
              result.moved = result.moved + 1;
            }
          }
        }
        result.skipped = result.skipped + 1;
        continue;
      }
      existingKeys.add(normalized);
      const bookmark = Bookmark.create(item.url, item.title, BookmarkSource.IMPORT);
      bookmark.siteName = domainOf(item.url);
      if (item.segments.length > 0) {
        // Resolve the top segment first: the marker lookup needs its id, and
        // the shared cache makes the chain walk below hit it for free.
        const topId = await this.folderDao.findOrCreate('', item.segments[0], folderCache);
        bookmark.folderId = await this.resolveFolderChain(item.segments, folderCache);
        await this.applyTopFolderMark(item.segments[0], topId, parsed.topMarks, markedFolderIds);
      }
      if (item.addedAt > 0) {
        bookmark.createdAt = item.addedAt;
      }
      bookmark.rebuildSearch();
      pending.push(bookmark);
      if (pending.length >= 250) {
        await flush();
      }
      if (i % 10 === 0) {
        options.onProgress(i + 1, items.length);
      }
    }
    await flush();
    options.onProgress(items.length, items.length);
    this.notify();
    return result;
  }

  async exportJson(): Promise<string> {
    const all = await this.dao.listAll(false);
    const folders = await this.folderDao.listAll(false);
    const document = new ExportDocument();
    document.exportedAt = Date.now();
    for (let i = 0; i < all.length; i++) {
      const exported = new ExportBookmark();
      exported.id = all[i].id;
      exported.url = all[i].url;
      exported.title = all[i].title;
      exported.description = all[i].description;
      exported.siteName = all[i].siteName;
      exported.note = all[i].note;
      exported.excerpt = all[i].excerpt;
      exported.tags = all[i].tags.slice();
      exported.folderId = all[i].folderId;
      exported.source = all[i].source;
      exported.createdAt = all[i].createdAt;
      exported.updatedAt = all[i].updatedAt;
      exported.readState = all[i].readState;
      exported.readAt = all[i].readAt;
      exported.starred = all[i].starred;
      exported.archived = all[i].archived;
      exported.deleted = all[i].deleted;
      document.items.push(exported);
    }
    for (let i = 0; i < folders.length; i++) {
      const exported = new ExportFolder();
      exported.id = folders[i].id;
      exported.parentId = folders[i].parentId;
      exported.name = folders[i].name;
      exported.position = folders[i].position;
      exported.kind = folders[i].kind;
      exported.createdAt = folders[i].createdAt;
      document.folders.push(exported);
    }
    return JSON.stringify(document, null, 2);
  }

  async exportHtml(): Promise<string> {
    const all = await this.dao.listAll(false);
    const folders = await this.folderDao.listAll(false);
    const roots = buildFolderTree(folders, new Map<string, number>());

    // Bookmarks filed under a live folder id; anything else (root or dangling
    // after eventual-consistency gaps) exports at root so nothing is lost.
    const liveIds = new Set<string>();
    for (let i = 0; i < folders.length; i++) {
      liveIds.add(folders[i].id);
    }
    const byFolder = new Map<string, Bookmark[]>();
    const rootBookmarks: Bookmark[] = [];
    for (let i = 0; i < all.length; i++) {
      const item = all[i];
      if (item.folderId.length > 0 && liveIds.has(item.folderId)) {
        const list = byFolder.get(item.folderId);
        if (list === undefined) {
          byFolder.set(item.folderId, [item]);
        } else {
          list.push(item);
        }
      } else {
        rootBookmarks.push(item);
      }
    }

    let html = '<!DOCTYPE NETSCAPE-Bookmark-file-1>\n';
    html += '<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">\n';
    html += '<TITLE>流笺 Bookmarks</TITLE>\n<H1>流笺</H1>\n<DL><p>\n';
    rootBookmarks.sort(FlowRepository.byCreatedAtAsc);
    for (let i = 0; i < rootBookmarks.length; i++) {
      html += FlowRepository.anchorLine(rootBookmarks[i], '    ');
    }
    for (let i = 0; i < roots.length; i++) {
      html += FlowRepository.emitFolder(roots[i], 1, byFolder);
    }
    html += '</DL><p>\n';
    return html;
  }

  private static byCreatedAtAsc(a: Bookmark, b: Bookmark): number {
    if (a.createdAt !== b.createdAt) {
      return a.createdAt - b.createdAt;
    }
    return a.id < b.id ? -1 : 1;
  }

  private static emitFolder(node: FolderNode, depth: number, byFolder: Map<string, Bookmark[]>): string {
    const indent = '    '.repeat(depth);
    const seconds = Math.floor(node.folder.createdAt / 1000);
    // Browser semantic markers travel back out so marker-honoring importers
    // map the folder onto their own bar/unfiled roots instead of nesting a
    // duplicate (D13).
    const marker = node.folder.kind === 'toolbar' ? ' PERSONAL_TOOLBAR_FOLDER="true"'
      : node.folder.kind === 'unfiled' ? ' UNFILED_BOOKMARKS_FOLDER="true"' : '';
    let html = `${indent}<DT><H3 ADD_DATE="${seconds}"${marker}>${escapeHtml(node.folder.name)}</H3>\n`;
    html += `${indent}<DL><p>\n`;
    const items = byFolder.get(node.folder.id);
    if (items !== undefined) {
      items.sort(FlowRepository.byCreatedAtAsc);
      for (let i = 0; i < items.length; i++) {
        html += FlowRepository.anchorLine(items[i], `${indent}    `);
      }
    }
    for (let i = 0; i < node.children.length; i++) {
      html += FlowRepository.emitFolder(node.children[i], depth + 1, byFolder);
    }
    html += `${indent}</DL><p>\n`;
    return html;
  }

  private static anchorLine(bookmark: Bookmark, indent: string): string {
    const seconds = Math.floor(bookmark.createdAt / 1000);
    return `${indent}<DT><A HREF="${escapeHtml(bookmark.url)}" ADD_DATE="${seconds}">${escapeHtml(bookmark.title)}</A>\n`;
  }

  async clearAll(): Promise<void> {
    const all = await this.dao.listAll(true);
    for (let i = 0; i < all.length; i++) {
      SnapshotStore.remove(all[i].snapshotPath);
      if (this.context !== undefined) {
        ReaderPrefs.clearPosition(this.context, all[i].id);
      }
    }
    if (this.context !== undefined) {
      SnapshotStore.clearAll(this.context);
    }
    await this.bodyIndexDao.clearAll();
    await this.dao.clearAll();
    this.notify();
  }
}
