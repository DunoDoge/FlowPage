import { openDatabase } from './src/core/idb.js';
import { Ledger } from './src/core/ledger.js';
import { ensureDeviceId } from './src/core/device.js';
import {
  CONFIG_KEY,
  MIRROR_KEY,
  DEFAULT_CONFIG,
  publicConfig,
  sanitizeConfig,
  validateConfig,
  validateConnection
} from './src/core/config.js';
import { beginTakeover, rollbackMirror } from './src/core/lifecycle.js';
import { WebDavClient } from './src/core/webdav.js';
import { SyncEngine } from './src/core/sync.js';
import { chromeTree } from './src/chrome/tree.js';
import { analyzeBookmarkTree, classifyMirrorRoot } from './src/core/roots.js';

const ALARM_PERIODIC = 'flowpage-periodic';
const ALARM_SOON = 'flowpage-sync-soon';
const SOON_DELAY_MS = 60000;

let dbPromise;
let syncRunning = false;
// 'sync' | 'takeover' | 'rollback' while a background job owns the ledger.
// Message handlers return immediately and the options page polls status.
let activeJob = '';

function getLedger() {
  if (dbPromise === undefined) {
    dbPromise = openDatabase().then((db) => new Ledger(db));
  }
  return dbPromise;
}

function setBadge(text) {
  if (chrome.action && chrome.action.setBadgeText) {
    chrome.action.setBadgeText({ text });
  }
}

async function currentConfig() {
  const ledger = await getLedger();
  return sanitizeConfig(await ledger.getMeta(CONFIG_KEY));
}

// The options page never sends back a stored password; an omitted password
// means "keep the saved credential".
async function mergeConfig(raw) {
  const ledger = await getLedger();
  const previous = sanitizeConfig(await ledger.getMeta(CONFIG_KEY));
  const source = raw === null || raw === undefined ? {} : raw;
  return sanitizeConfig({
    ...source,
    password: typeof source.password === 'string' ? source.password : previous.password
  });
}

async function schedulePeriodic(config) {
  if (chrome.alarms === undefined) {
    return;
  }
  await chrome.alarms.clear(ALARM_PERIODIC);
  if (config.enabled && config.mirrorRootId.length > 0) {
    chrome.alarms.create(ALARM_PERIODIC, { periodInMinutes: config.periodMinutes });
  }
}

function scheduleSoon() {
  if (chrome.alarms === undefined) {
    return;
  }
  chrome.alarms.create(ALARM_SOON, { when: Date.now() + SOON_DELAY_MS });
}

async function markJobStarted(kind) {
  const ledger = await getLedger();
  await ledger.setMeta('jobState', { kind, at: Date.now() });
}

async function clearJobState() {
  const ledger = await getLedger();
  await ledger.deleteMeta('jobState');
}

async function setLastError(error) {
  const ledger = await getLedger();
  await ledger.setMeta('lastError', {
    at: Date.now(),
    message: error instanceof Error ? error.message : String(error)
  });
}

async function performSync() {
  const ledger = await getLedger();
  if ((await ledger.getMeta('paused')) === true) {
    return { ok: false, error: 'PAUSED' };
  }
  const config = await currentConfig();
  const problem = validateConfig(config);
  if (problem.length > 0) {
    return { ok: false, error: problem };
  }
  if ((await ledger.getMeta(MIRROR_KEY)) === undefined) {
    return { ok: false, error: 'NO_MIRROR_ROOT' };
  }
  try {
    const deviceId = await ensureDeviceId(ledger);
    const transport = new WebDavClient({
      baseUrl: config.baseUrl,
      user: config.user,
      password: config.password
    });
    const engine = new SyncEngine({ ledger, transport, tree: chromeTree, deviceId });
    const report = await engine.run();
    await ledger.deleteMeta('lastError');
    setBadge('');
    return { ok: true, report };
  } catch (error) {
    await setLastError(error);
    setBadge('!');
    return { ok: false, error: error instanceof Error ? error.message : String(error) };
  }
}

function startSyncJob() {
  if (syncRunning || activeJob !== '') {
    return false;
  }
  syncRunning = true;
  activeJob = 'sync';
  (async () => {
    await markJobStarted('sync');
    await performSync();
  })()
    .catch(async (error) => {
      await setLastError(error);
      setBadge('!');
    })
    .finally(async () => {
      await clearJobState();
      syncRunning = false;
      activeJob = '';
    });
  return true;
}

function startTakeoverJob(config) {
  if (syncRunning || activeJob !== '') {
    return false;
  }
  syncRunning = true;
  activeJob = 'takeover';
  (async () => {
    await markJobStarted('takeover');
    await takeover(config);
    await performSync();
  })()
    .catch(async (error) => {
      await setLastError(error);
      setBadge('!');
    })
    .finally(async () => {
      await clearJobState();
      syncRunning = false;
      activeJob = '';
    });
  return true;
}

function startRollbackJob() {
  if (syncRunning || activeJob !== '') {
    return false;
  }
  syncRunning = true;
  activeJob = 'rollback';
  (async () => {
    await markJobStarted('rollback');
    await rollback();
  })()
    .catch(async (error) => {
      await setLastError(error);
      setBadge('!');
    })
    .finally(async () => {
      await clearJobState();
      syncRunning = false;
      activeJob = '';
    });
  return true;
}

async function takeover(config) {
  const ledger = await getLedger();
  await beginTakeover({ ledger, tree: chromeTree, config });
  await schedulePeriodic(config);
}

async function rollback() {
  const ledger = await getLedger();
  const result = await rollbackMirror({ ledger, tree: chromeTree });
  await ledger.deleteMeta('lastError');
  setBadge('');
  return result;
}

async function status() {
  const ledger = await getLedger();
  const config = await currentConfig();
  const mirror = await ledger.getMeta(MIRROR_KEY);
  const lastSync = await ledger.getMeta('lastSync');
  const lastError = await ledger.getMeta('lastError');
  const backup = await ledger.getLatestBackup();
  const jobState = await ledger.getMeta('jobState');
  const bookmarks = await ledger.listBookmarks();
  const folders = await ledger.listFolders();
  let rootValid = null;
  if (mirror !== undefined && typeof mirror.browserRootId === 'string') {
    const node = await chromeTree.getNode(mirror.browserRootId);
    rootValid = node !== undefined && node !== null && typeof node.url !== 'string';
  }
  return {
    ok: true,
    syncing: syncRunning || activeJob !== '',
    job: activeJob,
    // A job that never cleared its marker was terminated with the worker.
    interrupted: activeJob === '' && jobState !== undefined,
    config: publicConfig(config),
    mirror: mirror === undefined ? null : mirror,
    rootValid,
    lastSync: lastSync === undefined ? null : lastSync,
    lastError: lastError === undefined ? null : lastError,
    backup: backup === undefined ? null : { createdAt: backup.createdAt, rootId: backup.rootId },
    counts: { bookmarks: bookmarks.length, folders: folders.length }
  };
}

async function testConnection(raw) {
  const config = await mergeConfig(raw);
  const problem = validateConnection(config);
  if (problem.length > 0) {
    return { ok: false, error: problem };
  }
  try {
    const transport = new WebDavClient({
      baseUrl: config.baseUrl,
      user: config.user,
      password: config.password,
      timeoutMs: 10000
    });
    await transport.test();
    // A successful connection disproves a stale network error from an earlier
    // round; clear it so the status card does not keep crying wolf.
    const ledger = await getLedger();
    const lastError = await ledger.getMeta('lastError');
    if (lastError !== undefined && typeof lastError.message === 'string' &&
      (lastError.message.indexOf('NET_ERROR') === 0 || lastError.message.indexOf('TIMEOUT') === 0)) {
      await ledger.deleteMeta('lastError');
    }
    return { ok: true };
  } catch (error) {
    return { ok: false, error: error instanceof Error ? error.message : String(error) };
  }
}

async function saveConfig(raw) {
  const ledger = await getLedger();
  const merged = await mergeConfig(raw);
  const problem = validateConfig(merged);
  if (problem.length > 0) {
    return { ok: false, error: problem };
  }
  const existingMirror = await ledger.getMeta(MIRROR_KEY);
  const analysis = analyzeBookmarkTree(await chromeTree.getTree());
  const nextKind = classifyMirrorRoot(merged.mirrorRootId, analysis);
  const existingKind = existingMirror !== undefined && typeof existingMirror.rootKind === 'string'
    ? existingMirror.rootKind
    : '';
  // A root-kind change means the previous mirror was created with the old
  // hardcoded '1'/'2' assumption; re-take over so the kind/backup are correct.
  const rootChanged = existingMirror === undefined ||
    existingMirror.browserRootId !== merged.mirrorRootId ||
    existingKind !== nextKind;
  if (syncRunning || activeJob !== '') {
    return { ok: false, error: 'BUSY' };
  }
  // Cheap pre-validation so a missing root is reported immediately; the job
  // itself re-validates before writing the backup.
  let rootNode;
  try {
    rootNode = await chromeTree.getSubtree(merged.mirrorRootId);
  } catch (error) {
    return { ok: false, error: 'MIRROR_ROOT_INVALID' };
  }
  if (rootNode === undefined || rootNode === null ||
    rootNode.id !== merged.mirrorRootId || typeof rootNode.url === 'string') {
    return { ok: false, error: 'MIRROR_ROOT_INVALID' };
  }
  let queued;
  if (rootChanged) {
    // First save (or a different mirror root) always backs the subtree up
    // before any flowpage write.
    queued = startTakeoverJob(merged);
  } else {
    await ledger.setMeta(CONFIG_KEY, merged);
    await schedulePeriodic(merged);
    queued = startSyncJob();
  }
  return { ...(await status()), queued };
}

async function markDirty(kind, browserId, at) {
  const ledger = await getLedger();
  if (kind === 'folder') {
    const row = await ledger.getFolderByBrowserId(browserId);
    if (row !== undefined) {
      row.dirty = true;
      row.dirtyAt = at;
      await ledger.putFolder(row);
    }
    return;
  }
  const row = await ledger.getBookmarkByBrowserId(browserId);
  if (row !== undefined) {
    row.dirty = true;
    row.dirtyAt = at;
    await ledger.putBookmark(row);
  }
}

async function bookmarkKind(browserId) {
  const nodes = await chrome.bookmarks.get(browserId);
  if (nodes.length === 0) {
    return 'bookmark';
  }
  return typeof nodes[0].url === 'string' ? 'bookmark' : 'folder';
}

function registerBookmarkListeners() {
  if (chrome.bookmarks === undefined) {
    return;
  }
  chrome.bookmarks.onCreated.addListener(() => {
    scheduleSoon();
  });
  chrome.bookmarks.onChanged.addListener((id) => {
    bookmarkKind(id)
      .then((kind) => markDirty(kind, id, Date.now()))
      .catch(() => undefined);
    scheduleSoon();
  });
  chrome.bookmarks.onMoved.addListener((id) => {
    bookmarkKind(id)
      .then((kind) => markDirty(kind, id, Date.now()))
      .catch(() => undefined);
    scheduleSoon();
  });
  chrome.bookmarks.onRemoved.addListener((id) => {
    markDirty('bookmark', id, Date.now()).catch(() => undefined);
    markDirty('folder', id, Date.now()).catch(() => undefined);
    scheduleSoon();
  });
}

function registerAlarms() {
  if (chrome.alarms === undefined) {
    return;
  }
  chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === ALARM_PERIODIC || alarm.name === ALARM_SOON) {
      if (alarm.name === ALARM_SOON) {
        chrome.alarms.clear(ALARM_SOON);
      }
      startSyncJob();
    }
  });
}

async function handleMessage(message) {
  const type = message === null || message === undefined ? '' : message.type;
  if (type === 'status') {
    return status();
  }
  if (type === 'test-connection') {
    return testConnection(message.config);
  }
  if (type === 'save-config') {
    return saveConfig(message.config);
  }
  if (type === 'sync-now') {
    const started = startSyncJob();
    return { ...(await status()), queued: started };
  }
  if (type === 'rollback') {
    const started = startRollbackJob();
    return { ...(await status()), queued: started };
  }
  if (type === 'clear-backup') {
    const ledger = await getLedger();
    const backup = await ledger.getLatestBackup();
    if (backup !== undefined) {
      await ledger.deleteBackup(backup.id);
    }
    return status();
  }
  return { ok: false, error: 'UNKNOWN_MESSAGE' };
}

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  handleMessage(message)
    .then((result) => sendResponse(result))
    .catch((error) => sendResponse({ ok: false, error: error instanceof Error ? error.message : String(error) }));
  return true;
});

chrome.runtime.onInstalled.addListener(async () => {
  const ledger = await getLedger();
  await ensureDeviceId(ledger);
  if ((await ledger.getMeta(CONFIG_KEY)) === undefined) {
    await ledger.setMeta(CONFIG_KEY, DEFAULT_CONFIG);
  }
  await schedulePeriodic(await currentConfig());
});

chrome.runtime.onStartup.addListener(async () => {
  await ensureDeviceId(await getLedger());
  await schedulePeriodic(await currentConfig());
});

if (chrome.action && chrome.action.onClicked) {
  chrome.action.onClicked.addListener(() => {
    chrome.runtime.openOptionsPage();
  });
}

registerBookmarkListeners();
registerAlarms();
