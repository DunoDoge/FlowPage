// In-memory IndexedDB lookalike: only the surface the ledger uses (object
// stores with keyPath, single-key indexes, getAll queries, transactions).

function compareKeys(a, b) {
  if (typeof a === 'number' && typeof b === 'number') {
    return a - b;
  }
  const left = String(a);
  const right = String(b);
  if (left < right) {
    return -1;
  }
  return left > right ? 1 : 0;
}

class FakeKeyRange {
  constructor(lower, upper, lowerOpen, upperOpen) {
    this.lower = lower;
    this.upper = upper;
    this.lowerOpen = lowerOpen;
    this.upperOpen = upperOpen;
  }

  static only(value) {
    return new FakeKeyRange(value, value, false, false);
  }

  static lowerBound(value, open) {
    return new FakeKeyRange(value, undefined, open === true, false);
  }

  static upperBound(value, open) {
    return new FakeKeyRange(undefined, value, false, open === true);
  }

  static bound(lower, upper, lowerOpen, upperOpen) {
    return new FakeKeyRange(lower, upper, lowerOpen === true, upperOpen === true);
  }

  matches(value) {
    if (this.lower !== undefined) {
      const order = compareKeys(value, this.lower);
      if (order < 0 || (order === 0 && this.lowerOpen)) {
        return false;
      }
    }
    if (this.upper !== undefined) {
      const order = compareKeys(value, this.upper);
      if (order > 0 || (order === 0 && this.upperOpen)) {
        return false;
      }
    }
    return true;
  }
}

class FakeRequest {
  constructor() {
    this.result = undefined;
    this.error = null;
    this.onsuccess = null;
    this.onerror = null;
  }

  succeed(result) {
    this.result = result;
    if (this.onsuccess) {
      this.onsuccess();
    }
  }

  fail(error) {
    this.error = error;
    if (this.onerror) {
      this.onerror();
    }
  }
}

class FakeIndex {
  constructor(store, keyPath) {
    this.store = store;
    this.keyPath = keyPath;
  }

  getAll(query) {
    const request = new FakeRequest();
    queueMicrotask(() => {
      const values = Array.from(this.store.data.values());
      let filtered = values;
      if (query instanceof FakeKeyRange) {
        filtered = values.filter((value) => query.matches(value[this.keyPath]));
      } else if (query !== undefined) {
        filtered = values.filter((value) => value[this.keyPath] === query);
      }
      filtered.sort((a, b) => compareKeys(a[this.keyPath], b[this.keyPath]));
      request.succeed(filtered);
    });
    return request;
  }
}

class FakeStore {
  constructor(name, options) {
    this.name = name;
    this.keyPath = options.keyPath;
    this.data = new Map();
    this.indexes = new Map();
  }

  createIndex(name, keyPath) {
    this.indexes.set(name, new FakeIndex(this, keyPath));
  }

  index(name) {
    return this.indexes.get(name);
  }

  put(value) {
    const request = new FakeRequest();
    const key = value[this.keyPath];
    queueMicrotask(() => {
      this.data.set(key, structuredClone(value));
      request.succeed(key);
    });
    return request;
  }

  get(key) {
    const request = new FakeRequest();
    queueMicrotask(() => request.succeed(this.data.get(key)));
    return request;
  }

  getAll() {
    const request = new FakeRequest();
    queueMicrotask(() => request.succeed(Array.from(this.data.values()).map((value) => structuredClone(value))));
    return request;
  }

  delete(key) {
    const request = new FakeRequest();
    queueMicrotask(() => {
      this.data.delete(key);
      request.succeed(undefined);
    });
    return request;
  }

  clear() {
    const request = new FakeRequest();
    queueMicrotask(() => {
      this.data.clear();
      request.succeed(undefined);
    });
    return request;
  }
}

class FakeTransaction {
  constructor(db, storeNames) {
    this.db = db;
    this.storeNames = storeNames;
    this.oncomplete = null;
    this.onerror = null;
    this.onabort = null;
    this.pending = 0;
    queueMicrotask(() => {
      if (this.pending === 0 && this.oncomplete) {
        this.oncomplete();
      }
    });
  }

  objectStore(name) {
    const store = this.db.stores.get(name);
    const tx = this;
    return {
      put: (value) => tx.wrap(store.put(value)),
      get: (key) => tx.wrap(store.get(key)),
      getAll: () => tx.wrap(store.getAll()),
      delete: (key) => tx.wrap(store.delete(key)),
      clear: () => tx.wrap(store.clear()),
      index: (indexName) => ({
        getAll: (query) => tx.wrap(store.index(indexName).getAll(query))
      })
    };
  }

  wrap(request) {
    this.pending += 1;
    const originalSuccess = request.onsuccess;
    request.onsuccess = () => {
      if (originalSuccess) {
        originalSuccess();
      }
      this.pending -= 1;
      if (this.pending === 0) {
        queueMicrotask(() => {
          if (this.pending === 0 && this.oncomplete) {
            this.oncomplete();
          }
        });
      }
    };
    request.onerror = () => {
      if (this.onerror) {
        this.onerror();
      }
    };
    return request;
  }
}

class FakeDatabase {
  constructor() {
    this.stores = new Map();
  }

  createObjectStore(name, options) {
    const store = new FakeStore(name, options);
    this.stores.set(name, store);
    return store;
  }

  transaction(storeNames) {
    return new FakeTransaction(this, storeNames);
  }
}

class FakeOpenRequest extends FakeRequest {
  constructor(factory, name) {
    super();
    this.factory = factory;
    this.name = name;
  }
}

export const fakeIndexedDB = {
  open(name) {
    const request = new FakeOpenRequest(this, name);
    queueMicrotask(() => {
      let db = this.databases.get(name);
      if (db === undefined) {
        db = new FakeDatabase();
        this.databases.set(name, db);
        request.result = db;
        if (request.onupgradeneeded) {
          request.onupgradeneeded();
        }
      }
      request.result = db;
      request.succeed(db);
    });
    return request;
  },
  databases: new Map()
};

export function installFakeIndexedDB() {
  if (globalThis.IDBKeyRange === undefined) {
    globalThis.IDBKeyRange = FakeKeyRange;
  }
  return fakeIndexedDB;
}
