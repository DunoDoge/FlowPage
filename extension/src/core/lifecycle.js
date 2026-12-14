// Takeover and rollback, kept out of background.js so the safety rules are
// testable without Chrome. Neither function receives a transport: takeover
// backs the subtree up locally only, and rollback must never emit a DELETE or
// tombstone to the server (design D2/D3).

import { buildBackup, restoreBackup } from './mirror.js';
import { CONFIG_KEY, MIRROR_KEY } from './config.js';
import { analyzeBookmarkTree, classifyMirrorRoot } from './roots.js';

export async function beginTakeover(options) {
  const { ledger, tree, config } = options;
  const now = options.now || (() => Date.now());

  // Validate the selection before touching the ledger: a stale id must never
  // produce a backup that cannot be restored or a sync that fails later with
  // "Can't find parent bookmark.".
  let rootNode;
  try {
    rootNode = await tree.getSubtree(config.mirrorRootId);
  } catch (error) {
    throw new Error('MIRROR_ROOT_INVALID');
  }
  if (rootNode === undefined || rootNode === null ||
    rootNode.id !== config.mirrorRootId || typeof rootNode.url === 'string') {
    throw new Error('MIRROR_ROOT_INVALID');
  }
  const analysis = analyzeBookmarkTree(await tree.getTree());
  const rootKind = classifyMirrorRoot(config.mirrorRootId, analysis);

  const backup = buildBackup(rootNode, now());
  await ledger.putBackup(backup);
  await ledger.clearMirrorState();
  await ledger.setMeta(CONFIG_KEY, config);
  await ledger.setMeta(MIRROR_KEY, {
    browserRootId: config.mirrorRootId,
    rootKind,
    rootFolderId: ''
  });
  return backup;
}

export async function rollbackMirror(options) {
  const { ledger, tree } = options;
  const backup = await ledger.getLatestBackup();
  if (backup === undefined) {
    throw new Error('NO_BACKUP');
  }
  const backupRoot = await tree.getNode(backup.rootId);
  if (backupRoot === undefined || backupRoot === null || typeof backupRoot.url === 'string') {
    throw new Error('BACKUP_ROOT_INVALID');
  }
  await ledger.setMeta('paused', true);
  try {
    // Restore is purely browser-side. The flowpage root folder id is forgotten
    // so the next round re-claims the restored tree instead of reading it as a
    // mass browser-side deletion.
    await restoreBackup(tree, backup);
    await ledger.clearMirrorState();
    const meta = await ledger.getMeta(MIRROR_KEY);
    if (meta !== undefined) {
      await ledger.setMeta(MIRROR_KEY, {
        browserRootId: meta.browserRootId,
        rootKind: meta.rootKind,
        rootFolderId: ''
      });
    }
  } finally {
    await ledger.setMeta('paused', false);
  }
  return { rootId: backup.rootId, createdAt: backup.createdAt };
}
