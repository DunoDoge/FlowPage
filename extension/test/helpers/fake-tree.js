// In-memory bookmark tree implementing the adapter surface SyncEngine uses.

let seq = 0;

export class FakeTree {
  constructor() {
    this.nodes = new Map();
    this.nodes.set('0', { id: '0', parentId: null, title: '', url: undefined, dateAdded: 0, children: [] });
    this.nodes.set('1', { id: '1', parentId: '0', title: '书签栏', url: undefined, dateAdded: 0, children: [] });
    this.nodes.set('2', { id: '2', parentId: '0', title: '其他书签', url: undefined, dateAdded: 0, children: [] });
    this.nodes.get('0').children.push('1', '2');
    this.calls = [];
  }

  node(id) {
    const node = this.nodes.get(id);
    if (node === undefined) {
      throw new Error(`NO_NODE:${id}`);
    }
    return node;
  }

  snapshotNode(id) {
    const node = this.node(id);
    const copy = {
      id: node.id,
      parentId: node.parentId,
      title: node.title,
      dateAdded: node.dateAdded,
      children: node.children.map((childId) => this.snapshotNode(childId))
    };
    if (typeof node.url === 'string') {
      copy.url = node.url;
    }
    return copy;
  }

  async getTree() {
    this.calls.push('getTree');
    return [this.snapshotNode('0')];
  }

  async getNode(id) {
    this.calls.push(`getNode:${id}`);
    return this.nodes.has(id) ? this.snapshotNode(id) : undefined;
  }

  async getSubtree(id) {
    this.calls.push(`getSubtree:${id}`);
    if (!this.nodes.has(id)) {
      throw new Error(`NO_NODE:${id}`);
    }
    return this.snapshotNode(id);
  }

  async getChildren(id) {
    this.calls.push(`getChildren:${id}`);
    return this.node(id).children.map((childId) => {
      const node = this.node(childId);
      return {
        id: node.id,
        parentId: node.parentId,
        title: node.title,
        url: node.url,
        dateAdded: node.dateAdded
      };
    });
  }

  async createFolder(parentId, title, index) {
    this.calls.push(`createFolder:${parentId}:${title}`);
    const node = this.create(parentId, title, undefined, index);
    return this.snapshotNode(node.id);
  }

  async createBookmark(parentId, title, url, index) {
    this.calls.push(`createBookmark:${parentId}:${url}`);
    const node = this.create(parentId, title, url, index);
    return this.snapshotNode(node.id);
  }

  create(parentId, title, url, index) {
    if (!this.nodes.has(parentId)) {
      throw new Error("Can't find parent bookmark.");
    }
    const parent = this.node(parentId);
    if (typeof index === 'number' && index > parent.children.length) {
      throw new Error('Index out of bounds.');
    }
    seq += 1;
    const id = `n${seq}`;
    const node = {
      id,
      parentId,
      title,
      url,
      dateAdded: 1700000000000 + seq,
      children: []
    };
    this.nodes.set(id, node);
    if (typeof index === 'number' && index >= 0 && index < parent.children.length) {
      parent.children.splice(index, 0, id);
    } else {
      parent.children.push(id);
    }
    return node;
  }

  async update(id, changes) {
    this.calls.push(`update:${id}`);
    const node = this.node(id);
    if (typeof changes.title === 'string') {
      node.title = changes.title;
    }
    if (typeof changes.url === 'string') {
      node.url = changes.url;
    }
    return this.snapshotNode(id);
  }

  async move(id, parentId, index) {
    this.calls.push(`move:${id}:${parentId}`);
    if (!this.nodes.has(parentId)) {
      throw new Error("Can't find parent bookmark.");
    }
    const node = this.node(id);
    const oldParent = this.node(node.parentId);
    oldParent.children = oldParent.children.filter((childId) => childId !== id);
    const parent = this.node(parentId);
    if (typeof index === 'number' && index > parent.children.length) {
      throw new Error('Index out of bounds.');
    }
    node.parentId = parentId;
    if (typeof index === 'number' && index >= 0 && index < parent.children.length) {
      parent.children.splice(index, 0, id);
    } else {
      parent.children.push(id);
    }
  }

  async removeTree(id) {
    this.calls.push(`removeTree:${id}`);
    const node = this.node(id);
    for (const childId of node.children.slice()) {
      await this.removeTree(childId);
    }
    const parent = this.nodes.get(node.parentId);
    if (parent !== undefined) {
      parent.children = parent.children.filter((childId) => childId !== id);
    }
    this.nodes.delete(id);
  }

  // Test helpers.
  addFolder(parentId, title, index) {
    return this.create(parentId, title, undefined, index);
  }

  addBookmark(parentId, title, url, index) {
    return this.create(parentId, title, url, index);
  }

  folderIdByTitle(parentId, title) {
    for (const childId of this.node(parentId).children) {
      const node = this.node(childId);
      if (node.url === undefined && node.title === title) {
        return childId;
      }
    }
    return undefined;
  }

  bookmarkIdByUrl(parentId, url) {
    for (const childId of this.node(parentId).children) {
      const node = this.node(childId);
      if (node.url === url) {
        return childId;
      }
    }
    return undefined;
  }
}
