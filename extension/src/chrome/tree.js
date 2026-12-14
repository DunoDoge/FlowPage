// Thin adapter over chrome.bookmarks. SyncEngine only knows this interface, so
// unit tests can swap in an in-memory tree.

function createArgs(args) {
  const result = { parentId: args.parentId, title: args.title };
  if (typeof args.index === 'number' && args.index >= 0) {
    result.index = args.index;
  }
  return result;
}

export const chromeTree = {
  getTree() {
    return chrome.bookmarks.getTree();
  },

  async getNode(id) {
    try {
      const nodes = await chrome.bookmarks.get(id);
      if (nodes.length > 0) {
        return nodes[0];
      }
    } catch (error) {
      // The synthetic root ('0') may be rejected by get() on some variants;
      // fall through to getSubTree().
    }
    try {
      const nodes = await chrome.bookmarks.getSubTree(id);
      return nodes.length > 0 ? nodes[0] : undefined;
    } catch (error) {
      return undefined;
    }
  },

  async getSubtree(id) {
    const nodes = await chrome.bookmarks.getSubTree(id);
    return nodes.length > 0 ? nodes[0] : undefined;
  },

  async getChildren(id) {
    return chrome.bookmarks.getChildren(id);
  },

  createFolder(parentId, title, index) {
    const args = createArgs({ parentId, title, index });
    return chrome.bookmarks.create(args);
  },

  createBookmark(parentId, title, url, index) {
    const args = createArgs({ parentId, title, index });
    args.url = url;
    return chrome.bookmarks.create(args);
  },

  update(id, changes) {
    return chrome.bookmarks.update(id, changes);
  },

  move(id, parentId, index) {
    const args = { parentId };
    if (typeof index === 'number' && index >= 0) {
      args.index = index;
    }
    return chrome.bookmarks.move(id, args);
  },

  removeTree(id) {
    return chrome.bookmarks.removeTree(id);
  }
};
