// Browser tree <-> flowpage tree mapping helpers and the takeover backup /
// rollback mechanics. Everything here is adapter-driven: `tree` is the
// bookmark API surface (Chrome in production, a fake in tests), and backups
// never touch the network (design D2/D3).

export const TOOLBAR_ROOT_ID = '1';
export const UNFILED_ROOT_ID = '2';

export function classifyMirrorRoot(browserRootId) {
  if (browserRootId === TOOLBAR_ROOT_ID) {
    return 'toolbar';
  }
  if (browserRootId === UNFILED_ROOT_ID) {
    return 'unfiled';
  }
  return '';
}

export function rootFolderName(kind, browserRootTitle) {
  const title = typeof browserRootTitle === 'string' ? browserRootTitle.trim() : '';
  if (title.length > 0) {
    return title;
  }
  if (kind === 'toolbar') {
    return '书签栏';
  }
  if (kind === 'unfiled') {
    return '其他书签';
  }
  return '流笺镜像';
}

// Flatten a chrome.bookmarks.getSubTree() result. The root entry is included
// in byId (so its title and id are available) but excluded from order, which
// therefore lists only the mirrored descendants in document order.
export function flattenSubtree(rootNode) {
  const byId = new Map();
  const order = [];
  const root = {
    id: rootNode.id,
    parentId: null,
    index: 0,
    title: rootNode.title || '',
    url: undefined,
    dateAdded: rootNode.dateAdded || 0,
    isFolder: true
  };
  byId.set(root.id, root);
  const walk = (node, parentId, index) => {
    const entry = {
      id: node.id,
      parentId,
      index,
      title: node.title || '',
      url: typeof node.url === 'string' ? node.url : undefined,
      dateAdded: node.dateAdded || 0,
      isFolder: typeof node.url !== 'string'
    };
    byId.set(entry.id, entry);
    order.push(entry);
    const children = node.children || [];
    for (let i = 0; i < children.length; i++) {
      walk(children[i], entry.id, i);
    }
  };
  const children = rootNode.children || [];
  for (let i = 0; i < children.length; i++) {
    walk(children[i], rootNode.id, i);
  }
  return { rootId: rootNode.id, byId, order };
}

export function subtreeBrowserIds(flat, browserId) {
  const ids = [];
  if (!flat.byId.has(browserId)) {
    return ids;
  }
  ids.push(browserId);
  for (const entry of flat.order) {
    let cursor = entry.parentId;
    while (cursor !== null && cursor !== undefined) {
      if (cursor === browserId) {
        ids.push(entry.id);
        break;
      }
      const parent = flat.byId.get(cursor);
      cursor = parent === undefined ? null : parent.parentId;
    }
  }
  return ids;
}

function sanitizeNode(node) {
  return {
    title: node.title || '',
    url: typeof node.url === 'string' ? node.url : undefined,
    dateAdded: node.dateAdded || 0,
    children: (node.children || []).map(sanitizeNode)
  };
}

// The backup is stored in IndexedDB only; it is never uploaded (requirement:
// 备份不上行).
export function buildBackup(rootNode, createdAt) {
  return {
    id: `backup-${createdAt}`,
    schema: 1,
    rootId: rootNode.id,
    createdAt,
    node: sanitizeNode(rootNode)
  };
}

async function restoreChildren(tree, parentId, children) {
  for (let i = 0; i < children.length; i++) {
    const node = children[i];
    if (typeof node.url === 'string') {
      await tree.createBookmark(parentId, node.title, node.url, i);
      continue;
    }
    const created = await tree.createFolder(parentId, node.title, i);
    await restoreChildren(tree, created.id, node.children || []);
  }
}

// Restore the captured subtree verbatim (structure and order). The caller
// must have paused sync and will clear the ledger afterwards so the restored
// tree is re-claimed instead of being interpreted as browser-side deletions.
export async function restoreBackup(tree, backup) {
  const children = await tree.getChildren(backup.rootId);
  for (const child of children) {
    await tree.removeTree(child.id);
  }
  await restoreChildren(tree, backup.rootId, backup.node.children || []);
}

// Same-parent, same-name merge (D8): reuse the existing flowpage folder rather
// than creating a duplicate. Root folder ids are excluded by the caller.
export function findSiblingFolder(folders, parentId, name) {
  const wanted = name.trim();
  for (const folder of folders) {
    if (folder.parentId === parentId && folder.name.trim() === wanted) {
      return folder;
    }
  }
  return undefined;
}
