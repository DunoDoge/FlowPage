import test from 'node:test';
import assert from 'node:assert/strict';
import { installFakeIndexedDB } from './helpers/fake-idb.js';
import { openDatabase } from '../src/core/idb.js';
import { Ledger } from '../src/core/ledger.js';

async function createLedger() {
  const factory = installFakeIndexedDB();
  // Each test gets a fresh database instance.
  const db = await openDatabase(factory, `ledger-test-${Math.random()}`);
  return new Ledger(db);
}

function bookmarkRow(id, overrides = {}) {
  return {
    flowpageId: id,
    browserId: `b-${id}`,
    url: `https://example.com/${id}`,
    urlKey: `https://example.com/${id}`,
    platformKey: '',
    title: id,
    folderId: '',
    createdAt: 1000,
    updatedAt: 1000,
    rev: 1,
    remoteEtag: `"${id}"`,
    dirty: false,
    dirtyAt: 0,
    ...overrides
  };
}

test('bookmark CRUD and indexed lookups', async () => {
  const ledger = await createLedger();
  await ledger.putBookmark(bookmarkRow('a'));
  await ledger.putBookmark(bookmarkRow('b', { urlKey: 'https://example.com/shared', platformKey: 'zhihu:answer:1' }));

  assert.equal((await ledger.getBookmark('a')).title, 'a');
  assert.equal((await ledger.getBookmarkByBrowserId('b-b')).flowpageId, 'b');
  assert.equal((await ledger.getBookmarkByUrlKey('https://example.com/shared')).flowpageId, 'b');
  assert.equal((await ledger.getBookmarksByPlatformKey('zhihu:answer:1')).length, 1);
  assert.equal((await ledger.findBookmarksByEtag('"a"'))[0].flowpageId, 'a');
  assert.equal((await ledger.findBookmarksUpdatedAfter(999)).length, 2);
  assert.equal((await ledger.findBookmarksUpdatedAfter(1000)).length, 0);

  await ledger.deleteBookmark('a');
  assert.equal(await ledger.getBookmark('a'), undefined);
});

test('folder CRUD, backups and mirror reset', async () => {
  const ledger = await createLedger();
  await ledger.putFolder({
    flowpageId: 'f1',
    browserId: 'b-f1',
    name: '技术',
    parentId: '',
    position: 0,
    kind: '',
    createdAt: 1,
    updatedAt: 1,
    rev: 1,
    remoteEtag: '"f1"',
    dirty: false,
    isRoot: false
  });
  assert.equal((await ledger.getFolderByBrowserId('b-f1')).name, '技术');
  assert.equal((await ledger.findFoldersByEtag('"f1"')).length, 1);

  await ledger.putBookmark(bookmarkRow('x'));
  await ledger.putBackup({ id: 'backup-1', rootId: '1', createdAt: 5, node: { children: [] } });
  assert.equal((await ledger.getLatestBackup()).rootId, '1');
  await ledger.deleteBackup('backup-1');
  assert.equal(await ledger.getLatestBackup(), undefined);

  await ledger.clearMirrorState();
  assert.equal((await ledger.listBookmarks()).length, 0);
  assert.equal((await ledger.listFolders()).length, 0);
});

test('meta read/write/delete', async () => {
  const ledger = await createLedger();
  assert.equal(await ledger.getMeta('config'), undefined);
  await ledger.setMeta('config', { baseUrl: 'https://dav.example.com' });
  assert.equal((await ledger.getMeta('config')).baseUrl, 'https://dav.example.com');
  await ledger.deleteMeta('config');
  assert.equal(await ledger.getMeta('config'), undefined);
});
