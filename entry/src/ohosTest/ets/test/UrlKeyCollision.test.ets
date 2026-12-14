import { describe, beforeAll, beforeEach, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { Database } from '../../../main/ets/core/db/Database';
import { BookmarkDao } from '../../../main/ets/core/db/BookmarkDao';
import { Bookmark } from '../../../main/ets/model/Bookmark';
import { SyncRecord } from '../../../main/ets/core/sync/SyncRecord';
import { SyncEngine, SyncReport } from '../../../main/ets/core/sync/SyncEngine';
import { SyncTransport } from '../../../main/ets/core/sync/SyncTransport';
import { RemoteItem, WebDavResponse } from '../../../main/ets/core/sync/WebDavTypes';
import { FlowRepository } from '../../../main/ets/repository/FlowRepository';
import { BookmarkSource, ReadState, SnapshotStatus } from '../../../main/ets/common/Constants';

const SHARED_URL = 'https://example.com/collision-target';

class OneItemTransport implements SyncTransport {
  itemId: string = '';
  body: string = '';
  etag: string = '"remote-1"';

  async test(): Promise<number> {
    return 207;
  }

  async ensureBase(): Promise<void> {
  }

  async listItems(): Promise<RemoteItem[]> {
    const item = new RemoteItem();
    item.name = this.itemId;
    item.etag = this.etag;
    return [item];
  }

  async listTombstones(): Promise<string[]> {
    return [];
  }

  async putTombstone(id: string): Promise<void> {
  }

  async get(name: string): Promise<WebDavResponse> {
    const response = new WebDavResponse();
    response.status = 200;
    response.body = this.body;
    response.etag = this.etag;
    return response;
  }

  async put(name: string, json: string, etag: string): Promise<string> {
    return '"put-1"';
  }

  async remove(name: string): Promise<void> {
  }

  async listFolders(): Promise<RemoteItem[]> {
    return [];
  }

  async getFolder(name: string): Promise<WebDavResponse> {
    const response = new WebDavResponse();
    response.status = 404;
    return response;
  }

  async putFolder(name: string, json: string, etag: string): Promise<string> {
    return '"folder-1"';
  }

  async removeFolder(name: string): Promise<void> {
  }

  async ensureSnapshotsDir(): Promise<void> {
  }

  async putSnapshot(id: string, content: string): Promise<void> {
  }

  async getSnapshot(id: string): Promise<WebDavResponse> {
    const response = new WebDavResponse();
    response.status = 404;
    return response;
  }

  async deleteSnapshot(id: string): Promise<void> {
  }

  async propfindSnapshots(): Promise<RemoteItem[]> {
    return [];
  }
}

function remoteRecord(id: string, title: string, updatedAt: number, deviceId: string): SyncRecord {
  const bookmark = new Bookmark();
  bookmark.id = id;
  bookmark.url = SHARED_URL;
  bookmark.title = title;
  bookmark.createdAt = 1000;
  bookmark.updatedAt = updatedAt;
  bookmark.deviceId = deviceId;
  bookmark.rev = 1;
  const record = SyncRecord.fromBookmark(bookmark);
  // fromBookmark() clears 'ext:' identities for uploads; the download side
  // needs the raw origin, so restore it on the remote fixture.
  record.deviceId = deviceId;
  return record;
}

export default function urlKeyCollisionTest() {
  describe('UrlKeyCollisionTest', () => {
    let context: common.Context | undefined = undefined;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      await Database.init(context, 'flowpage_collision_test.db');
      if (context !== undefined) {
        await FlowRepository.get().init(context);
      }
      await Database.reset();
    });

    beforeEach(async () => {
      await Database.reset();
    });

    it('remoteWinsCollisionAndTombstonesLoser', 0, async () => {
      const dao = new BookmarkDao();
      const local = Bookmark.create(SHARED_URL, '本地版本', BookmarkSource.MANUAL);
      local.updatedAt = 1000;
      local.readState = ReadState.READ;
      local.starred = true;
      local.tags = ['收藏'];
      await dao.insert(local);

      const remote = remoteRecord('remote-id-1', '远端版本', local.updatedAt + 5000, 'ext:profile-a');
      const applied = await FlowRepository.get().upsertFromRemote(remote, '"etag-1"');
      expect(applied).assertTrue();

      const survivor = await dao.findById('remote-id-1');
      expect(survivor === undefined).assertFalse();
      if (survivor !== undefined) {
        expect(survivor.title).assertEqual('远端版本');
        // ext: uploads cannot express app-only state, so the merge keeps it.
        expect(survivor.starred).assertTrue();
        expect(survivor.readState).assertEqual(ReadState.READ);
        expect(survivor.tags.length).assertEqual(1);
        expect(survivor.tags[0]).assertEqual('收藏');
      }
      const loserGone = await dao.findById(local.id) === undefined;
      expect(loserGone).assertTrue();
      const loserTombstone = await dao.findTombstone(local.id);
      expect(loserTombstone === undefined).assertFalse();
      expect(await FlowRepository.get().countConflicts()).assertEqual(1);
    });

    it('localWinsCollisionAndTombstonesRemote', 0, async () => {
      const dao = new BookmarkDao();
      const local = Bookmark.create(SHARED_URL, '本地版本', BookmarkSource.MANUAL);
      local.updatedAt = 9000;
      await dao.insert(local);

      const remote = remoteRecord('remote-id-2', '远端旧版本', 8000, 'ext:profile-a');
      const applied = await FlowRepository.get().upsertFromRemote(remote, '"etag-2"');
      // The record was consumed (tombstoned) but not applied locally.
      expect(applied).assertFalse();

      const survivor = await dao.findById(local.id);
      expect(survivor === undefined).assertFalse();
      if (survivor !== undefined) {
        expect(survivor.title).assertEqual('本地版本');
      }
      const remoteGone = await dao.findById('remote-id-2') === undefined;
      expect(remoteGone).assertTrue();
      const remoteTombstone = await dao.findTombstone('remote-id-2');
      expect(remoteTombstone === undefined).assertFalse();
      expect(await FlowRepository.get().countConflicts()).assertEqual(1);
    });

    it('sameIdExtensionUpdateKeepsAppOnlyFields', 0, async () => {
      const dao = new BookmarkDao();
      const local = Bookmark.create(SHARED_URL, '旧标题', BookmarkSource.BROWSER);
      local.note = '我的备注';
      local.excerpt = '摘录';
      local.description = '描述';
      local.siteName = 'example.com';
      local.readState = ReadState.READ;
      local.starred = true;
      local.archived = true;
      local.tags = ['a', 'b'];
      await dao.insert(local);

      const remote = remoteRecord(local.id, '浏览器新标题', local.updatedAt + 1000, 'ext:profile-b');
      await FlowRepository.get().upsertFromRemote(remote, '"etag-3"');

      const merged = await dao.findById(local.id);
      expect(merged === undefined).assertFalse();
      if (merged !== undefined) {
        expect(merged.title).assertEqual('浏览器新标题');
        expect(merged.note).assertEqual('我的备注');
        expect(merged.excerpt).assertEqual('摘录');
        expect(merged.description).assertEqual('描述');
        expect(merged.siteName).assertEqual('example.com');
        expect(merged.readState).assertEqual(ReadState.READ);
        expect(merged.starred).assertTrue();
        expect(merged.archived).assertTrue();
        expect(merged.tags.length).assertEqual(2);
        expect(merged.source).assertEqual(BookmarkSource.BROWSER);
      }
    });


    it('carriesSnapshotFieldsWhenRemoteWinsInsertCollision', 0, async () => {
      const dao = new BookmarkDao();
      const local = Bookmark.create('https://example.com/snapshot-url', '本地', BookmarkSource.MANUAL);
      local.updatedAt = 1000;
      local.snapshotPath = '/data/snapshots/local.txt';
      local.snapshotStatus = SnapshotStatus.DONE;
      local.snapshotAt = 123;
      await dao.insert(local);

      const remote = remoteRecord('remote-snapshot-id', '远端', local.updatedAt + 5000, 'phone');
      await FlowRepository.get().upsertFromRemote(remote, '"etag-s"');

      const survivor = await dao.findById('remote-snapshot-id');
      expect(survivor === undefined).assertFalse();
      if (survivor !== undefined) {
        expect(survivor.snapshotPath).assertEqual('/data/snapshots/local.txt');
        expect(survivor.snapshotAt).assertEqual(123);
        expect(survivor.snapshotStatus).assertEqual(SnapshotStatus.DONE);
      }
    });

    it('convergesWhenExistingIdMovesOntoAnotherLocalUrl', 0, async () => {
      const dao = new BookmarkDao();
      const owner = Bookmark.create('https://example.com/url-x', '占用者', BookmarkSource.MANUAL);
      owner.updatedAt = 1000;
      await dao.insert(owner);

      const mover = Bookmark.create('https://example.com/url-y', '被移动', BookmarkSource.MANUAL);
      mover.updatedAt = 2000;
      mover.starred = true;
      mover.snapshotPath = '/data/snapshots/mover.txt';
      mover.snapshotAt = 55;
      mover.snapshotStatus = SnapshotStatus.DONE;
      await dao.insert(mover);

      const remote = new Bookmark();
      remote.id = mover.id;
      remote.url = 'https://example.com/url-x';
      remote.title = '浏览器改名后撞 URL';
      remote.createdAt = 500;
      remote.updatedAt = 9000;
      remote.deviceId = 'ext:profile-x';
      const record = SyncRecord.fromBookmark(remote);
      record.deviceId = 'ext:profile-x';

      const applied = await FlowRepository.get().upsertFromRemote(record, '"etag-u"');
      expect(applied).assertTrue();

      const survivor = await dao.findById(mover.id);
      expect(survivor === undefined).assertFalse();
      if (survivor !== undefined) {
        expect(survivor.url).assertEqual('https://example.com/url-x');
        expect(survivor.title).assertEqual('浏览器改名后撞 URL');
        expect(survivor.starred).assertTrue();
        expect(survivor.snapshotPath).assertEqual('/data/snapshots/mover.txt');
      }
      const ownerGone = await dao.findById(owner.id) === undefined;
      expect(ownerGone).assertTrue();
      const ownerTombstone = await dao.findTombstone(owner.id);
      expect(ownerTombstone === undefined).assertFalse();
    });

    it('collisionDoesNotFailSyncRound', 0, async () => {
      const dao = new BookmarkDao();
      const local = Bookmark.create(SHARED_URL, '本地版本', BookmarkSource.MANUAL);
      local.updatedAt = 1000;
      await dao.insert(local);

      const transport = new OneItemTransport();
      transport.itemId = 'remote-id-3';
      transport.body = remoteRecord('remote-id-3', '远端版本', 9000, 'ext:profile-c').toJson();

      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      const syncContext: common.Context = ability.context;
      const report: SyncReport = await SyncEngine.run(transport, syncContext);
      expect(report.failed).assertEqual(0);
      expect(report.downloaded > 0).assertTrue();
      const survivor = await dao.findById('remote-id-3');
      expect(survivor === undefined).assertFalse();
      const loserGone = await dao.findById(local.id) === undefined;
      expect(loserGone).assertTrue();
    });
  });
}
