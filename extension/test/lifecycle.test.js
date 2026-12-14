import test from 'node:test';
import assert from 'node:assert/strict';
import { installFakeIndexedDB } from './helpers/fake-idb.js';
import { openDatabase } from '../src/core/idb.js';
import { Ledger } from '../src/core/ledger.js';
import { FakeTree } from './helpers/fake-tree.js';
import { beginTakeover, rollbackMirror } from '../src/core/lifecycle.js';

async function setup() {
  const factory = installFakeIndexedDB();
  const db = await openDatabase(factory, `lifecycle-test-${Math.random()}`);
  const ledger = new Ledger(db);
  const tree = new FakeTree();
  return { ledger, tree };
}

const config = {
  baseUrl: 'https://dav.example.com/dav/',
  user: 'u',
  password: 'p',
  enabled: true,
  periodMinutes: 15,
  mirrorRootId: '1'
};

test('takeover backs up the subtree locally before any sync write', async () => {
  const { ledger, tree } = await setup();
  tree.addBookmark('1', '接管前', 'https://example.com/before');
  const backup = await beginTakeover({ ledger, tree, config, now: () => 1000 });

  assert.equal(backup.rootId, '1');
  assert.equal(backup.createdAt, 1000);
  const stored = await ledger.getLatestBackup();
  assert.equal(stored.id, backup.id);
  // The backup lives in IndexedDB only; beginTakeover has no transport at all.
  assert.deepEqual(tree.calls, ['getSubtree:1', 'getTree']);
  assert.equal((await ledger.listBookmarks()).length, 0);
  assert.equal((await ledger.listFolders()).length, 0);
  assert.equal((await ledger.getMeta('mirror')).rootKind, 'toolbar');
  assert.equal((await ledger.getMeta('config')).mirrorRootId, '1');
});

test('rollback restores the backup, clears mappings, and keeps the backup', async () => {
  const { ledger, tree } = await setup();
  tree.addBookmark('1', '接管前', 'https://example.com/before');
  await beginTakeover({ ledger, tree, config, now: () => 1000 });

  await ledger.putBookmark({
    flowpageId: 'fp-1',
    browserId: 'n1',
    url: 'https://example.com/after',
    urlKey: 'https://example.com/after',
    platformKey: '',
    title: '接管后',
    folderId: '',
    createdAt: 1,
    updatedAt: 1,
    rev: 1,
    remoteEtag: '"e"',
    dirty: false,
    dirtyAt: 0
  });
  const beforeId = tree.bookmarkIdByUrl('1', 'https://example.com/before');
  await tree.removeTree(beforeId);
  tree.addBookmark('1', '接管后新增', 'https://example.com/added');

  const result = await rollbackMirror({ ledger, tree });

  assert.equal(result.rootId, '1');
  assert.ok(tree.bookmarkIdByUrl('1', 'https://example.com/before'));
  assert.equal(tree.bookmarkIdByUrl('1', 'https://example.com/added'), undefined);
  assert.equal((await ledger.listBookmarks()).length, 0);
  assert.equal((await ledger.listFolders()).length, 0);
  assert.equal((await ledger.getMeta('paused')), false);
  assert.notEqual(await ledger.getLatestBackup(), undefined);
  assert.equal((await ledger.getMeta('mirror')).rootFolderId, '');
});

test('takeover rejects a stale mirror root before writing a backup', async () => {
  const { ledger, tree } = await setup();
  tree.addBookmark('1', '接管前', 'https://example.com/before');
  await assert.rejects(
    () => beginTakeover({ ledger, tree, config: { ...config, mirrorRootId: 'missing-root' }, now: () => 1000 }),
    /MIRROR_ROOT_INVALID/
  );
  assert.equal(await ledger.getLatestBackup(), undefined);
  assert.equal(await ledger.getMeta('config'), undefined);
});

test('takeover rejects a bookmark selected as the mirror root', async () => {
  const { ledger, tree } = await setup();
  const bookmarkId = tree.addBookmark('1', '不是文件夹', 'https://example.com/not-folder').id;
  await assert.rejects(
    () => beginTakeover({ ledger, tree, config: { ...config, mirrorRootId: bookmarkId }, now: () => 1000 }),
    /MIRROR_ROOT_INVALID/
  );
  assert.equal(await ledger.getLatestBackup(), undefined);
});

test('takeover derives toolbar kind from GUID default roots', async () => {
  const factory = installFakeIndexedDB();
  const db = await openDatabase(factory, `lifecycle-guid-${Math.random()}`);
  const ledger = new Ledger(db);
  const bar = { id: 'a540e645-bca0-49e0-aeee-90b84f38d155', title: '书签栏', parentId: '0', children: [] };
  const other = { id: 'b650f756-dcb1-50f1-bfff-a1c95049e266', title: '其他书签', parentId: '0', children: [] };
  const tree = {
    async getTree() {
      return [{ id: '0', title: '', parentId: undefined, children: [bar, other] }];
    },
    async getSubtree(id) {
      if (id === bar.id) {
        return bar;
      }
      throw new Error('NO_NODE');
    }
  };
  await beginTakeover({
    ledger,
    tree,
    config: { ...config, mirrorRootId: bar.id },
    now: () => 1000
  });
  const meta = await ledger.getMeta('mirror');
  assert.equal(meta.rootKind, 'toolbar');
  assert.equal(meta.browserRootId, bar.id);
});

test('takeover maps the synthetic root to toolbar when no permanent folders exist', async () => {
  const factory = installFakeIndexedDB();
  const db = await openDatabase(factory, `lifecycle-synthetic-${Math.random()}`);
  const ledger = new Ledger(db);
  const root = {
    id: '0',
    title: '',
    parentId: undefined,
    children: [
      { id: 'u1', title: '学习', parentId: '0', children: [] },
      { id: 'u2', title: '开发', parentId: '0', children: [] }
    ]
  };
  const tree = {
    async getTree() {
      return [root];
    },
    async getSubtree(id) {
      if (id === '0') {
        return root;
      }
      throw new Error('NO_NODE');
    }
  };
  const backup = await beginTakeover({
    ledger,
    tree,
    config: { ...config, mirrorRootId: '0' },
    now: () => 1000
  });
  assert.equal(backup.rootId, '0');
  const meta = await ledger.getMeta('mirror');
  assert.equal(meta.rootKind, 'toolbar');
});
