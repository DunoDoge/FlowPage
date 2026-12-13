import { describe, beforeAll, beforeEach, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { Database } from '../../../main/ets/core/db/Database';
import { BookmarkDao } from '../../../main/ets/core/db/BookmarkDao';
import { SyncStateDao } from '../../../main/ets/core/db/SyncStateDao';
import { Bookmark } from '../../../main/ets/model/Bookmark';
import { ArticleBlock, ArticleBlockType, ArticleDocument } from '../../../main/ets/model/Article';
import { ArticleCodec } from '../../../main/ets/core/service/ArticleCodec';
import { SnapshotStore, SnapshotFileInfo } from '../../../main/ets/core/service/SnapshotStore';
import { SyncEngine, SyncReport } from '../../../main/ets/core/sync/SyncEngine';
import { SyncTransport } from '../../../main/ets/core/sync/SyncTransport';
import { RemoteItem, WebDavResponse } from '../../../main/ets/core/sync/WebDavTypes';
import { SnapshotSyncService } from '../../../main/ets/core/sync/SnapshotSyncService';
import { SnapshotSyncSettings } from '../../../main/ets/core/sync/SnapshotSyncSettings';
import { FlowRepository } from '../../../main/ets/repository/FlowRepository';
import { BookmarkSource } from '../../../main/ets/common/Constants';

class FakeSnapshotTransport implements SyncTransport {
  snapshots: Map<string, string> = new Map<string, string>();
  snapshotPutCalls: number = 0;
  propfindCalls: number = 0;
  getSnapshotCalls: number = 0;
  deleteSnapshotCalls: number = 0;
  failPut: boolean = false;

  async test(): Promise<number> {
    return 207;
  }

  async ensureBase(): Promise<void> {
  }

  async listItems(): Promise<RemoteItem[]> {
    return [];
  }

  async listFolders(): Promise<RemoteItem[]> {
    return [];
  }

  async listTombstones(): Promise<string[]> {
    return [];
  }

  async putTombstone(id: string): Promise<void> {
  }

  async get(name: string): Promise<WebDavResponse> {
    const response = new WebDavResponse();
    response.status = 404;
    return response;
  }

  async put(name: string, json: string, etag: string): Promise<string> {
    return '"item"';
  }

  async remove(name: string): Promise<void> {
  }

  async getFolder(name: string): Promise<WebDavResponse> {
    const response = new WebDavResponse();
    response.status = 404;
    return response;
  }

  async putFolder(name: string, json: string, etag: string): Promise<string> {
    return '"folder"';
  }

  async removeFolder(name: string): Promise<void> {
  }

  async ensureSnapshotsDir(): Promise<void> {
  }

  async putSnapshot(id: string, content: string): Promise<void> {
    this.snapshotPutCalls = this.snapshotPutCalls + 1;
    if (this.failPut) {
      throw new Error('PUT_500');
    }
    this.snapshots.set(id, content);
  }

  async getSnapshot(id: string): Promise<WebDavResponse> {
    this.getSnapshotCalls = this.getSnapshotCalls + 1;
    const response = new WebDavResponse();
    const content = this.snapshots.get(id);
    if (content === undefined) {
      response.status = 404;
      return response;
    }
    response.status = 200;
    response.body = content;
    response.etag = '"remote"';
    return response;
  }

  async deleteSnapshot(id: string): Promise<void> {
    this.deleteSnapshotCalls = this.deleteSnapshotCalls + 1;
    this.snapshots.delete(id);
  }

  async propfindSnapshots(): Promise<RemoteItem[]> {
    this.propfindCalls = this.propfindCalls + 1;
    const items: RemoteItem[] = [];
    this.snapshots.forEach((content: string, id: string) => {
      const item = new RemoteItem();
      item.name = id;
      item.etag = '"remote"';
      items.push(item);
    });
    return items;
  }
}

function paragraphDocument(text: string): ArticleDocument {
  const document = new ArticleDocument();
  document.blocks.push(ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, text));
  return document;
}

function encodedArticle(text: string): string {
  return ArticleCodec.encode(paragraphDocument(text));
}

export default function snapshotSyncTest() {
  describe('SnapshotSyncTest', () => {
    let context: common.Context | undefined = undefined;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      await Database.init(context, 'flowpage_snapshot_sync_test.db');
      await FlowRepository.get().init(context);
      await Database.reset();
    });

    beforeEach(async () => {
      await Database.reset();
      if (context !== undefined) {
        SnapshotSyncSettings.setEnabled(context, false);
        SnapshotStore.clearAll(context);
      }
    });

    it('syncStateDaoRoundTripsAndDeletesByPrefix', 0, async () => {
      const dao = new SyncStateDao();
      await dao.set('snap_remote:a', '"1"');
      await dao.set('snap_remote:b', '"2"');
      await dao.set('snap_ledger:a', '10:20');
      expect(await dao.get('snap_remote:a')).assertEqual('"1"');
      const keys = await dao.keysByPrefix('snap_remote:');
      expect(keys.length).assertEqual(2);
      await dao.deleteByPrefix('snap_remote:');
      expect((await dao.keysByPrefix('snap_remote:')).length).assertEqual(0);
      expect(await dao.get('snap_ledger:a')).assertEqual('10:20');
      await dao.delete('snap_ledger:a');
      expect(await dao.get('snap_ledger:a') === undefined).assertTrue();
    });

    it('uploadsSnapshotThenSkipsViaLedger', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/up', '快照上传', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotStore.save(context, bookmark.id, encodedArticle('上传正文'));
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      await SyncEngine.run(transport, context);
      expect(transport.snapshotPutCalls).assertEqual(1);
      expect(transport.snapshots.has(bookmark.id)).assertTrue();
      const stateDao = new SyncStateDao();
      const ledger = await stateDao.get(SnapshotSyncService.ledgerKey(bookmark.id));
      expect(ledger !== undefined).assertTrue();
      expect(ledger).assertEqual(SnapshotStore.signature(context, bookmark.id));

      await SyncEngine.run(transport, context);
      expect(transport.snapshotPutCalls).assertEqual(1);
    });

    it('makesNoSnapshotRequestsWhenDisabled', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/off', '关闭', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotStore.save(context, bookmark.id, encodedArticle('不应上传'));
      SnapshotSyncSettings.setEnabled(context, false);
      const transport = new FakeSnapshotTransport();
      await SyncEngine.run(transport, context);
      expect(transport.propfindCalls).assertEqual(0);
      expect(transport.snapshotPutCalls).assertEqual(0);
      expect(transport.deleteSnapshotCalls).assertEqual(0);
    });

    it('countsPutFailureWithoutLedgerEntry', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/fail', '失败', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotStore.save(context, bookmark.id, encodedArticle('上传失败'));
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      transport.failPut = true;
      const report: SyncReport = await SyncEngine.run(transport, context);
      expect(report.failed >= 1).assertTrue();
      const ledger = await new SyncStateDao().get(SnapshotSyncService.ledgerKey(bookmark.id));
      expect(ledger === undefined).assertTrue();
    });

    it('maintainsRemoteSnapshotIndex', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      transport.snapshots.set('remote-only', encodedArticle('远端正文'));
      const stateDao = new SyncStateDao();
      await SyncEngine.run(transport, context);
      expect(await stateDao.get(SnapshotSyncService.remoteKey('remote-only')) === undefined).assertFalse();

      transport.snapshots.clear();
      await SyncEngine.run(transport, context);
      expect(await stateDao.get(SnapshotSyncService.remoteKey('remote-only')) === undefined).assertTrue();
    });

    it('lazyFetchDownloadsOnRemoteIndexHit', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/lazy', '按需', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      transport.snapshots.set(bookmark.id, encodedArticle('按需拉取的正文'));
      await new SyncStateDao().set(SnapshotSyncService.remoteKey(bookmark.id), '"remote"');

      const loaded = await FlowRepository.get().loadArticle(bookmark, transport);
      expect(loaded.blocks.length > 0).assertTrue();
      expect(transport.getSnapshotCalls).assertEqual(1);
      const persisted = await new BookmarkDao().findById(bookmark.id);
      expect(persisted === undefined).assertFalse();
      if (persisted !== undefined) {
        expect(persisted.snapshotPath.length > 0).assertTrue();
      }
      const ledger = await new SyncStateDao().get(SnapshotSyncService.ledgerKey(bookmark.id));
      expect(ledger !== undefined).assertTrue();

      const second = await FlowRepository.get().loadArticle(bookmark, transport);
      expect(second.blocks.length > 0).assertTrue();
      expect(transport.getSnapshotCalls).assertEqual(1);
    });

    it('lazyFetchMakesNoRequestWhenIndexMisses', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/miss', '未命中', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      const loaded = await FlowRepository.get().loadArticle(bookmark, transport);
      expect(loaded.blocks.length).assertEqual(0);
      expect(transport.getSnapshotCalls).assertEqual(0);
    });

    it('lazyFetchDisabledMakesNoRequest', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/disabled', '关闭拉取', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotSyncSettings.setEnabled(context, false);
      const transport = new FakeSnapshotTransport();
      transport.snapshots.set(bookmark.id, encodedArticle('不应拉取'));
      await new SyncStateDao().set(SnapshotSyncService.remoteKey(bookmark.id), '"remote"');
      const loaded = await FlowRepository.get().loadArticle(bookmark, transport);
      expect(loaded.blocks.length).assertEqual(0);
      expect(transport.getSnapshotCalls).assertEqual(0);
    });

    it('lazyFetchFailureFallsBackWithoutWriting', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/getfail', '下载失败', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      await new SyncStateDao().set(SnapshotSyncService.remoteKey(bookmark.id), '"remote"');
      const loaded = await FlowRepository.get().loadArticle(bookmark, transport);
      expect(loaded.blocks.length).assertEqual(0);
      expect(transport.getSnapshotCalls).assertEqual(1);
      const persisted = await new BookmarkDao().findById(bookmark.id);
      if (persisted !== undefined) {
        expect(persisted.snapshotPath.length).assertEqual(0);
      }
    });

    it('tombstoneDeletesRemoteSnapshotAndState', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/tomb', '墓碑', BookmarkSource.MANUAL);
      await new BookmarkDao().insert(bookmark);
      SnapshotStore.save(context, bookmark.id, encodedArticle('待删除正文'));
      SnapshotSyncSettings.setEnabled(context, true);
      const transport = new FakeSnapshotTransport();
      await SyncEngine.run(transport, context);
      expect(transport.snapshots.has(bookmark.id)).assertTrue();

      await FlowRepository.get().purge(bookmark.id);
      await SyncEngine.run(transport, context);
      expect(transport.deleteSnapshotCalls >= 1).assertTrue();
      expect(transport.snapshots.has(bookmark.id)).assertFalse();
      const stateDao = new SyncStateDao();
      expect(await stateDao.get(SnapshotSyncService.ledgerKey(bookmark.id)) === undefined).assertTrue();
      expect(await stateDao.get(SnapshotSyncService.remoteKey(bookmark.id)) === undefined).assertTrue();
    });

    it('snapshotFileListReportsSignature', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const bookmark = Bookmark.create('https://snap.example.com/list', '列表', BookmarkSource.MANUAL);
      SnapshotStore.save(context, bookmark.id, encodedArticle('列表正文'));
      const files: SnapshotFileInfo[] = SnapshotStore.listFiles(context);
      expect(files.length).assertEqual(1);
      expect(files[0].id).assertEqual(bookmark.id);
      expect(files[0].signature).assertEqual(SnapshotStore.signature(context, bookmark.id));
    });
  });
}
