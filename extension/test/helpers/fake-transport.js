// In-memory FlowPage/v1 transport with conditional PUT semantics.

export class MemoryTransport {
  constructor() {
    this.items = new Map();
    this.folders = new Map();
    this.tombstones = new Set();
    this.calls = [];
    this.seq = 0;
    this.failNextPut = false;
  }

  etag() {
    this.seq += 1;
    return `"e${this.seq}"`;
  }

  async test() {
    this.calls.push('test');
    return 207;
  }

  async ensureBase() {
    this.calls.push('ensureBase');
  }

  async listItems() {
    const result = [];
    for (const [name, file] of this.items) {
      result.push({ name, etag: file.etag });
    }
    return result;
  }

  async listFolders() {
    const result = [];
    for (const [name, file] of this.folders) {
      result.push({ name, etag: file.etag });
    }
    return result;
  }

  async listTombstones() {
    return Array.from(this.tombstones);
  }

  async getItem(name) {
    this.calls.push(`getItem:${name}`);
    const file = this.items.get(name);
    return file === undefined
      ? { status: 404, body: '', etag: '' }
      : { status: 200, body: file.body, etag: file.etag };
  }

  async getFolder(name) {
    this.calls.push(`getFolder:${name}`);
    const file = this.folders.get(name);
    return file === undefined
      ? { status: 404, body: '', etag: '' }
      : { status: 200, body: file.body, etag: file.etag };
  }

  async putItem(name, json, etag) {
    if (this.failNextPut) {
      this.failNextPut = false;
      throw new Error('PUT_412');
    }
    const existing = this.items.get(name);
    if (etag.length > 0 && (existing === undefined || existing.etag !== etag)) {
      throw new Error('PUT_412');
    }
    const next = this.etag();
    this.items.set(name, { body: json, etag: next });
    this.calls.push(`putItem:${name}`);
    return next;
  }

  async putFolder(name, json, etag) {
    if (this.failNextPut) {
      this.failNextPut = false;
      throw new Error('PUT_412');
    }
    const existing = this.folders.get(name);
    if (etag.length > 0 && (existing === undefined || existing.etag !== etag)) {
      throw new Error('PUT_412');
    }
    const next = this.etag();
    this.folders.set(name, { body: json, etag: next });
    this.calls.push(`putFolder:${name}`);
    return next;
  }

  async removeItem(name) {
    this.items.delete(name);
    this.calls.push(`removeItem:${name}`);
  }

  async removeFolder(name) {
    this.folders.delete(name);
    this.calls.push(`removeFolder:${name}`);
  }

  async putTombstone(id) {
    this.tombstones.add(id);
    this.calls.push(`putTombstone:${id}`);
  }

  // Test helpers.
  seedBookmark(record) {
    const id = record.id;
    this.items.set(id, { body: JSON.stringify(record), etag: this.etag() });
    return id;
  }

  seedFolder(record) {
    const id = record.id;
    this.folders.set(id, { body: JSON.stringify(record), etag: this.etag() });
    return id;
  }

  itemBody(id) {
    const file = this.items.get(id);
    return file === undefined ? undefined : JSON.parse(file.body);
  }

  folderBody(id) {
    const file = this.folders.get(id);
    return file === undefined ? undefined : JSON.parse(file.body);
  }
}
