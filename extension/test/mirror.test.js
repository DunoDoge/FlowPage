import test from 'node:test';
import assert from 'node:assert/strict';
import { FakeTree } from './helpers/fake-tree.js';
import {
  classifyMirrorRoot,
  rootFolderName,
  flattenSubtree,
  subtreeBrowserIds,
  buildBackup,
  restoreBackup,
  findSiblingFolder
} from '../src/core/mirror.js';

function shape(node) {
  return {
    title: node.title,
    url: node.url,
    children: (node.children || []).map(shape)
  };
}

test('classifies the browser synthetic roots', () => {
  assert.equal(classifyMirrorRoot('1'), 'toolbar');
  assert.equal(classifyMirrorRoot('2'), 'unfiled');
  assert.equal(classifyMirrorRoot('42'), '');
  assert.equal(rootFolderName('toolbar', '书签栏'), '书签栏');
  assert.equal(rootFolderName('unfiled', ''), '其他书签');
  assert.equal(rootFolderName('', '阅读'), '阅读');
});

test('flattenSubtree exposes parents and order without the root itself', async () => {
  const tree = new FakeTree();
  const folderId = tree.addFolder('1', '夹').id;
  tree.addBookmark('1', '甲', 'https://example.com/a');
  tree.addBookmark(folderId, '乙', 'https://example.com/b');
  const flat = flattenSubtree(await tree.getSubtree('1'));

  assert.equal(flat.byId.has('1'), true);
  assert.equal(flat.order.length, 3);
  assert.equal(flat.byId.get(folderId).parentId, '1');
  assert.equal(flat.byId.get(folderId).index, 0);
  assert.equal(flat.byId.get(folderId).isFolder, true);
  const nested = flat.order.find((entry) => entry.title === '乙');
  assert.equal(nested.parentId, folderId);

  const ids = subtreeBrowserIds(flat, folderId);
  assert.deepEqual(ids.sort(), [folderId, nested.id].sort());
});

test('backup restores structure and order, and never touches the network', async () => {
  const tree = new FakeTree();
  const folderId = tree.addFolder('1', 'A').id;
  tree.addBookmark('1', '一', 'https://example.com/1');
  tree.addBookmark(folderId, '二', 'https://example.com/2');
  tree.addBookmark(folderId, '三', 'https://example.com/3');

  const backup = buildBackup(await tree.getSubtree('1'), 12345);

  // Mangle the subtree the way a takeover would.
  await tree.removeTree(folderId);
  tree.addBookmark('1', '接管后新增', 'https://example.com/new');
  await tree.createFolder('1', '接管后新建夹');

  await restoreBackup(tree, backup);
  const restored = shape(await tree.getSubtree('1'));
  assert.deepEqual(restored.children.map((node) => node.title), ['A', '一']);
  assert.deepEqual(restored.children[0].children.map((node) => node.title), ['二', '三']);
  assert.equal(restored.children[1].url, 'https://example.com/1');
});

test('same-name sibling lookup is parent scoped', () => {
  const folders = [
    { flowpageId: 'f1', parentId: '', name: '技术' },
    { flowpageId: 'f2', parentId: 'x', name: '技术' }
  ];
  assert.equal(findSiblingFolder(folders, '', '技术').flowpageId, 'f1');
  assert.equal(findSiblingFolder(folders, 'x', '技术').flowpageId, 'f2');
  assert.equal(findSiblingFolder(folders, '', '其它'), undefined);
});
