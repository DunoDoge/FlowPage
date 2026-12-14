import test from 'node:test';
import assert from 'node:assert/strict';
import { installFakeIndexedDB } from './helpers/fake-idb.js';
import { openDatabase } from '../src/core/idb.js';
import { Ledger } from '../src/core/ledger.js';
import { FakeTree } from './helpers/fake-tree.js';
import { MemoryTransport } from './helpers/fake-transport.js';
import { SyncEngine } from '../src/core/sync.js';
import { BOOKMARK_UPLOAD_KEYS } from '../src/core/projection.js';

let dbSeq = 0;

async function setup(options = {}) {
  const factory = installFakeIndexedDB();
  dbSeq += 1;
  const db = await openDatabase(factory, `sync-test-${dbSeq}`);
  const ledger = new Ledger(db);
  const tree = new FakeTree();
  const transport = new MemoryTransport();
  await ledger.setMeta('mirror', { browserRootId: '1', rootKind: 'toolbar', rootFolderId: '' });
  let idSeq = 0;
  let nowValue = 1800000000000;
  const engine = new SyncEngine({
    ledger,
    transport,
    tree,
    deviceId: 'ext:test-device',
    now: () => nowValue,
    newId: () => {
      idSeq += 1;
      return `fp-${idSeq}`;
    },
    expand: options.expand || (async (url) => url)
  });
  return {
    ledger,
    tree,
    transport,
    engine,
    tick: (delta = 1000) => {
      nowValue += delta;
      return nowValue;
    }
  };
}

function rootFolderId(transport) {
  const ids = Array.from(transport.folders.keys());
  return ids.find((id) => {
    const record = JSON.parse(transport.folders.get(id).body);
    return record.parentId === '' && record.kind === 'toolbar';
  });
}

test('creates the flowpage root folder and downloads new remote bookmarks into it', async () => {
  const { ledger, tree, transport, engine } = await setup();
  transport.seedBookmark({
    schema: 3,
    id: 'remote-1',
    url: 'https://example.com/a',
    title: '远端一条',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  const report = await engine.run();

  const rootId = rootFolderId(transport);
  assert.ok(rootId);
  const rootRecord = transport.folderBody(rootId);
  assert.equal(rootRecord.kind, 'toolbar');
  assert.equal(rootRecord.name, '书签栏');
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/a');
  assert.ok(browserId);
  assert.equal(tree.nodes.get(browserId).title, '远端一条');
  assert.equal(report.downloaded >= 1, true);
  const row = await ledger.getBookmark('remote-1');
  assert.equal(row.browserId, browserId);
});

test('uploads browser bookmarks with the projected field set and ext: identity', async () => {
  const { tree, transport, engine } = await setup();
  tree.addBookmark('1', '标题', 'https://Example.com/b?utm_source=x');
  await engine.run();

  assert.equal(transport.items.size, 1);
  const record = transport.itemBody(Array.from(transport.items.keys())[0]);
  // canonicalize() leaves non-platform URLs untouched; only url_key normalizes.
  assert.equal(record.url, 'https://Example.com/b?utm_source=x');
  assert.equal(record.title, '标题');
  assert.ok(record.deviceId.startsWith('ext:'));
  assert.deepEqual(Object.keys(record).sort(), [...BOOKMARK_UPLOAD_KEYS].sort());
});

test('browser rename uploads a new revision', async () => {
  const { ledger, tree, transport, engine, tick } = await setup();
  tree.addBookmark('1', '旧标题', 'https://example.com/c');
  await engine.run();
  const itemId = Array.from(transport.items.keys())[0];
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/c');
  const row = await ledger.getBookmarkByBrowserId(browserId);

  await tree.update(browserId, { title: '新标题' });
  row.dirty = true;
  row.dirtyAt = tick();
  await ledger.putBookmark(row);

  await engine.run();
  const record = transport.itemBody(itemId);
  assert.equal(record.title, '新标题');
  assert.equal(record.rev, 2);
});

test('remote rename updates the browser bookmark', async () => {
  const { tree, transport, engine, ledger } = await setup();
  transport.seedBookmark({
    schema: 3,
    id: 'remote-2',
    url: 'https://example.com/d',
    title: '旧',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  await engine.run();
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/d');

  transport.seedBookmark({
    schema: 3,
    id: 'remote-2',
    url: 'https://example.com/d',
    title: '新',
    folderId: '',
    createdAt: 100,
    updatedAt: 200,
    rev: 2,
    deviceId: 'phone'
  });
  await engine.run();

  assert.equal(tree.nodes.get(browserId).title, '新');
  const row = await ledger.getBookmark('remote-2');
  assert.equal(row.title, '新');
  assert.equal(row.updatedAt, 200);
});

test('browser deletion writes a tombstone and removes the remote item', async () => {
  const { ledger, tree, transport, engine } = await setup();
  tree.addBookmark('1', '将删', 'https://example.com/e');
  await engine.run();
  const itemId = Array.from(transport.items.keys())[0];
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/e');
  await tree.removeTree(browserId);

  await engine.run();
  assert.equal(transport.tombstones.has(itemId), true);
  assert.equal(transport.items.has(itemId), false);
  assert.equal(await ledger.getBookmark(itemId), undefined);
});

test('remote tombstone removes the browser bookmark', async () => {
  const { ledger, tree, transport, engine } = await setup();
  transport.seedBookmark({
    schema: 3,
    id: 'remote-3',
    url: 'https://example.com/f',
    title: '远端删',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  await engine.run();
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/f');
  transport.tombstones.add('remote-3');

  await engine.run();
  assert.equal(tree.nodes.has(browserId), false);
  assert.equal(await ledger.getBookmark('remote-3'), undefined);
});

test('412 leaves the local change pending for the next round', async () => {
  const { ledger, tree, transport, engine, tick } = await setup();
  tree.addBookmark('1', '内容', 'https://example.com/g');
  await engine.run();
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/g');
  const row = await ledger.getBookmarkByBrowserId(browserId);
  await tree.update(browserId, { title: '待上传' });
  row.dirty = true;
  row.dirtyAt = tick();
  await ledger.putBookmark(row);

  transport.failNextPut = true;
  const report = await engine.run();
  assert.equal(report.skipped >= 1, true);
  const after = await ledger.getBookmarkByBrowserId(browserId);
  assert.equal(after.dirty, true);
  assert.equal(after.title, '内容');

  await engine.run();
  const record = transport.itemBody(Array.from(transport.items.keys())[0]);
  assert.equal(record.title, '待上传');
});

test('a newer local bookmark edit adopts the diverged remote etag and uploads', async () => {
  const { ledger, tree, transport, engine } = await setup();
  tree.addBookmark('1', '原标题', 'https://example.com/etag');
  await engine.run();
  const itemId = Array.from(transport.items.keys())[0];
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/etag');
  const row = await ledger.getBookmarkByBrowserId(browserId);

  // Another client rewrote the record (new etag) but with an OLDER timestamp
  // than our pending local edit, so LWW says the local edit wins.
  const remote = transport.itemBody(itemId);
  remote.title = '他人旧写';
  remote.updatedAt = row.updatedAt - 1000;
  remote.rev = remote.rev + 1;
  transport.seedBookmark(remote);

  await tree.update(browserId, { title: '我的新标题' });
  row.dirty = true;
  row.dirtyAt = row.updatedAt + 5000;
  await ledger.putBookmark(row);

  const report = await engine.run();
  assert.equal(report.uploaded >= 1, true);
  assert.equal(transport.itemBody(itemId).title, '我的新标题');
  const after = await ledger.getBookmark(itemId);
  assert.equal(after.dirty, false);
});

test('a newer local folder rename adopts the diverged remote etag and uploads', async () => {
  const { ledger, tree, transport, engine } = await setup();
  tree.addFolder('1', '旧夹名');
  await engine.run();
  const folderId = Array.from(transport.folders.keys()).find((id) => transport.folderBody(id).name === '旧夹名');
  const browserId = tree.folderIdByTitle('1', '旧夹名');
  const row = await ledger.getFolderByBrowserId(browserId);

  const remote = transport.folderBody(folderId);
  remote.name = '他人旧改名';
  remote.updatedAt = row.updatedAt - 1000;
  remote.rev = remote.rev + 1;
  transport.seedFolder(remote);

  await tree.update(browserId, { title: '我的新夹名' });
  row.dirty = true;
  row.dirtyAt = row.updatedAt + 5000;
  await ledger.putFolder(row);

  const report = await engine.run();
  assert.equal(report.uploaded >= 1, true);
  assert.equal(transport.folderBody(folderId).name, '我的新夹名');
  const after = await ledger.getFolder(folderId);
  assert.equal(after.dirty, false);
});

test('same URL in browser and remote converges without a duplicate', async () => {
  const { ledger, tree, transport, engine } = await setup();
  tree.addBookmark('1', '浏览器已有', 'https://example.com/h');
  transport.seedBookmark({
    schema: 3,
    id: 'remote-h',
    url: 'https://example.com/h',
    title: '流笺已有',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  await engine.run();

  assert.equal(transport.items.size, 1);
  const row = await ledger.getBookmark('remote-h');
  assert.equal(row.browserId, tree.bookmarkIdByUrl('1', 'https://example.com/h'));
  assert.equal(tree.nodes.get(row.browserId).title, '流笺已有');
});

test('folders sync in both directions and parents are created first', async () => {
  const { tree, transport, engine } = await setup();
  const folderId = tree.addFolder('1', '技术').id;
  tree.addBookmark(folderId, '子书签', 'https://example.com/i');
  await engine.run();

  const rootId = rootFolderId(transport);
  const uploadFolderId = Array.from(transport.folders.keys()).find((id) => id !== rootId);
  const folderRecord = transport.folderBody(uploadFolderId);
  assert.equal(folderRecord.name, '技术');
  assert.equal(folderRecord.parentId, rootId);
  assert.equal(transport.itemBody(Array.from(transport.items.keys())[0]).folderId, uploadFolderId);

  transport.seedFolder({
    schema: 2,
    id: 'remote-folder',
    parentId: '',
    name: '远端夹',
    position: 2,
    kind: '',
    createdAt: 50,
    updatedAt: 50,
    rev: 1,
    deviceId: 'phone'
  });
  transport.seedBookmark({
    schema: 3,
    id: 'remote-j',
    url: 'https://example.com/j',
    title: '远端子书签',
    folderId: 'remote-folder',
    createdAt: 60,
    updatedAt: 60,
    rev: 1,
    deviceId: 'phone'
  });
  await engine.run();

  const remoteBrowserFolder = tree.folderIdByTitle('1', '远端夹');
  assert.ok(remoteBrowserFolder);
  const remoteBookmark = tree.bookmarkIdByUrl(remoteBrowserFolder, 'https://example.com/j');
  assert.ok(remoteBookmark);

  // Folder uploads precede bookmark uploads in the same round.
  const folderCall = transport.calls.indexOf(`putFolder:${uploadFolderId}`);
  const itemCall = transport.calls.indexOf('putItem:' + Array.from(transport.items.keys())[0]);
  assert.ok(folderCall >= 0 && itemCall >= 0 && folderCall < itemCall);
});

test('same-name sibling folders merge instead of duplicating', async () => {
  const { tree, transport, engine, ledger } = await setup();
  const browserFolderId = tree.addFolder('1', '同名夹').id;
  tree.addBookmark(browserFolderId, '浏览器子项', 'https://example.com/k');
  transport.seedFolder({
    schema: 2,
    id: 'remote-same',
    parentId: '',
    name: '同名夹',
    position: 0,
    kind: '',
    createdAt: 10,
    updatedAt: 10,
    rev: 1,
    deviceId: 'phone'
  });
  transport.seedBookmark({
    schema: 3,
    id: 'remote-k',
    url: 'https://example.com/remote-k',
    title: '流笺子项',
    folderId: 'remote-same',
    createdAt: 10,
    updatedAt: 10,
    rev: 1,
    deviceId: 'phone'
  });

  await engine.run();
  const row = await ledger.getFolder('remote-same');
  assert.equal(row.browserId, browserFolderId);
  const named = Array.from(transport.folders.keys())
    .filter((id) => transport.folderBody(id).name === '同名夹');
  assert.equal(named.length, 1);
  assert.equal(tree.folderIdByTitle('1', '同名夹'), browserFolderId);
});

test('a remote folder tombstone removes its browser subtree without re-uploading', async () => {
  const { tree, transport, engine } = await setup();
  const folderId = tree.addFolder('1', '要删的夹').id;
  tree.addBookmark(folderId, '夹内书签', 'https://example.com/l');
  await engine.run();
  const uploadedFolderId = Array.from(transport.folders.keys()).find((id) => id !== rootFolderId(transport));
  const uploadedBookmarkId = Array.from(transport.items.keys())[0];

  transport.tombstones.add(uploadedFolderId);
  transport.tombstones.add(uploadedBookmarkId);
  await engine.run();

  assert.equal(tree.nodes.has(folderId), false);
  // The extension removes the browser copy but never deletes the remote file
  // of a tombstone (the app owns that cleanup); it must not re-upload either.
  assert.equal(transport.items.has(uploadedBookmarkId), true);
  assert.equal(transport.items.size, 1);
  const itemPuts = transport.calls.filter((call) => call.startsWith('putItem:'));
  assert.equal(itemPuts.length, 1);
});

test('an older browser edit loses LWW to a newer remote write', async () => {
  const { ledger, tree, transport, engine } = await setup();
  tree.addBookmark('1', '原始标题', 'https://example.com/m');
  await engine.run();
  const itemId = Array.from(transport.items.keys())[0];
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/m');
  const row = await ledger.getBookmarkByBrowserId(browserId);

  await tree.update(browserId, { title: '过期的本地改名' });
  row.dirty = true;
  // Older than the remote record's updatedAt (browser dateAdded).
  row.dirtyAt = 1600000000000;
  await ledger.putBookmark(row);

  await engine.run();
  assert.equal(tree.nodes.get(browserId).title, '原始标题');
  const after = await ledger.getBookmark(itemId);
  assert.equal(after.dirty, false);
});

test('a remotely soft-deleted bookmark leaves the browser tree', async () => {
  const { tree, transport, engine } = await setup();
  tree.addBookmark('1', '将被远端删除', 'https://example.com/n');
  await engine.run();
  const itemId = Array.from(transport.items.keys())[0];
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/n');
  const record = transport.itemBody(itemId);
  record.deleted = true;
  record.updatedAt = record.updatedAt + 100000;
  record.rev = record.rev + 1;
  transport.seedBookmark(record);

  await engine.run();
  assert.equal(tree.nodes.has(browserId), false);
  assert.equal(await engine.ledger.getBookmark(itemId), undefined);
});

test('mirror root isolation leaves other bookmarks untouched', async () => {
  const { tree, transport, engine } = await setup();
  const otherId = tree.addBookmark('2', '其他书签', 'https://example.com/other').id;
  tree.addBookmark('1', '镜像内', 'https://example.com/inside');
  await engine.run();

  assert.equal(tree.nodes.has(otherId), true);
  assert.equal(tree.nodes.get(otherId).title, '其他书签');
  const urls = Array.from(transport.items.values()).map((file) => JSON.parse(file.body).url);
  assert.equal(urls.includes('https://example.com/other'), false);
  assert.equal(urls.includes('https://example.com/inside'), true);
});

test('short-link browser bookmark matches the expanded remote entry', async () => {
  const expanded = 'https://www.bilibili.com/video/BV1xx411c7mD';
  const { ledger, tree, transport, engine } = await setup({
    expand: async (url) => (url === 'https://b23.tv/abc' ? expanded : url)
  });
  tree.addBookmark('1', 'B站短链', 'https://b23.tv/abc');
  transport.seedBookmark({
    schema: 3,
    id: 'remote-bili',
    url: expanded,
    title: 'B站视频',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  await engine.run();

  assert.equal(transport.items.size, 1);
  const row = await ledger.getBookmark('remote-bili');
  assert.equal(row.browserId, tree.bookmarkIdByUrl('1', 'https://b23.tv/abc'));
  assert.equal(transport.tombstones.size, 0);
});

test('first mirror pulls remote and pushes browser content in one round', async () => {
  const { tree, transport, engine } = await setup();
  transport.seedBookmark({
    schema: 3,
    id: 'remote-first',
    url: 'https://example.com/remote-first',
    title: '远端存量',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  tree.addBookmark('1', '浏览器存量', 'https://example.com/browser-first');
  await engine.run();

  assert.ok(tree.bookmarkIdByUrl('1', 'https://example.com/remote-first'));
  const uploaded = Array.from(transport.items.values())
    .map((file) => JSON.parse(file.body))
    .find((record) => record.url === 'https://example.com/browser-first');
  assert.ok(uploaded);
});

test('two remote ids for one URL converge on the newer record', async () => {
  const { ledger, tree, transport, engine } = await setup();
  transport.seedBookmark({
    schema: 3,
    id: 'remote-old',
    url: 'https://example.com/one-url',
    title: '旧副本',
    folderId: '',
    createdAt: 100,
    updatedAt: 100,
    rev: 1,
    deviceId: 'phone'
  });
  transport.seedBookmark({
    schema: 3,
    id: 'remote-new',
    url: 'https://example.com/one-url',
    title: '新副本',
    folderId: '',
    createdAt: 100,
    updatedAt: 900,
    rev: 1,
    deviceId: 'phone'
  });
  await engine.run();

  assert.equal(transport.items.has('remote-old'), false);
  assert.equal(transport.items.has('remote-new'), true);
  assert.equal(transport.tombstones.has('remote-old'), true);
  assert.equal(await ledger.getBookmark('remote-old'), undefined);
  const row = await ledger.getBookmark('remote-new');
  assert.ok(row);
  assert.equal(tree.nodes.get(row.browserId).title, '新副本');
});

test('first mirror handles 1000 remote entries without duplicates', async () => {
  const { ledger, tree, transport, engine } = await setup();
  for (let i = 0; i < 1000; i++) {
    transport.seedBookmark({
      schema: 3,
      id: `bulk-${i}`,
      url: `https://example.com/bulk/${i}`,
      title: `批量 ${i}`,
      folderId: '',
      createdAt: 100 + i,
      updatedAt: 100 + i,
      rev: 1,
      deviceId: 'phone'
    });
  }
  const report = await engine.run();
  assert.equal(report.downloaded, 1000);
  assert.equal(await (await ledger.listBookmarks()).length, 1000);
  assert.equal(tree.node('1').children.length, 1000);

  // A second idle round must not re-download or re-upload anything.
  const before = tree.calls.length;
  const idle = await engine.run();
  assert.equal(idle.downloaded, 0);
  assert.equal(idle.uploaded, 0);
  const mutations = tree.calls.slice(before)
    .filter((call) => !call.startsWith('getSubtree') && !call.startsWith('getChildren'));
  assert.deepEqual(mutations, []);
});

test('a missing parent folder falls back to the mirror root and is reported', async () => {
  const { ledger, tree, transport, engine } = await setup();
  await engine.run();
  // A mapping whose browser folder has disappeared (deleted outside the
  // extension, or a stale record from an earlier profile).
  await ledger.putFolder({
    flowpageId: 'ghost-folder',
    browserId: 'ghost-browser-id',
    name: '幽灵夹',
    parentId: '',
    position: 0,
    kind: '',
    createdAt: 1,
    updatedAt: 1,
    rev: 1,
    remoteEtag: '"ghost"',
    dirty: false,
    dirtyAt: 0,
    isRoot: false
  });
  transport.seedBookmark({
    schema: 3,
    id: 'remote-ghost',
    url: 'https://example.com/ghost',
    title: '孤儿书签',
    folderId: 'ghost-folder',
    createdAt: 200,
    updatedAt: 200,
    rev: 1,
    deviceId: 'phone'
  });
  const report = await engine.run();
  const browserId = tree.bookmarkIdByUrl('1', 'https://example.com/ghost');
  assert.ok(browserId);
  assert.equal(tree.nodes.get(browserId).parentId, '1');
  assert.equal(report.recovered, 1);
});

test('a duplicate remote folder aliases the already-mapped browser folder', async () => {
  const { ledger, tree, transport, engine } = await setup();
  const dupBrowserId = tree.addFolder('1', '学习').id;
  tree.addBookmark(dupBrowserId, '原有', 'https://example.com/original');
  await engine.run();

  const rootId = rootFolderId(transport);
  const uploadedDup = Array.from(transport.folders.keys())
    .find((id) => id !== rootId && transport.folderBody(id).name === '学习');
  assert.ok(uploadedDup);

  transport.seedFolder({
    schema: 2,
    id: 'duplicate-study',
    parentId: rootId,
    name: '学习',
    position: 1,
    kind: '',
    createdAt: 10,
    updatedAt: 10,
    rev: 1,
    deviceId: 'phone'
  });
  transport.seedBookmark({
    schema: 3,
    id: 'remote-in-duplicate',
    url: 'https://example.com/in-duplicate',
    title: '重复夹里的书签',
    folderId: 'duplicate-study',
    createdAt: 10,
    updatedAt: 10,
    rev: 1,
    deviceId: 'phone'
  });

  const report = await engine.run();
  const duplicates = tree.node('1').children
    .map((id) => tree.node(id))
    .filter((node) => node.url === undefined && node.title === '学习');
  assert.equal(duplicates.length, 1);
  assert.ok(tree.bookmarkIdByUrl(dupBrowserId, 'https://example.com/in-duplicate'));
  assert.equal(report.skipped >= 1, true);
});
