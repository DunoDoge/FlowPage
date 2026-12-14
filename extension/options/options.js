import { collectRootOptions } from '../src/core/roots.js';

const baseUrl = document.getElementById('baseUrl');
const user = document.getElementById('user');
const password = document.getElementById('password');
const customRoot = document.getElementById('customRoot');
const testButton = document.getElementById('test');
const testResult = document.getElementById('testResult');
const permissionWarning = document.getElementById('permissionWarning');
const grantButton = document.getElementById('grant');
const rootToolbar = document.getElementById('rootToolbar');
const rootUnfiled = document.getElementById('rootUnfiled');
const rootCustom = document.getElementById('rootCustom');
const toolbarMeta = document.getElementById('toolbarMeta');
const unfiledMeta = document.getElementById('unfiledMeta');
const rootWarning = document.getElementById('rootWarning');
const countBookmarks = document.getElementById('countBookmarks');
const countFolders = document.getElementById('countFolders');
const lastSyncText = document.getElementById('lastSync');
const syncMessage = document.getElementById('syncMessage');
const errorBox = document.getElementById('errorBox');
const backupText = document.getElementById('backupText');
const stateBadge = document.getElementById('stateBadge');
const connectionDot = document.getElementById('connectionDot');
const diagnostics = document.getElementById('diagnostics');
const diagnoseResult = document.getElementById('diagnoseResult');

let roots = { analysis: null, defaults: [], custom: [] };
let stateCache = null;
let busy = false;
let currentOrigin = '';

async function send(message) {
  try {
    return await chrome.runtime.sendMessage(message);
  } catch (error) {
    // MV3 can tear down the worker between a long job and its reply; the
    // caller decides whether to poll for the resulting state.
    return {
      ok: false,
      channelClosed: true,
      error: error instanceof Error ? error.message : String(error)
    };
  }
}

let statusPollTimer = null;
let pollReloadRoots = false;
let pollFailures = 0;

function stopStatusPolling() {
  if (statusPollTimer !== null) {
    clearInterval(statusPollTimer);
    statusPollTimer = null;
  }
  pollReloadRoots = false;
  pollFailures = 0;
}

function startStatusPolling(reloadRoots) {
  pollReloadRoots = pollReloadRoots || reloadRoots === true;
  if (statusPollTimer !== null) {
    return;
  }
  statusPollTimer = setInterval(async () => {
    const state = await send({ type: 'status' });
    if (state && state.ok === true) {
      pollFailures = 0;
      stateCache = state;
      renderStatus(state);
      if (state.syncing !== true && !state.job) {
        const reload = pollReloadRoots;
        stopStatusPolling();
        if (reload) {
          const currentId = state.mirror !== null && state.mirror !== undefined
            ? state.mirror.browserRootId
            : '';
          await loadRoots(typeof currentId === 'string' ? currentId : '');
        }
      }
    } else {
      pollFailures += 1;
      if (pollFailures >= 5) {
        stopStatusPolling();
        showError('无法获取后台同步状态，请刷新页面后重试。');
      }
    }
  }, 2000);
}

function friendlyError(raw) {
  const text = String(raw === undefined || raw === null ? '' : raw);
  if (text.indexOf('MIRROR_ROOT_INVALID') >= 0 || text.indexOf('MIRROR_ROOT_MISSING') >= 0) {
    return '镜像根不存在或已失效，请重新选择文件夹。';
  }
  if (text.indexOf("Can't find parent bookmark") >= 0) {
    return '浏览器中的父文件夹已失效，已尝试回落到镜像根；若仍失败请刷新书签树或重新选择镜像根。';
  }
  if (text.indexOf('NO_MIRROR_ROOT') >= 0) {
    return '尚未完成镜像根接管，请选择镜像根并点击「保存并开始同步」。';
  }
  if (text.indexOf('MIRROR_ROOT_NOT_WRITABLE') >= 0) {
    return '浏览器不允许在所选镜像根内写入书签，请改选一个可写的文件夹（例如书签栏下的子文件夹）。';
  }
  if (text.indexOf('MIRROR_ROOT_REMOVED') >= 0) {
    return '流笺中代表镜像根的文件夹已被删除，请重新接管一个镜像根。';
  }
  if (text.indexOf('AUTH_401') >= 0 || text.indexOf('AUTH_403') >= 0) {
    return 'WebDAV 账号或密码不正确，或账号没有该目录的权限。';
  }
  if (text.indexOf('NO_CREDENTIAL') >= 0) {
    return '请先填写 WebDAV 密码。';
  }
  if (text.indexOf('NO_CONFIG') >= 0) {
    return '请先完成 WebDAV 与镜像根配置。';
  }
  if (text.indexOf('NO_BACKUP') >= 0) {
    return '还没有接管备份，无法回退。';
  }
  if (text.indexOf('BACKUP_ROOT_INVALID') >= 0) {
    return '接管备份对应的镜像根已失效，请重新选择镜像根并同步生成新备份。';
  }
  if (text.indexOf('PUT_412') >= 0) {
    return '远端记录已被其他设备修改，本轮保留本地待下次重试。';
  }
  if (text.indexOf('TIMEOUT') >= 0) {
    return '连接 WebDAV 超时，请检查网络或稍后重试。';
  }
  if (text.indexOf('NET_ERROR') >= 0) {
    return '无法连接到 WebDAV：可能被网络/代理/浏览器站点权限拦截，请查看下方原始信息。';
  }
  if (text.indexOf('BUSY') >= 0) {
    return '同步正在进行中，请稍后再试。';
  }
  if (text.indexOf('PAUSED') >= 0) {
    return '同步已暂停，请稍后重试。';
  }
  if (text.indexOf('MKCOL_') >= 0 || text.indexOf('PROPFIND_') >= 0 || text.indexOf('STATUS_') >= 0) {
    return 'WebDAV 服务器返回异常，请确认地址指向可写的目录。';
  }
  return text.length > 0 ? text : '未知错误';
}

function hostOrigin() {
  const raw = baseUrl.value.trim();
  if (!/^https?:\/\//i.test(raw)) {
    return '';
  }
  try {
    const parsed = new URL(raw);
    return `${parsed.protocol}//${parsed.host}/*`;
  } catch (error) {
    return '';
  }
}

async function checkHostPermission() {
  const origin = hostOrigin();
  currentOrigin = origin;
  if (origin.length === 0 || !chrome.permissions || !chrome.permissions.contains) {
    permissionWarning.classList.add('hidden');
    grantButton.classList.add('hidden');
    return true;
  }
  let granted = false;
  try {
    granted = await chrome.permissions.contains({ origins: [origin] });
  } catch (error) {
    granted = true;
  }
  permissionWarning.classList.toggle('hidden', granted);
  grantButton.classList.toggle('hidden', granted);
  if (!granted) {
    permissionWarning.textContent = `扩展没有访问 ${origin.replace('/*', '')} 的权限。请在扩展详情里允许网站访问，或点「授权访问该站点」后重试。`;
  }
  return granted;
}

function shortId(id) {
  if (typeof id !== 'string' || id.length === 0) {
    return '未知 id';
  }
  return id.length > 14 ? `${id.slice(0, 8)}…` : id;
}

function formatTime(ms) {
  if (typeof ms !== 'number' || ms <= 0) {
    return '—';
  }
  return new Date(ms).toLocaleString();
}

function showError(message) {
  errorBox.textContent = message;
  errorBox.classList.remove('hidden');
}

function clearError() {
  errorBox.textContent = '';
  errorBox.classList.add('hidden');
}

function setBusy(value) {
  busy = value;
  for (const id of ['save', 'sync', 'rollback', 'test']) {
    document.getElementById(id).disabled = value;
  }
}

function setBadge(text, tone) {
  stateBadge.textContent = text;
  stateBadge.className = `badge${tone ? ` ${tone}` : ''}`;
}

function setConnectionDot(tone) {
  connectionDot.className = `dot${tone ? ` ${tone}` : ''}`;
}

function rootOptions() {
  const byValue = (value) => document.querySelector(`input[name="rootMode"][value="${value}"]`);
  return {
    toolbar: byValue('toolbar'),
    unfiled: byValue('unfiled'),
    custom: byValue('custom')
  };
}

function currentMode() {
  const options = rootOptions();
  if (options.toolbar.checked) {
    return 'toolbar';
  }
  if (options.unfiled.checked) {
    return 'unfiled';
  }
  return 'custom';
}

function selectedRootId() {
  const mode = currentMode();
  if (mode === 'toolbar') {
    return roots.defaults.find((item) => item.kind === 'toolbar')?.id || '';
  }
  if (mode === 'unfiled') {
    return roots.defaults.find((item) => item.kind === 'unfiled')?.id || '';
  }
  return customRoot.value;
}

function syncRootClasses() {
  const mode = currentMode();
  rootToolbar.classList.toggle('selected', mode === 'toolbar');
  rootUnfiled.classList.toggle('selected', mode === 'unfiled');
  rootCustom.classList.toggle('selected', mode === 'custom');
  customRoot.disabled = mode !== 'custom';
}

function setMode(mode) {
  const options = rootOptions();
  if (mode === 'toolbar') {
    options.toolbar.checked = true;
  } else if (mode === 'unfiled') {
    options.unfiled.checked = true;
  } else {
    options.custom.checked = true;
  }
  syncRootClasses();
}

function renderRootMeta() {
  const toolbar = roots.defaults.find((item) => item.kind === 'toolbar');
  const unfiled = roots.defaults.find((item) => item.kind === 'unfiled');
  if (toolbar !== undefined) {
    toolbarMeta.textContent = toolbar.synthetic
      ? `全部书签 · ${shortId(toolbar.id)}`
      : `默认文件夹 · ${shortId(toolbar.id)}`;
  } else {
    toolbarMeta.textContent = '当前浏览器未提供';
  }
  unfiledMeta.textContent = unfiled !== undefined ? `默认文件夹 · ${shortId(unfiled.id)}` : '当前浏览器未提供';
  rootOptions().toolbar.disabled = toolbar === undefined;
  rootOptions().unfiled.disabled = unfiled === undefined;
  rootToolbar.classList.toggle('disabled', toolbar === undefined);
  rootUnfiled.classList.toggle('disabled', unfiled === undefined);
}

function renderCustomFolders(currentId) {
  customRoot.innerHTML = '';
  const placeholder = document.createElement('option');
  placeholder.value = '';
  placeholder.textContent = roots.custom.length > 0 ? '选择文件夹…' : '没有可选文件夹';
  customRoot.appendChild(placeholder);
  for (const item of roots.custom) {
    const option = document.createElement('option');
    option.value = item.id;
    option.textContent = item.label;
    customRoot.appendChild(option);
  }
  if (typeof currentId === 'string' && roots.custom.some((item) => item.id === currentId)) {
    customRoot.value = currentId;
  }
}

async function ensureFallbackDefaults() {
  if (roots.defaults.length >= 2 || roots.defaults.some((item) => item.synthetic === true)) {
    return;
  }
  // Some Chromium variants expose the bar/other only by their legacy ids even
  // when the structural walk cannot see them. Probe only when structure is
  // unusable, so a real tree always wins.
  const probes = [
    { id: '1', label: '书签栏', kind: 'toolbar' },
    { id: '2', label: '其他书签', kind: 'unfiled' }
  ];
  for (const probe of probes) {
    if (roots.defaults.some((item) => item.kind === probe.kind)) {
      continue;
    }
    if (roots.custom.some((item) => item.id === probe.id)) {
      continue;
    }
    let nodes = [];
    try {
      nodes = await chrome.bookmarks.get(probe.id);
    } catch (error) {
      nodes = [];
    }
    if (nodes.length > 0 && typeof nodes[0].url !== 'string') {
      roots.defaults.push(probe);
    }
  }
  roots.defaults.sort((a, b) => (a.kind === 'toolbar' ? 0 : 1) - (b.kind === 'toolbar' ? 0 : 1));
}

async function loadRoots(currentId) {
  const tree = await chrome.bookmarks.getTree();
  roots = collectRootOptions(tree);
  await ensureFallbackDefaults();
  renderRootMeta();
  renderCustomFolders(currentId);

  const isToolbar = roots.defaults.some((item) => item.kind === 'toolbar' && item.id === currentId);
  const isUnfiled = roots.defaults.some((item) => item.kind === 'unfiled' && item.id === currentId);
  const isCustom = roots.custom.some((item) => item.id === currentId);
  let warning = '';
  if (typeof currentId === 'string' && currentId.length > 0) {
    if (isToolbar) {
      setMode('toolbar');
    } else if (isUnfiled) {
      setMode('unfiled');
    } else if (isCustom) {
      setMode('custom');
      customRoot.value = currentId;
      const previousKind = stateCache && stateCache.mirror ? stateCache.mirror.rootKind : '';
      if (previousKind === 'toolbar' && roots.defaults.some((item) => item.synthetic === true)) {
        warning = '当前镜像根是一个自定义文件夹，但此前被当作书签栏接管；建议改选「书签栏（全部书签）」后保存，生成正确的新备份。';
      }
    } else {
      warning = '当前镜像根在浏览器中已不存在，请重新选择后再保存。';
      const options = rootOptions();
      options.toolbar.checked = false;
      options.unfiled.checked = false;
      options.custom.checked = true;
      syncRootClasses();
    }
  } else {
    if (roots.defaults.some((item) => item.kind === 'toolbar')) {
      setMode('toolbar');
    } else if (roots.custom.length > 0) {
      setMode('custom');
    }
  }
  if (warning.length > 0) {
    rootWarning.textContent = warning;
    rootWarning.classList.remove('hidden');
  } else if (stateCache !== null && stateCache.rootValid === false) {
    rootWarning.textContent = '已保存的镜像根在浏览器中已失效，请重新选择后再保存。';
    rootWarning.classList.remove('hidden');
  } else {
    rootWarning.textContent = '';
    rootWarning.classList.add('hidden');
  }
}

function renderStatus(state) {
  if (state === null || state === undefined || state.ok !== true) {
    setBadge('需处理', 'error');
    setConnectionDot('error');
    showError(friendlyError(state && state.error ? state.error : '状态读取失败'));
    return;
  }
  baseUrl.value = state.config.baseUrl;
  user.value = state.config.user;
  password.value = '';
  password.placeholder = state.config.hasPassword ? '已保存，留空不修改' : '输入密码';

  countBookmarks.textContent = `${state.counts.bookmarks} 条`;
  countFolders.textContent = `${state.counts.folders} 个`;
  lastSyncText.textContent = state.lastSync === null || state.lastSync === undefined
    ? '—'
    : formatTime(state.lastSync.at);

  if (state.syncing === true) {
    syncMessage.textContent = state.job === 'rollback'
      ? '正在回退到接管前…'
      : state.job === 'takeover'
        ? `正在接管镜像根并同步…（台账 ${state.counts.bookmarks} 条书签 / ${state.counts.folders} 个文件夹）`
        : `正在同步…（台账 ${state.counts.bookmarks} 条书签 / ${state.counts.folders} 个文件夹）`;
  } else if (state.interrupted === true) {
    syncMessage.textContent = '上次同步在后台被浏览器中断，尚未完成。';
  } else if (state.lastSync !== null && state.lastSync !== undefined && state.lastSync.report) {
    syncMessage.textContent = state.lastSync.report.message;
  } else {
    syncMessage.textContent = state.config.baseUrl.length > 0 ? '尚未完成首次同步。' : '填写 WebDAV 与镜像根后开始同步。';
  }

  backupText.textContent = state.backup === null || state.backup === undefined
    ? '暂无接管备份'
    : `接管备份：${formatTime(state.backup.createdAt)}（根 ${shortId(state.backup.rootId)}）`;

  clearError();
  if (state.lastError !== null && state.lastError !== undefined) {
    showError(`${friendlyError(state.lastError.message)}\n原始信息：${state.lastError.message}`);
  } else if (state.interrupted === true) {
    showError('上次同步在后台被浏览器中断，请点「立即同步」重试；若反复中断，请保持设置页打开直到同步完成。');
  }
  if (state.syncing === true) {
    setBadge(state.job === 'rollback' ? '回退中…' : state.job === 'takeover' ? '接管中…' : '同步中…');
    setConnectionDot('');
  } else if (state.lastError !== null && state.lastError !== undefined) {
    setBadge('需处理', 'error');
    setConnectionDot('error');
  } else if (state.interrupted === true) {
    setBadge('需处理', 'warn');
    setConnectionDot('');
  } else if (state.config.baseUrl.length === 0) {
    setBadge('未配置');
    setConnectionDot('');
  } else if (state.lastSync !== null && state.lastSync !== undefined) {
    setBadge('已同步', 'ok');
    setConnectionDot('ok');
  } else {
    setBadge('待首次同步');
    setConnectionDot('');
  }
}

async function refresh() {
  const state = await send({ type: 'status' });
  stateCache = state;
  renderStatus(state);
  await checkHostPermission();
  const currentId = state && state.ok === true && state.mirror !== null && state.mirror !== undefined
    ? state.mirror.browserRootId
    : '';
  await loadRoots(typeof currentId === 'string' ? currentId : '');
}

async function onTestConnection() {
  testResult.textContent = '测试中…';
  await checkHostPermission();
  const config = { baseUrl: baseUrl.value.trim(), user: user.value };
  if (password.value.length > 0) {
    config.password = password.value;
  }
  const result = await send({ type: 'test-connection', config });
  if (result && result.ok === true) {
    testResult.textContent = '连接成功';
    setConnectionDot('ok');
    // The successful probe clears a stale NET_ERROR/TIMEOUT in the status card.
    await refresh();
  } else {
    const raw = result && result.error ? result.error : '连接失败';
    testResult.textContent = `${friendlyError(raw)}（${raw}）`;
    setConnectionDot('error');
  }
}

async function onSave() {
  const rootId = selectedRootId();
  if (rootId.length === 0) {
    showError('请选择镜像根文件夹。');
    return;
  }
  setBusy(true);
  clearError();
  setBadge('正在提交…');
  try {
    const config = {
      baseUrl: baseUrl.value.trim(),
      user: user.value,
      mirrorRootId: rootId,
      enabled: true
    };
    if (password.value.length > 0) {
      config.password = password.value;
    }
    const state = await send({ type: 'save-config', config });
    stateCache = state;
    if (!state || state.ok !== true) {
      renderStatus(state);
      if (state && (state.channelClosed || /message channel|listener/i.test(state.error || ''))) {
        // The worker may still be running the takeover; observe it instead of
        // surfacing the channel teardown as a fatal error.
        startStatusPolling(true);
      } else if (state && state.error === 'BUSY') {
        showError(friendlyError('BUSY'));
      } else {
        showError(friendlyError(state && state.error ? state.error : '保存失败'));
      }
      return;
    }
    renderStatus(state);
    if (state.queued || state.syncing || state.job) {
      startStatusPolling(true);
    }
  } finally {
    setBusy(false);
  }
}

async function onSync() {
  setBusy(true);
  clearError();
  try {
    const state = await send({ type: 'sync-now' });
    stateCache = state;
    if (!state || state.ok !== true) {
      renderStatus(state);
      if (state && (state.channelClosed || /message channel|listener/i.test(state.error || ''))) {
        startStatusPolling(false);
      } else {
        showError(friendlyError(state && state.error ? state.error : '同步失败'));
      }
      return;
    }
    renderStatus(state);
    if (state.queued || state.syncing || state.job) {
      startStatusPolling(false);
    }
  } finally {
    setBusy(false);
  }
}

async function onRollback() {
  const confirmed = confirm('回退会用接管前的备份覆盖当前镜像根子树，并重新认领。流笺库不会被删除，也不会向远端发送删除。继续？');
  if (!confirmed) {
    return;
  }
  setBusy(true);
  clearError();
  try {
    const state = await send({ type: 'rollback' });
    stateCache = state;
    if (!state || state.ok !== true) {
      renderStatus(state);
      if (state && (state.channelClosed || /message channel|listener/i.test(state.error || ''))) {
        startStatusPolling(true);
      } else {
        showError(friendlyError(state && state.error ? state.error : '回退失败'));
      }
      return;
    }
    renderStatus(state);
    if (state.queued === false) {
      if (state.syncing === true) {
        showError('正在同步中，请等本轮同步完成后再回退。');
      }
      return;
    }
    startStatusPolling(true);
  } finally {
    setBusy(false);
  }
}

async function onDiagnose() {
  const tree = await chrome.bookmarks.getTree();
  const options = collectRootOptions(tree);
  const payload = {
    browser: navigator.userAgent,
    currentRoot: stateCache && stateCache.mirror ? stateCache.mirror.browserRootId : null,
    currentRootValid: stateCache ? stateCache.rootValid : null,
    toolbarId: options.analysis.toolbarId,
    unfiledId: options.analysis.unfiledId,
    syntheticRootId: options.analysis.root ? options.analysis.root.id : null,
    syntheticToolbar: options.analysis.syntheticToolbar,
    topFolders: options.analysis.topFolders.map((node) => ({ id: node.id, title: node.title })),
    defaultCount: options.defaults.length,
    customCount: options.custom.length,
    permissionOrigin: currentOrigin,
    permissionGranted: currentOrigin.length > 0 && chrome.permissions && chrome.permissions.contains
      ? await chrome.permissions.contains({ origins: [currentOrigin] }).catch(() => null)
      : null
  };
  const text = JSON.stringify(payload, null, 2);
  diagnostics.textContent = text;
  try {
    await navigator.clipboard.writeText(text);
    diagnoseResult.textContent = '已复制到剪贴板';
  } catch (error) {
    diagnoseResult.textContent = '复制失败，可手动选择下方文本';
  }
}

for (const input of document.querySelectorAll('input[name="rootMode"]')) {
  input.addEventListener('change', () => {
    syncRootClasses();
    if (currentMode() === 'custom' && customRoot.value.length === 0 && roots.custom.length > 0) {
      customRoot.focus();
    }
  });
}
customRoot.addEventListener('change', () => {
  if (customRoot.value.length > 0) {
    setMode('custom');
  }
});
baseUrl.addEventListener('change', () => {
  checkHostPermission().catch(() => undefined);
});
grantButton.addEventListener('click', () => {
  if (currentOrigin.length === 0) {
    return;
  }
  if (!chrome.permissions || !chrome.permissions.request) {
    testResult.textContent = '当前浏览器不支持扩展内授权，请在扩展详情里手动开启网站访问。';
    return;
  }
  chrome.permissions.request({ origins: [currentOrigin] })
    .then(async (granted) => {
      await checkHostPermission();
      testResult.textContent = granted ? '已授权，请重新测试连接' : '授权被拒绝，请在扩展详情里手动开启网站访问';
    })
    .catch((error) => {
      testResult.textContent = `授权失败：${error}`;
    });
});

testButton.addEventListener('click', () => {
  onTestConnection().catch((error) => {
    testResult.textContent = friendlyError(error);
  });
});
document.getElementById('save').addEventListener('click', () => {
  onSave().catch((error) => {
    showError(friendlyError(error));
  });
});
document.getElementById('sync').addEventListener('click', () => {
  onSync().catch((error) => {
    showError(friendlyError(error));
  });
});
document.getElementById('rollback').addEventListener('click', () => {
  onRollback().catch((error) => {
    showError(friendlyError(error));
  });
});
document.getElementById('refresh').addEventListener('click', () => {
  refresh().catch((error) => {
    showError(friendlyError(error));
  });
});
document.getElementById('diagnose').addEventListener('click', () => {
  onDiagnose().catch((error) => {
    diagnoseResult.textContent = friendlyError(error);
  });
});

refresh().catch((error) => {
  showError(friendlyError(error));
});
