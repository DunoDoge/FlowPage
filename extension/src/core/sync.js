// One mirror round: flowpage WebDAV <-> browser bookmark subtree.
//
// Round order (matches the app's sync philosophy and design D8/D9):
//   1. resolve/create the flowpage folder that represents the mirror root
//   2. remote tombstones -> remove browser nodes
//   3. remote folders (parents first), then remote bookmarks
//   4. unclaimed browser folders (parents first), then unclaimed bookmarks
//   5. flush locally dirty folders, then bookmarks
//   6. tombstone browser-side deletions
//
// Browser edits only ever mark rows dirty (see background.js); all network
// work happens here. A 412 leaves the row dirty for the next round. Every
// entity is written to the ledger as soon as it is reconciled, so an MV3
// worker that is killed mid-round resumes on the next alarm without duplicates
// (design D9: no explicit batching/progress cursor is needed).

import { intakeIdentity } from './urlkey.js';
import { expandShortLink } from './shortlink.js';
import { bookmarkUploadRecord, folderUploadRecord } from './projection.js';
import {
  findSiblingFolder,
  flattenSubtree,
  rootFolderName,
  subtreeBrowserIds
} from './mirror.js';
import { analyzeBookmarkTree, classifyMirrorRoot } from './roots.js';

function parseJson(text) {
  try {
    return JSON.parse(text);
  } catch (error) {
    return undefined;
  }
}

function normalizeFolderRecord(raw, fallbackId) {
  return {
    schema: 2,
    id: typeof raw.id === 'string' && raw.id.length > 0 ? raw.id : fallbackId,
    parentId: typeof raw.parentId === 'string' ? raw.parentId : '',
    name: typeof raw.name === 'string' ? raw.name : '',
    position: typeof raw.position === 'number' ? raw.position : 0,
    kind: typeof raw.kind === 'string' ? raw.kind : '',
    createdAt: typeof raw.createdAt === 'number' ? raw.createdAt : 0,
    updatedAt: typeof raw.updatedAt === 'number' ? raw.updatedAt : 0,
    rev: typeof raw.rev === 'number' ? raw.rev : 1,
    deviceId: typeof raw.deviceId === 'string' ? raw.deviceId : ''
  };
}

function normalizeBookmarkRecord(raw, fallbackId) {
  return {
    id: typeof raw.id === 'string' && raw.id.length > 0 ? raw.id : fallbackId,
    url: typeof raw.url === 'string' ? raw.url : '',
    title: typeof raw.title === 'string' ? raw.title : '',
    folderId: typeof raw.folderId === 'string' ? raw.folderId : '',
    createdAt: typeof raw.createdAt === 'number' ? raw.createdAt : 0,
    updatedAt: typeof raw.updatedAt === 'number' ? raw.updatedAt : 0,
    rev: typeof raw.rev === 'number' ? raw.rev : 1,
    deviceId: typeof raw.deviceId === 'string' ? raw.deviceId : '',
    deleted: raw.deleted === true
  };
}

function folderRowFromRecord(record, browserId, etag, isRoot) {
  return {
    flowpageId: record.id,
    browserId,
    name: record.name,
    parentId: record.parentId,
    position: record.position,
    kind: record.kind,
    createdAt: record.createdAt,
    updatedAt: record.updatedAt,
    rev: record.rev,
    deviceId: record.deviceId,
    remoteEtag: etag,
    dirty: false,
    dirtyAt: 0,
    isRoot: isRoot === true
  };
}

function folderRecordFromRow(row) {
  return {
    schema: 2,
    id: row.flowpageId,
    parentId: row.parentId,
    name: row.name,
    position: row.position,
    kind: row.kind,
    createdAt: row.createdAt,
    updatedAt: row.updatedAt,
    rev: row.rev,
    deviceId: row.deviceId
  };
}

function bookmarkRowFromRecord(record, browserId, identity, etag) {
  return {
    flowpageId: record.id,
    browserId,
    url: record.url,
    urlKey: identity.urlKey,
    platformKey: identity.platformKey,
    title: record.title,
    folderId: record.folderId,
    createdAt: record.createdAt,
    updatedAt: record.updatedAt,
    rev: record.rev,
    remoteEtag: etag,
    dirty: false,
    dirtyAt: 0
  };
}

function isPreconditionFailed(error) {
  return error instanceof Error && error.message === 'PUT_412';
}

function isMissingNode(error) {
  if (!(error instanceof Error)) {
    return false;
  }
  return error.message.indexOf('NO_NODE') === 0 || error.message.indexOf('No bookmark') >= 0;
}

export class SyncEngine {
  constructor(options) {
    this.ledger = options.ledger;
    this.transport = options.transport;
    this.tree = options.tree;
    this.deviceId = options.deviceId;
    this.now = options.now || (() => Date.now());
    this.newId = options.newId || (() => globalThis.crypto.randomUUID());
    this.expand = options.expand || ((url) => expandShortLink(url));
    this.report = {
      uploaded: 0,
      downloaded: 0,
      deleted: 0,
      skipped: 0,
      failed: 0,
      recovered: 0,
      message: ''
    };
    this.flat = { rootId: '', byId: new Map(), order: [] };
    this.claimed = new Set();
    this.browserIdentityCache = new Map();
    this.browserUrlIndex = undefined;
    // flowpage folder id -> browser folder id for same-name duplicates that
    // must share the already-mapped browser folder instead of creating another
    // one (D8 merge on the download side).
    this.folderAliases = new Map();
  }

  identityOf(url) {
    return intakeIdentity(url);
  }

  browserIdentity(node) {
    if (this.browserIdentityCache.has(node.id)) {
      return this.browserIdentityCache.get(node.id);
    }
    return undefined;
  }

  async browserIdentityResolved(node) {
    const cached = this.browserIdentity(node);
    if (cached !== undefined) {
      return cached;
    }
    const expanded = await this.expand(node.url);
    const identity = intakeIdentity(expanded);
    this.browserIdentityCache.set(node.id, identity);
    return identity;
  }

  async ensureBrowserUrlIndex() {
    if (this.browserUrlIndex !== undefined) {
      return;
    }
    const index = new Map();
    for (const entry of this.flat.order) {
      if (entry.isFolder || this.claimed.has(entry.id)) {
        continue;
      }
      const identity = await this.browserIdentityResolved(entry);
      if (identity.urlKey.length > 0 && !index.has(identity.urlKey)) {
        index.set(identity.urlKey, entry.id);
      }
    }
    this.browserUrlIndex = index;
  }

  async findUnclaimedBrowserBookmark(urlKey) {
    if (urlKey.length === 0) {
      return undefined;
    }
    await this.ensureBrowserUrlIndex();
    const id = this.browserUrlIndex.get(urlKey);
    if (id === undefined || this.claimed.has(id)) {
      return undefined;
    }
    return this.flat.byId.get(id);
  }

  findUnclaimedBrowserFolder(parentBrowserId, name) {
    const wanted = name.trim();
    for (const entry of this.flat.order) {
      if (!entry.isFolder || this.claimed.has(entry.id) || entry.parentId !== parentBrowserId) {
        continue;
      }
      if (entry.title.trim() === wanted) {
        return entry;
      }
    }
    return undefined;
  }

  findClaimedBrowserFolder(parentBrowserId, name) {
    const wanted = name.trim();
    for (const entry of this.flat.order) {
      if (!entry.isFolder || !this.claimed.has(entry.id) || entry.parentId !== parentBrowserId) {
        continue;
      }
      if (entry.title.trim() === wanted) {
        return entry;
      }
    }
    return undefined;
  }

  async browserParentIdForRemoteFolder(folderFlowpageId, root) {
    if (folderFlowpageId.length === 0 || folderFlowpageId === root.record.id) {
      return root.browserId;
    }
    const aliased = this.folderAliases.get(folderFlowpageId);
    if (aliased !== undefined && this.flat.byId.has(aliased)) {
      return aliased;
    }
    const mapped = await this.ledger.getFolder(folderFlowpageId);
    return mapped === undefined ? root.browserId : mapped.browserId;
  }

  async flowpageParentIdForBrowser(browserParentId, root) {
    if (browserParentId === root.browserId) {
      return root.record.id;
    }
    const mapped = await this.ledger.getFolderByBrowserId(browserParentId);
    return mapped === undefined ? root.record.id : mapped.flowpageId;
  }

  async latestMirrorMeta() {
    const meta = await this.ledger.getMeta('mirror');
    if (meta === undefined || typeof meta.browserRootId !== 'string') {
      throw new Error('NO_MIRROR_ROOT');
    }
    return meta;
  }

  async snapshotTree(rootBrowserId) {
    let node;
    try {
      node = await this.tree.getSubtree(rootBrowserId);
    } catch (error) {
      // Chrome/Edge reject a missing id; surface the same actionable code as
      // an explicit validation failure instead of a raw browser message.
      throw new Error('MIRROR_ROOT_MISSING');
    }
    if (node === undefined || node === null) {
      throw new Error('MIRROR_ROOT_MISSING');
    }
    this.flat = flattenSubtree(node);
    return node;
  }

  async ensureRootFolder(meta, rootNode, remoteFolderItems, tombstoneSet) {
    const ledger = this.ledger;
    let rootFolderId = typeof meta.rootFolderId === 'string' ? meta.rootFolderId : '';
    if (rootFolderId.length > 0) {
      if (tombstoneSet.has(rootFolderId)) {
        // The app deleted the folder that represents the browser root. Do not
        // mirror that deletion into the browser's bookmark bar.
        throw new Error('MIRROR_ROOT_REMOVED');
      }
      const row = await ledger.getFolder(rootFolderId);
      if (row !== undefined) {
        if (!row.isRoot) {
          row.isRoot = true;
          row.browserId = rootNode.id;
          await ledger.putFolder(row);
        }
        return { record: folderRecordFromRow(row), etag: row.remoteEtag, browserId: rootNode.id, row };
      }
      const listed = remoteFolderItems.find((item) => item.name === rootFolderId);
      if (listed !== undefined) {
        const loaded = await this.loadFolderRecord(listed);
        if (loaded !== undefined) {
          const row2 = folderRowFromRecord(loaded.record, rootNode.id, loaded.etag, true);
          await ledger.putFolder(row2);
          return { record: loaded.record, etag: loaded.etag, browserId: rootNode.id, row: row2 };
        }
      }
      rootFolderId = '';
    }

    let kind = typeof meta.rootKind === 'string' ? meta.rootKind : '';
    if (kind.length === 0) {
      // Older mirror metadata predates structural root detection.
      try {
        kind = classifyMirrorRoot(meta.browserRootId, analyzeBookmarkTree(await this.tree.getTree()));
      } catch (error) {
        kind = classifyMirrorRoot(meta.browserRootId);
      }
    }
    const name = rootFolderName(kind, rootNode.title);

    let reusable;
    if (remoteFolderItems.length > 0) {
      for (const item of remoteFolderItems) {
        if (tombstoneSet.has(item.name)) {
          continue;
        }
        const loaded = await this.loadFolderRecord(item);
        if (loaded === undefined || loaded.record.parentId !== '') {
          continue;
        }
        if (kind.length > 0 ? loaded.record.kind === kind : loaded.record.name.trim() === name) {
          reusable = loaded;
          break;
        }
      }
    }

    let record;
    let etag;
    if (reusable !== undefined) {
      record = reusable.record;
      etag = reusable.etag;
    } else {
      record = {
        schema: 2,
        id: this.newId(),
        parentId: '',
        name,
        position: 0,
        kind,
        createdAt: this.now(),
        updatedAt: this.now(),
        rev: 1,
        deviceId: this.deviceId
      };
      etag = await this.transport.putFolder(record.id, JSON.stringify(record), '');
      this.report.uploaded += 1;
    }
    const row = folderRowFromRecord(record, rootNode.id, etag, true);
    await ledger.putFolder(row);
    await ledger.setMeta('mirror', {
      browserRootId: meta.browserRootId,
      rootKind: kind,
      rootFolderId: record.id
    });
    return { record, etag, browserId: rootNode.id, row };
  }

  async loadFolderRecord(item) {
    const cached = await this.ledger.getFolder(item.name);
    if (cached !== undefined && cached.remoteEtag === item.etag) {
      return { record: folderRecordFromRow(cached), etag: item.etag };
    }
    const response = await this.transport.getFolder(item.name);
    if (response.status !== 200) {
      return undefined;
    }
    const raw = parseJson(response.body);
    if (raw === undefined || raw === null || typeof raw !== 'object') {
      return undefined;
    }
    return {
      record: normalizeFolderRecord(raw, item.name),
      etag: response.etag.length > 0 ? response.etag : item.etag
    };
  }

  isMissingParent(error) {
    const message = error instanceof Error ? error.message : String(error);
    return message.indexOf("Can't find parent bookmark") >= 0 || message.indexOf('NO_PARENT') >= 0;
  }

  isIndexError(error) {
    const message = error instanceof Error ? error.message : String(error);
    return message.indexOf('Index out of bounds') >= 0 ||
      message.indexOf('index out of bounds') >= 0 ||
      message.indexOf('Invalid index') >= 0;
  }

  // A stale parent (deleted folder, or a remote record pointing at a folder
  // that no longer exists in the browser) must not fail the whole round: land
  // the item at the mirror root instead. Only a broken root aborts.
  async createFolderSafe(parentId, name, index, root) {
    try {
      return await this.tree.createFolder(parentId, name, index);
    } catch (error) {
      if (this.isIndexError(error) && typeof index === 'number') {
        // Positions are advisory; an out-of-range insert appends instead of
        // failing the round.
        return await this.createFolderSafe(parentId, name, undefined, root);
      }
      if (!this.isMissingParent(error) || parentId === root.browserId) {
        throw this.isMissingParent(error) && parentId === root.browserId
          ? new Error('MIRROR_ROOT_NOT_WRITABLE')
          : error;
      }
      const created = await this.tree.createFolder(root.browserId, name);
      this.report.recovered += 1;
      return created;
    }
  }

  async createBookmarkSafe(parentId, title, url, root) {
    try {
      return await this.tree.createBookmark(parentId, title, url);
    } catch (error) {
      if (!this.isMissingParent(error) || parentId === root.browserId) {
        throw this.isMissingParent(error) && parentId === root.browserId
          ? new Error('MIRROR_ROOT_NOT_WRITABLE')
          : error;
      }
      const created = await this.tree.createBookmark(root.browserId, title, url);
      this.report.recovered += 1;
      return created;
    }
  }

  async moveSafe(browserId, parentId, index, root) {
    try {
      await this.tree.move(browserId, parentId, index);
    } catch (error) {
      if (this.isIndexError(error) && typeof index === 'number') {
        await this.tree.move(browserId, parentId);
        return;
      }
      if (!this.isMissingParent(error) || parentId === root.browserId) {
        throw this.isMissingParent(error) && parentId === root.browserId
          ? new Error('MIRROR_ROOT_NOT_WRITABLE')
          : error;
      }
      await this.tree.move(browserId, root.browserId);
      this.report.recovered += 1;
    }
  }

  async syncRemoteFolders(records, root, tombstoneSet) {
    const byId = new Map();
    for (const loaded of records) {
      byId.set(loaded.record.id, loaded.record);
    }
    const depthOf = (record) => {
      let depth = 0;
      let cursor = record.parentId;
      const seen = new Set();
      while (cursor.length > 0 && byId.has(cursor) && !seen.has(cursor)) {
        seen.add(cursor);
        depth += 1;
        cursor = byId.get(cursor).parentId;
      }
      return depth;
    };
    records.sort((a, b) => depthOf(a.record) - depthOf(b.record));

    for (const loaded of records) {
      const record = loaded.record;
      const etag = loaded.etag;
      if (tombstoneSet.has(record.id) || record.id === root.record.id) {
        continue;
      }
      const row = await this.ledger.getFolder(record.id);
      if (row !== undefined) {
        if (row.isRoot) {
          continue;
        }
        if (row.dirty) {
          // LWW compares against the local edit time, not the last synced
          // remote time: a browser edit made after the remote write must win
          // even when the remote timestamp is newer than the previous sync.
          const localTime = row.dirtyAt > 0 ? row.dirtyAt : row.updatedAt;
          if (record.updatedAt > localTime) {
            await this.applyRemoteFolder(row, record, etag, root);
          } else if (row.remoteEtag !== etag) {
            // Local edit is newer but the remote etag moved: refresh the
            // baseline so the flush can overwrite it instead of 412-ing forever.
            row.remoteEtag = etag;
            await this.ledger.putFolder(row);
          }
          continue;
        }
        if (record.updatedAt > row.updatedAt) {
          await this.applyRemoteFolder(row, record, etag, root);
        } else if (row.remoteEtag !== etag) {
          row.remoteEtag = etag;
          row.rev = record.rev;
          await this.ledger.putFolder(row);
        }
        continue;
      }

      const parentBrowserId = await this.browserParentIdForRemoteFolder(record.parentId, root);
      const existing = this.findUnclaimedBrowserFolder(parentBrowserId, record.name);
      if (existing === undefined) {
        const claimedSameName = this.findClaimedBrowserFolder(parentBrowserId, record.name);
        if (claimedSameName !== undefined) {
          // A duplicate flowpage folder (same parent + name, e.g. residue from
          // the pre-GUID fix) shares the already-mapped browser folder. Its
          // children resolve through the alias instead of creating a second
          // browser folder.
          this.folderAliases.set(record.id, claimedSameName.id);
          this.report.skipped += 1;
          continue;
        }
      }
      let browserId;
      if (existing !== undefined) {
        browserId = existing.id;
        this.claimed.add(browserId);
      } else {
        const created = await this.createFolderSafe(parentBrowserId, record.name, record.position, root);
        browserId = created.id;
        this.claimed.add(browserId);
        this.flat.byId.set(browserId, {
          id: browserId,
          parentId: parentBrowserId,
          index: record.position,
          title: record.name,
          url: undefined,
          dateAdded: record.createdAt,
          isFolder: true
        });
        this.flat.order.push(this.flat.byId.get(browserId));
      }
      await this.ledger.putFolder(folderRowFromRecord(record, browserId, etag, false));
      this.report.downloaded += 1;
    }
  }

  async applyRemoteFolder(row, record, etag, root) {
    const node = this.flat.byId.get(row.browserId);
    if (node === undefined) {
      // Browser deleted the folder; the flush phase writes the tombstone.
      return;
    }
    const parentBrowserId = await this.browserParentIdForRemoteFolder(record.parentId, root);
    if (node.parentId !== parentBrowserId) {
      await this.moveSafe(row.browserId, parentBrowserId, record.position, root);
      node.parentId = parentBrowserId;
      node.index = record.position;
    }
    if (record.name.length > 0 && node.title !== record.name) {
      await this.tree.update(row.browserId, { title: record.name });
      node.title = record.name;
    }
    row.name = record.name;
    row.parentId = record.parentId;
    row.position = record.position;
    row.kind = record.kind;
    row.createdAt = record.createdAt;
    row.rev = record.rev;
    row.updatedAt = record.updatedAt;
    row.remoteEtag = etag;
    row.dirty = false;
    row.dirtyAt = 0;
    await this.ledger.putFolder(row);
    this.report.downloaded += 1;
  }

  async syncRemoteBookmarks(remoteItems, root, tombstoneSet) {
    const knownIds = new Set();
    for (const item of remoteItems) {
      if (item.name.length === 0 || tombstoneSet.has(item.name)) {
        continue;
      }
      const row = await this.ledger.getBookmark(item.name);
      if (row === undefined) {
        continue;
      }
      knownIds.add(item.name);
      if (!row.dirty && row.remoteEtag === item.etag) {
        continue;
      }
      const response = await this.transport.getItem(item.name);
      if (response.status !== 200) {
        continue;
      }
      const raw = parseJson(response.body);
      if (raw === undefined || raw === null || typeof raw !== 'object') {
        continue;
      }
      const record = normalizeBookmarkRecord(raw, item.name);
      const etag = response.etag.length > 0 ? response.etag : item.etag;
      if (record.deleted) {
        await this.removeBrowserBookmark(row);
        continue;
      }
      if (row.dirty) {
        const localTime = row.dirtyAt > 0 ? row.dirtyAt : row.updatedAt;
        if (record.updatedAt > localTime) {
          await this.applyRemoteBookmark(row, record, etag, root);
        } else if (row.remoteEtag !== etag) {
          // Remote advanced past our last synced version, but the local edit is
          // newer (LWW local-wins). Adopt the current etag so the flush
          // overwrites this exact version instead of 412-ing every round and
          // never uploading the local change.
          row.remoteEtag = etag;
          await this.ledger.putBookmark(row);
        }
        continue;
      }
      if (record.updatedAt > row.updatedAt) {
        await this.applyRemoteBookmark(row, record, etag, root);
      } else if (row.remoteEtag !== etag) {
        row.remoteEtag = etag;
        row.rev = record.rev;
        await this.ledger.putBookmark(row);
      }
    }

    // New remote ids: fetch once, then converge by url_key before writing any
    // browser node. Two ids can describe the same URL when another client
    // created the link before url_key convergence; keep the newest and
    // tombstone the rest (spec: 同一 URL 不同 id 收敛).
    const fresh = [];
    for (const item of remoteItems) {
      if (item.name.length === 0 || tombstoneSet.has(item.name) || knownIds.has(item.name)) {
        continue;
      }
      const response = await this.transport.getItem(item.name);
      if (response.status !== 200) {
        continue;
      }
      const raw = parseJson(response.body);
      if (raw === undefined || raw === null || typeof raw !== 'object') {
        continue;
      }
      const record = normalizeBookmarkRecord(raw, item.name);
      if (record.deleted) {
        continue;
      }
      const identity = this.identityOf(record.url);
      if (identity.urlKey.length === 0) {
        continue;
      }
      fresh.push({
        record,
        etag: response.etag.length > 0 ? response.etag : item.etag,
        identity
      });
    }

    const winners = new Map();
    for (const entry of fresh) {
      const previous = winners.get(entry.identity.urlKey);
      if (previous === undefined || entry.record.updatedAt > previous.record.updatedAt) {
        winners.set(entry.identity.urlKey, entry);
      }
    }

    for (const entry of fresh) {
      const winner = winners.get(entry.identity.urlKey);
      if (winner !== entry) {
        await this.transport.putTombstone(entry.record.id);
        await this.transport.removeItem(entry.record.id);
        this.report.deleted += 1;
        continue;
      }
      let forcedBrowserNode;
      const duplicate = await this.ledger.getBookmarkByUrlKey(entry.identity.urlKey);
      if (duplicate !== undefined) {
        if (entry.record.updatedAt > duplicate.updatedAt) {
          // The incoming id is newer: the previously mirrored copy loses and
          // the existing browser node is re-used for the new identity.
          forcedBrowserNode = this.flat.byId.get(duplicate.browserId);
          await this.transport.putTombstone(duplicate.flowpageId);
          await this.transport.removeItem(duplicate.flowpageId);
          await this.ledger.deleteBookmark(duplicate.flowpageId);
          if (forcedBrowserNode !== undefined) {
            this.claimed.delete(forcedBrowserNode.id);
          }
          this.report.deleted += 1;
        } else {
          await this.transport.putTombstone(entry.record.id);
          await this.transport.removeItem(entry.record.id);
          this.report.deleted += 1;
          continue;
        }
      }

      const browserNode = forcedBrowserNode !== undefined
        ? forcedBrowserNode
        : await this.findUnclaimedBrowserBookmark(entry.identity.urlKey);
      let browserId;
      if (browserNode !== undefined) {
        browserId = browserNode.id;
        this.claimed.add(browserId);
        if (entry.record.title.length > 0 && browserNode.title !== entry.record.title) {
          await this.tree.update(browserId, { title: entry.record.title });
          browserNode.title = entry.record.title;
        }
      } else {
        const parentBrowserId = await this.browserParentIdForRemoteFolder(entry.record.folderId, root);
        const created = await this.createBookmarkSafe(parentBrowserId, entry.record.title, entry.record.url, root);
        browserId = created.id;
        this.claimed.add(browserId);
        this.flat.byId.set(browserId, {
          id: browserId,
          parentId: parentBrowserId,
          index: 0,
          title: entry.record.title,
          url: entry.record.url,
          dateAdded: entry.record.createdAt,
          isFolder: false
        });
        this.flat.order.push(this.flat.byId.get(browserId));
      }
      await this.ledger.putBookmark(bookmarkRowFromRecord(entry.record, browserId, entry.identity, entry.etag));
      this.report.downloaded += 1;
    }
  }

  async removeBrowserBookmark(row) {
    if (this.flat.byId.has(row.browserId)) {
      await this.safeRemoveTree(row.browserId);
    }
    await this.ledger.deleteBookmark(row.flowpageId);
    this.report.deleted += 1;
  }

  async applyRemoteBookmark(row, record, etag, root) {
    const node = this.flat.byId.get(row.browserId);
    if (node === undefined) {
      return;
    }
    const identity = this.identityOf(record.url);
    const parentBrowserId = await this.browserParentIdForRemoteFolder(record.folderId, root);
    if (node.url !== record.url || (record.title.length > 0 && node.title !== record.title)) {
      const changes = { url: record.url };
      if (record.title.length > 0) {
        changes.title = record.title;
      }
      await this.tree.update(row.browserId, changes);
      node.url = record.url;
      if (record.title.length > 0) {
        node.title = record.title;
      }
    }
    if (node.parentId !== parentBrowserId) {
      await this.moveSafe(row.browserId, parentBrowserId, undefined, root);
      node.parentId = parentBrowserId;
    }
    row.url = record.url;
    row.urlKey = identity.urlKey;
    row.platformKey = identity.platformKey;
    row.title = record.title;
    row.folderId = record.folderId;
    row.createdAt = record.createdAt;
    row.rev = record.rev;
    row.updatedAt = record.updatedAt;
    row.remoteEtag = etag;
    row.dirty = false;
    row.dirtyAt = 0;
    await this.ledger.putBookmark(row);
    this.report.downloaded += 1;
  }

  // Browser-side folders that have no ledger row yet: create them upstream.
  // Runs in document order so a parent is mapped before its children.
  async scanBrowserFolders(root) {
    const folders = await this.ledger.listFolders();
    for (const entry of this.flat.order) {
      if (!entry.isFolder || this.claimed.has(entry.id)) {
        continue;
      }
      const parentFlowpageId = await this.flowpageParentIdForBrowser(entry.parentId, root);
      const name = entry.title.trim().length > 0 ? entry.title.trim() : '未命名文件夹';
      let sibling = findSiblingFolder(folders, parentFlowpageId, name);
      if (sibling !== undefined && sibling.browserId !== entry.id && this.flat.byId.has(sibling.browserId)) {
        // The flowpage folder is already mirrored by another browser folder
        // (two same-name siblings). Merging keeps one browser copy; this one
        // stays local-only like a duplicate bookmark.
        sibling = undefined;
        this.claimed.add(entry.id);
        continue;
      }
      let row;
      if (sibling !== undefined) {
        row = sibling;
        row.browserId = entry.id;
        row.dirty = false;
        row.dirtyAt = 0;
        await this.ledger.putFolder(row);
      } else {
        const flowpageId = this.newId();
        const createdAt = entry.dateAdded > 0 ? entry.dateAdded : this.now();
        const record = folderUploadRecord({
          id: flowpageId,
          parentId: parentFlowpageId,
          name,
          position: entry.index,
          kind: '',
          createdAt,
          updatedAt: createdAt,
          rev: 1,
          deviceId: this.deviceId
        });
        const etag = await this.transport.putFolder(flowpageId, JSON.stringify(record), '');
        row = folderRowFromRecord(record, entry.id, etag, false);
        await this.ledger.putFolder(row);
        folders.push(row);
        this.report.uploaded += 1;
      }
      this.claimed.add(entry.id);
    }
  }

  async scanBrowserBookmarks(root) {
    for (const entry of this.flat.order) {
      if (entry.isFolder || this.claimed.has(entry.id)) {
        continue;
      }
      const identity = await this.browserIdentityResolved(entry);
      if (identity.urlKey.length === 0) {
        this.claimed.add(entry.id);
        continue;
      }
      let existing = await this.ledger.getBookmarkByUrlKey(identity.urlKey);
      if (existing === undefined && identity.platformKey.length > 0) {
        const byPlatform = await this.ledger.getBookmarksByPlatformKey(identity.platformKey);
        existing = byPlatform.length > 0 ? byPlatform[0] : undefined;
      }
      if (existing !== undefined) {
        if (existing.browserId !== entry.id && this.flat.byId.has(existing.browserId)) {
          // This URL is already represented by another browser node; do not
          // upload a second flowpage row.
          this.claimed.add(entry.id);
          continue;
        }
        existing.browserId = entry.id;
        await this.ledger.putBookmark(existing);
        this.claimed.add(entry.id);
        continue;
      }
      const parentFlowpageId = await this.flowpageParentIdForBrowser(entry.parentId, root);
      const flowpageId = this.newId();
      const createdAt = entry.dateAdded > 0 ? entry.dateAdded : this.now();
      const record = bookmarkUploadRecord({
        id: flowpageId,
        url: identity.canonicalUrl,
        title: entry.title,
        folderId: parentFlowpageId,
        createdAt,
        updatedAt: createdAt,
        rev: 1,
        deviceId: this.deviceId
      });
      const etag = await this.transport.putItem(flowpageId, JSON.stringify(record), '');
      await this.ledger.putBookmark({
        flowpageId,
        browserId: entry.id,
        url: record.url,
        urlKey: identity.urlKey,
        platformKey: identity.platformKey,
        title: record.title,
        folderId: record.folderId,
        createdAt: record.createdAt,
        updatedAt: record.updatedAt,
        rev: record.rev,
        remoteEtag: etag,
        dirty: false,
        dirtyAt: 0
      });
      this.claimed.add(entry.id);
      this.report.uploaded += 1;
    }
  }

  async safeRemoveTree(browserId) {
    try {
      await this.tree.removeTree(browserId);
    } catch (error) {
      // A tombstone for a descendant may arrive in the same round; the node
      // is already gone, which is exactly the desired end state.
      if (!isMissingNode(error)) {
        throw error;
      }
    }
  }

  async deleteFolderUpstream(row) {
    await this.transport.putTombstone(row.flowpageId);
    await this.transport.removeFolder(row.flowpageId);
    await this.ledger.deleteFolder(row.flowpageId);
    this.report.deleted += 1;
  }

  async deleteBookmarkUpstream(row) {
    await this.transport.putTombstone(row.flowpageId);
    await this.transport.removeItem(row.flowpageId);
    await this.ledger.deleteBookmark(row.flowpageId);
    this.report.deleted += 1;
  }

  async flushDirtyFolders(root) {
    const rows = await this.ledger.listFolders();
    for (const row of rows) {
      if (row.isRoot) {
        continue;
      }
      const node = this.flat.byId.get(row.browserId);
      if (node === undefined) {
        await this.deleteFolderUpstream(row);
        continue;
      }
      if (!row.dirty) {
        continue;
      }
      const parentFlowpageId = await this.flowpageParentIdForBrowser(node.parentId, root);
      const record = folderUploadRecord({
        id: row.flowpageId,
        parentId: parentFlowpageId,
        name: node.title.trim().length > 0 ? node.title.trim() : '未命名文件夹',
        position: node.index,
        kind: row.kind,
        createdAt: row.createdAt > 0 ? row.createdAt : this.now(),
        updatedAt: row.dirtyAt > 0 ? row.dirtyAt : this.now(),
        rev: row.rev + 1,
        deviceId: this.deviceId
      });
      try {
        const etag = await this.transport.putFolder(row.flowpageId, JSON.stringify(record), row.remoteEtag);
        row.name = record.name;
        row.parentId = record.parentId;
        row.position = record.position;
        row.createdAt = record.createdAt;
        row.updatedAt = record.updatedAt;
        row.rev = record.rev;
        row.remoteEtag = etag;
        row.dirty = false;
        row.dirtyAt = 0;
        await this.ledger.putFolder(row);
        this.report.uploaded += 1;
      } catch (error) {
        if (isPreconditionFailed(error)) {
          // Someone else wrote this record; keep the local change pending for
          // the next round's LWW decision.
          this.report.skipped += 1;
          continue;
        }
        throw error;
      }
    }
  }

  async flushDirtyBookmarks(root) {
    const rows = await this.ledger.listBookmarks();
    for (const row of rows) {
      const node = this.flat.byId.get(row.browserId);
      if (node === undefined) {
        await this.deleteBookmarkUpstream(row);
        continue;
      }
      if (!row.dirty) {
        continue;
      }
      const identity = await this.browserIdentityResolved(node);
      if (identity.urlKey.length === 0) {
        continue;
      }
      const parentFlowpageId = await this.flowpageParentIdForBrowser(node.parentId, root);
      const record = bookmarkUploadRecord({
        id: row.flowpageId,
        url: identity.canonicalUrl,
        title: node.title,
        folderId: parentFlowpageId,
        createdAt: row.createdAt > 0 ? row.createdAt : this.now(),
        updatedAt: row.dirtyAt > 0 ? row.dirtyAt : this.now(),
        rev: row.rev + 1,
        deviceId: this.deviceId
      });
      try {
        const etag = await this.transport.putItem(row.flowpageId, JSON.stringify(record), row.remoteEtag);
        row.url = record.url;
        row.urlKey = identity.urlKey;
        row.platformKey = identity.platformKey;
        row.title = record.title;
        row.folderId = record.folderId;
        row.createdAt = record.createdAt;
        row.updatedAt = record.updatedAt;
        row.rev = record.rev;
        row.remoteEtag = etag;
        row.dirty = false;
        row.dirtyAt = 0;
        await this.ledger.putBookmark(row);
        this.report.uploaded += 1;
      } catch (error) {
        if (isPreconditionFailed(error)) {
          this.report.skipped += 1;
          continue;
        }
        throw error;
      }
    }
  }

  async applyRemoteTombstones(tombstoneSet, root) {
    for (const id of tombstoneSet) {
      if (id === root.record.id) {
        continue;
      }
      const folderRow = await this.ledger.getFolder(id);
      if (folderRow !== undefined) {
        if (folderRow.browserId === root.browserId) {
          continue;
        }
        if (this.flat.byId.has(folderRow.browserId)) {
          const ids = subtreeBrowserIds(this.flat, folderRow.browserId);
          await this.safeRemoveTree(folderRow.browserId);
          for (const browserId of ids) {
            const mappedBookmark = await this.ledger.getBookmarkByBrowserId(browserId);
            if (mappedBookmark !== undefined) {
              await this.ledger.deleteBookmark(mappedBookmark.flowpageId);
            }
            const mappedFolder = await this.ledger.getFolderByBrowserId(browserId);
            if (mappedFolder !== undefined && !mappedFolder.isRoot) {
              await this.ledger.deleteFolder(mappedFolder.flowpageId);
            }
          }
        }
        await this.ledger.deleteFolder(id);
        this.report.deleted += 1;
        continue;
      }
      const bookmarkRow = await this.ledger.getBookmark(id);
      if (bookmarkRow !== undefined) {
        if (this.flat.byId.has(bookmarkRow.browserId)) {
          await this.safeRemoveTree(bookmarkRow.browserId);
        }
        await this.ledger.deleteBookmark(id);
        this.report.deleted += 1;
      }
    }
  }

  async run() {
    this.report = { uploaded: 0, downloaded: 0, deleted: 0, skipped: 0, failed: 0, recovered: 0, message: '' };
    this.claimed = new Set();
    this.browserIdentityCache = new Map();
    this.browserUrlIndex = undefined;
    this.folderAliases = new Map();
    const meta = await this.latestMirrorMeta();
    await this.transport.test();
    await this.transport.ensureBase();

    const rootNode = await this.snapshotTree(meta.browserRootId);
    const remoteItems = await this.transport.listItems();
    const remoteFolderItems = await this.transport.listFolders();
    const remoteTombstones = await this.transport.listTombstones();
    const tombstoneSet = new Set(remoteTombstones);

    const root = await this.ensureRootFolder(meta, rootNode, remoteFolderItems, tombstoneSet);

    // Seed the claim set with everything already mapped, so scans never touch
    // entities the mapping phases own.
    const knownBookmarks = await this.ledger.listBookmarks();
    const knownFolders = await this.ledger.listFolders();
    for (const row of knownBookmarks) {
      this.claimed.add(row.browserId);
    }
    for (const row of knownFolders) {
      this.claimed.add(row.browserId);
    }
    this.claimed.add(root.browserId);

    await this.applyRemoteTombstones(tombstoneSet, root);
    // Browser removals during tombstone reconciliation invalidate the snapshot.
    await this.snapshotTree(meta.browserRootId);
    this.browserUrlIndex = undefined;
    const refreshedFolders = await this.ledger.listFolders();
    this.claimed = new Set();
    for (const row of refreshedFolders) {
      this.claimed.add(row.browserId);
    }
    for (const row of await this.ledger.listBookmarks()) {
      this.claimed.add(row.browserId);
    }
    this.claimed.add(root.browserId);

    const folderRecords = [];
    for (const item of remoteFolderItems) {
      if (tombstoneSet.has(item.name)) {
        continue;
      }
      const loaded = await this.loadFolderRecord(item);
      if (loaded !== undefined) {
        folderRecords.push(loaded);
      }
    }
    // The root folder may have been created this round; keep it out of the
    // generic folder phase.
    await this.syncRemoteFolders(folderRecords, root, tombstoneSet);
    await this.syncRemoteBookmarks(remoteItems, root, tombstoneSet);
    await this.scanBrowserFolders(root);
    await this.scanBrowserBookmarks(root);
    await this.flushDirtyFolders(root);
    await this.flushDirtyBookmarks(root);

    await this.ledger.setMeta('lastSync', { at: this.now(), report: this.report });
    this.report.message = this.describe();
    return this.report;
  }

  describe() {
    let text = `上传 ${this.report.uploaded} · 下载 ${this.report.downloaded} · 删除 ${this.report.deleted}`;
    if (this.report.recovered > 0) {
      text += ` · 修正 ${this.report.recovered}`;
    }
    if (this.report.skipped > 0) {
      text += ` · 跳过 ${this.report.skipped}`;
    }
    if (this.report.failed > 0) {
      text += ` · 失败 ${this.report.failed}`;
    }
    return text;
  }
}
