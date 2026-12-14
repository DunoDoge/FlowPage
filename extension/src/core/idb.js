// Minimal promise wrapper over IndexedDB. The ledger needs indexed lookups by
// browserId / urlKey / etag / updatedAt; chrome.storage.local has no indexes
// and would turn every diff into a full-table scan (design D4).

export const DB_NAME = 'flowpage-extension';
export const DB_VERSION = 1;

export function requestAsPromise(request) {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

export function openDatabase(factory = globalThis.indexedDB, name = DB_NAME) {
  return new Promise((resolve, reject) => {
    const request = factory.open(name, DB_VERSION);
    request.onupgradeneeded = () => {
      const db = request.result;
      db.createObjectStore('meta', { keyPath: 'key' });
      const bookmarks = db.createObjectStore('bookmarks', { keyPath: 'flowpageId' });
      bookmarks.createIndex('byBrowserId', 'browserId', { unique: true });
      bookmarks.createIndex('byUrlKey', 'urlKey', { unique: false });
      bookmarks.createIndex('byPlatformKey', 'platformKey', { unique: false });
      bookmarks.createIndex('byUpdatedAt', 'updatedAt', { unique: false });
      bookmarks.createIndex('byEtag', 'remoteEtag', { unique: false });
      const folders = db.createObjectStore('folders', { keyPath: 'flowpageId' });
      folders.createIndex('byBrowserId', 'browserId', { unique: true });
      folders.createIndex('byUpdatedAt', 'updatedAt', { unique: false });
      folders.createIndex('byEtag', 'remoteEtag', { unique: false });
      db.createObjectStore('backups', { keyPath: 'id' });
    };
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}
