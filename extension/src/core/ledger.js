// Mirror ledger: the flowpageId <-> browserId mapping plus the last synced
// record fields and remote ETag. This is what lets a round distinguish
// "unchanged", "changed locally" and "changed remotely" without rescanning
// both sides in full (design D4).

function clone(value) {
  return structuredClone(value);
}

export class Ledger {
  constructor(db) {
    this.db = db;
  }

  write(storeName, value) {
    return new Promise((resolve, reject) => {
      const tx = this.db.transaction([storeName], 'readwrite');
      tx.objectStore(storeName).put(clone(value));
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.onabort = () => reject(tx.error);
    });
  }

  remove(storeName, key) {
    return new Promise((resolve, reject) => {
      const tx = this.db.transaction([storeName], 'readwrite');
      tx.objectStore(storeName).delete(key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.onabort = () => reject(tx.error);
    });
  }

  read(storeName, key) {
    const tx = this.db.transaction([storeName], 'readonly');
    return new Promise((resolve, reject) => {
      const request = tx.objectStore(storeName).get(key);
      request.onsuccess = () => resolve(request.result === undefined ? undefined : clone(request.result));
      request.onerror = () => reject(request.error);
    });
  }

  readAll(storeName) {
    const tx = this.db.transaction([storeName], 'readonly');
    return new Promise((resolve, reject) => {
      const request = tx.objectStore(storeName).getAll();
      request.onsuccess = () => resolve(clone(request.result));
      request.onerror = () => reject(request.error);
    });
  }

  readIndex(storeName, indexName, query) {
    const tx = this.db.transaction([storeName], 'readonly');
    return new Promise((resolve, reject) => {
      const request = tx.objectStore(storeName).index(indexName).getAll(query);
      request.onsuccess = () => resolve(clone(request.result));
      request.onerror = () => reject(request.error);
    });
  }

  async getMeta(key) {
    const row = await this.read('meta', key);
    return row === undefined ? undefined : row.value;
  }

  async setMeta(key, value) {
    await this.write('meta', { key, value: clone(value) });
  }

  async deleteMeta(key) {
    await this.remove('meta', key);
  }

  putBookmark(row) {
    return this.write('bookmarks', row);
  }

  getBookmark(flowpageId) {
    return this.read('bookmarks', flowpageId);
  }

  async getBookmarkByBrowserId(browserId) {
    const rows = await this.readIndex('bookmarks', 'byBrowserId', browserId);
    return rows.length > 0 ? rows[0] : undefined;
  }

  async getBookmarkByUrlKey(urlKey) {
    if (urlKey.length === 0) {
      return undefined;
    }
    const rows = await this.readIndex('bookmarks', 'byUrlKey', urlKey);
    return rows.length > 0 ? rows[0] : undefined;
  }

  getBookmarksByPlatformKey(platformKey) {
    if (platformKey.length === 0) {
      return Promise.resolve([]);
    }
    return this.readIndex('bookmarks', 'byPlatformKey', platformKey);
  }

  listBookmarks() {
    return this.readAll('bookmarks');
  }

  deleteBookmark(flowpageId) {
    return this.remove('bookmarks', flowpageId);
  }

  findBookmarksByEtag(etag) {
    return this.readIndex('bookmarks', 'byEtag', etag);
  }

  async findBookmarksUpdatedAfter(updatedAt) {
    const range = globalThis.IDBKeyRange !== undefined
      ? globalThis.IDBKeyRange.lowerBound(updatedAt, true)
      : null;
    if (range === null) {
      const rows = await this.listBookmarks();
      return rows.filter((row) => row.updatedAt > updatedAt);
    }
    return this.readIndex('bookmarks', 'byUpdatedAt', range);
  }

  putFolder(row) {
    return this.write('folders', row);
  }

  getFolder(flowpageId) {
    return this.read('folders', flowpageId);
  }

  async getFolderByBrowserId(browserId) {
    const rows = await this.readIndex('folders', 'byBrowserId', browserId);
    return rows.length > 0 ? rows[0] : undefined;
  }

  listFolders() {
    return this.readAll('folders');
  }

  deleteFolder(flowpageId) {
    return this.remove('folders', flowpageId);
  }

  findFoldersByEtag(etag) {
    return this.readIndex('folders', 'byEtag', etag);
  }

  putBackup(backup) {
    return this.write('backups', backup);
  }

  getBackup(id) {
    return this.read('backups', id);
  }

  async getLatestBackup() {
    const rows = await this.readAll('backups');
    if (rows.length === 0) {
      return undefined;
    }
    rows.sort((a, b) => b.createdAt - a.createdAt);
    return rows[0];
  }

  deleteBackup(id) {
    return this.remove('backups', id);
  }

  // Rollback: forget every mapping so the next round re-claims the restored
  // browser tree instead of reading it as a mass browser-side deletion (D3).
  async clearMirrorState() {
    await this.clearStore('bookmarks');
    await this.clearStore('folders');
  }

  clearStore(storeName) {
    return new Promise((resolve, reject) => {
      const tx = this.db.transaction([storeName], 'readwrite');
      tx.objectStore(storeName).clear();
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
      tx.onabort = () => reject(tx.error);
    });
  }
}
