import test from 'node:test';
import assert from 'node:assert/strict';
import { analyzeBookmarkTree, classifyMirrorRoot, collectRootOptions } from '../src/core/roots.js';

function treeWith(toolbarId, unfiledId) {
  return [{
    id: '0',
    title: '',
    parentId: undefined,
    children: [
      {
        id: toolbarId,
        title: 'Favorites bar',
        parentId: '0',
        children: [
          { id: `${toolbarId}-tech`, title: '技术', parentId: toolbarId, children: [] }
        ]
      },
      {
        id: unfiledId,
        title: 'Other favorites',
        parentId: '0',
        children: [
          {
            id: `${unfiledId}-life`,
            title: '生活',
            parentId: unfiledId,
            children: [{ id: `${unfiledId}-trip`, title: '旅行', parentId: `${unfiledId}-life`, children: [] }]
          }
        ]
      },
      { id: 'mobile', title: '移动书签', parentId: '0', children: [] }
    ]
  }];
}

test('identifies permanent roots structurally for stock numeric ids', () => {
  const analysis = analyzeBookmarkTree(treeWith('1', '2'));
  assert.equal(analysis.toolbarId, '1');
  assert.equal(analysis.unfiledId, '2');
  assert.equal(classifyMirrorRoot('1', analysis), 'toolbar');
  assert.equal(classifyMirrorRoot('2', analysis), 'unfiled');
  assert.equal(classifyMirrorRoot('1-tech', analysis), '');
});

test('identifies permanent roots structurally for GUID ids (Huawei Browser)', () => {
  const bar = 'a540e645-bca0-49e0-aeee-90b84f38d155';
  const other = 'b650f756-dcb1-50f1-bfff-a1c95049e266';
  const analysis = analyzeBookmarkTree(treeWith(bar, other));
  assert.equal(analysis.toolbarId, bar);
  assert.equal(analysis.unfiledId, other);
  assert.equal(classifyMirrorRoot(bar, analysis), 'toolbar');
  assert.equal(classifyMirrorRoot(other, analysis), 'unfiled');
  // A structurally identified tree is authoritative: a custom folder called
  // '1' is not the bar.
  assert.equal(classifyMirrorRoot('1', analysis), '');
  assert.equal(classifyMirrorRoot('nope', analysis), '');
});

test('lists the permanent roots even when their ids are GUIDs', () => {
  const bar = 'a540e645-bca0-49e0-aeee-90b84f38d155';
  const other = 'b650f756-dcb1-50f1-bfff-a1c95049e266';
  const options = collectRootOptions(treeWith(bar, other));
  assert.deepEqual(options.defaults.map((item) => item.label), ['书签栏', '其他书签']);
  assert.deepEqual(options.defaults.map((item) => item.id), [bar, other]);
  const labels = options.custom.map((item) => item.label);
  assert.deepEqual(labels, ['书签栏 / 技术', '其他书签 / 生活', '其他书签 / 生活 / 旅行', '移动书签']);
  assert.equal(options.custom.some((item) => item.id === bar || item.id === other), false);
});

test('accepts a multi-top-level tree without a synthetic root', () => {
  const bar = { id: 'guid-bar', title: '书签栏', parentId: undefined, children: [] };
  const other = { id: 'guid-other', title: '其他书签', parentId: undefined, children: [] };
  const analysis = analyzeBookmarkTree([bar, other]);
  assert.equal(analysis.toolbarId, 'guid-bar');
  assert.equal(analysis.unfiledId, 'guid-other');
});

test('empty tree yields no defaults', () => {
  const options = collectRootOptions([]);
  assert.equal(options.defaults.length, 0);
  assert.equal(options.custom.length, 0);
});

test('a tree without permanent folders falls back to the synthetic root', () => {
  const options = collectRootOptions([{
    id: '0',
    title: '',
    parentId: undefined,
    children: [{ id: 'solo', title: '唯一文件夹', parentId: '0', children: [] }]
  }]);
  assert.deepEqual(options.defaults.map((item) => item.id), ['0']);
  assert.equal(options.defaults[0].synthetic, true);
  assert.deepEqual(options.custom.map((item) => item.id), ['solo']);
});

test('Huawei-style user folders are not mislabelled as permanent roots', () => {
  const options = collectRootOptions([{
    id: '0',
    title: '',
    parentId: undefined,
    children: [
      { id: 'u1', title: '学习', parentId: '0', children: [] },
      { id: 'u2', title: '开发', parentId: '0', children: [] },
      { id: 'u3', title: '安全', parentId: '0', children: [] }
    ]
  }]);
  assert.deepEqual(options.defaults.map((item) => item.label), ['书签栏']);
  assert.equal(options.defaults[0].id, '0');
  assert.equal(options.defaults[0].synthetic, true);
  assert.deepEqual(options.custom.map((item) => item.label), ['学习', '开发', '安全']);
});
