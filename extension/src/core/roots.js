// Bookmark tree shape helpers.
//
// Permanent roots are identified in this order:
//   1. the legacy Chrome/Edge ids '1' (bookmarks bar) and '2' (other bookmarks);
//   2. localized titles for the two permanent folders.
// Structural position alone is NOT enough: Huawei Browser 6.11.2.300 puts the
// user's top-level folders (学习/开发/...) directly under the synthetic root
// and exposes no permanent folder nodes. When neither signal is present, the
// synthetic root itself is offered as the "书签栏" mirror root.

function isFolder(node) {
  return node !== null && node !== undefined && typeof node.url !== 'string';
}

function asArray(tree) {
  if (Array.isArray(tree)) {
    return tree;
  }
  return tree === null || tree === undefined ? [] : [tree];
}

function isSyntheticRoot(node) {
  if (!isFolder(node) || !Array.isArray(node.children)) {
    return false;
  }
  return node.parentId === undefined || node.parentId === null || node.parentId === '';
}

function pickSyntheticRoot(top) {
  if (top.length === 0) {
    return undefined;
  }
  // Stock Chromium returns exactly one parentless folder with children.
  if (top.length === 1 && isSyntheticRoot(top[0])) {
    return top[0];
  }
  const zero = top.find((node) => node.id === '0' && isFolder(node));
  if (zero !== undefined) {
    return zero;
  }
  return top.find((node) => isSyntheticRoot(node) && (node.title === undefined || node.title === ''));
}

const TOOLBAR_TITLES = [
  '书签栏', '收藏夹栏', '收藏夹', '收藏栏', '书签工具栏',
  'bookmarks bar', 'bookmark bar', 'favorites bar', 'favourites bar'
];
const UNFILED_TITLES = [
  '其他书签', '其他收藏', '其他收藏夹', '未分类书签',
  'other bookmarks', 'other favorites', 'other favourites'
];

function titleMatches(title, known) {
  if (typeof title !== 'string') {
    return false;
  }
  const value = title.trim().toLowerCase();
  return known.indexOf(value) >= 0;
}

function pickPermanentRoots(topFolders) {
  const legacyToolbar = topFolders.find((node) => node.id === '1');
  const legacyUnfiled = topFolders.find((node) => node.id === '2');
  if (legacyToolbar !== undefined && legacyUnfiled !== undefined) {
    return { toolbarNode: legacyToolbar, unfiledNode: legacyUnfiled };
  }
  const titledToolbar = topFolders.find((node) => titleMatches(node.title, TOOLBAR_TITLES));
  const titledUnfiled = topFolders.find((node) =>
    titleMatches(node.title, UNFILED_TITLES) && (titledToolbar === undefined || node.id !== titledToolbar.id));
  if (titledToolbar !== undefined && titledUnfiled !== undefined) {
    return { toolbarNode: titledToolbar, unfiledNode: titledUnfiled };
  }
  return { toolbarNode: undefined, unfiledNode: undefined };
}

export function analyzeBookmarkTree(tree) {
  const top = asArray(tree);
  const root = pickSyntheticRoot(top);
  const topFolders = root !== undefined
    ? (root.children || []).filter(isFolder)
    : top.filter((node) => isFolder(node) && node.id !== '0');
  const permanent = pickPermanentRoots(topFolders);
  const hasPermanent = permanent.toolbarNode !== undefined && permanent.unfiledNode !== undefined;
  return {
    root,
    topFolders,
    toolbarNode: permanent.toolbarNode,
    unfiledNode: permanent.unfiledNode,
    toolbarId: permanent.toolbarNode !== undefined ? permanent.toolbarNode.id : '',
    unfiledId: permanent.unfiledNode !== undefined ? permanent.unfiledNode.id : '',
    // Huawei-like trees have no permanent folder nodes; the synthetic root is
    // the bar in the browser UI, so it becomes the default mirror root.
    syntheticToolbar: !hasPermanent && root !== undefined
  };
}

export function classifyMirrorRoot(rootId, analysis) {
  if (analysis !== undefined) {
    if (analysis.syntheticToolbar === true && analysis.root !== undefined && rootId === analysis.root.id) {
      return 'toolbar';
    }
    if (analysis.toolbarId.length > 0 && rootId === analysis.toolbarId) {
      return 'toolbar';
    }
    if (analysis.unfiledId.length > 0 && rootId === analysis.unfiledId) {
      return 'unfiled';
    }
    // A structurally identified tree is authoritative: a custom folder that
    // happens to be called '1' must not be mistaken for the bar.
    if (analysis.toolbarId.length > 0 || analysis.unfiledId.length > 0 || analysis.syntheticToolbar === true) {
      return '';
    }
  }
  // Last resort for stock Chrome when the tree lookup failed.
  if (rootId === '1') {
    return 'toolbar';
  }
  if (rootId === '2') {
    return 'unfiled';
  }
  return '';
}

function addSubtree(folder, path, out, seen) {
  if (seen.has(folder.id)) {
    return;
  }
  seen.add(folder.id);
  out.push({ id: folder.id, label: path.join(' / ') });
  const children = (folder.children || []).filter(isFolder);
  for (const child of children) {
    const name = typeof child.title === 'string' && child.title.trim().length > 0
      ? child.title.trim()
      : '未命名文件夹';
    addSubtree(child, path.concat([name]), out, seen);
  }
}

// Options-page data: the default mirror root(s) pinned first, then every other
// folder as a custom choice.
export function collectRootOptions(tree) {
  const analysis = analyzeBookmarkTree(tree);
  const defaults = [];
  if (analysis.toolbarId.length > 0) {
    defaults.push({ id: analysis.toolbarId, label: '书签栏', kind: 'toolbar', synthetic: false });
  }
  if (analysis.unfiledId.length > 0) {
    defaults.push({ id: analysis.unfiledId, label: '其他书签', kind: 'unfiled', synthetic: false });
  }
  if (defaults.length === 0 && analysis.syntheticToolbar && analysis.root !== undefined) {
    defaults.push({ id: analysis.root.id, label: '书签栏', kind: 'toolbar', synthetic: true });
  }
  const custom = [];
  const seen = new Set();
  for (const item of defaults) {
    seen.add(item.id);
  }
  if (defaults.length > 0 && defaults[0].synthetic !== true) {
    // Children of the permanent roots are custom choices with a path label.
    const permanent = [analysis.toolbarNode, analysis.unfiledNode];
    for (let i = 0; i < permanent.length; i++) {
      const node = permanent[i];
      if (node === undefined) {
        continue;
      }
      const base = defaults[i].label;
      for (const child of (node.children || []).filter(isFolder)) {
        const name = typeof child.title === 'string' && child.title.trim().length > 0
          ? child.title.trim()
          : '未命名文件夹';
        addSubtree(child, [base, name], custom, seen);
      }
    }
  }
  // Folders outside the permanent roots (Huawei top-level folders, mobile
  // bookmarks, ...).
  for (const folder of analysis.topFolders) {
    if (seen.has(folder.id)) {
      continue;
    }
    const name = typeof folder.title === 'string' && folder.title.trim().length > 0
      ? folder.title.trim()
      : '未命名文件夹';
    addSubtree(folder, [name], custom, seen);
  }
  return { analysis, defaults, custom };
}
