// Extension settings live in the IndexedDB meta store next to the ledger, so
// one database is the single source of truth for mirror state.

export const CONFIG_KEY = 'config';
export const MIRROR_KEY = 'mirror';

export const DEFAULT_CONFIG = Object.freeze({
  baseUrl: '',
  user: '',
  password: '',
  enabled: true,
  periodMinutes: 15,
  mirrorRootId: ''
});

export function sanitizeConfig(raw) {
  const source = raw == null ? {} : raw;
  const period = typeof source.periodMinutes === 'number' ? source.periodMinutes : DEFAULT_CONFIG.periodMinutes;
  return {
    baseUrl: typeof source.baseUrl === 'string' ? source.baseUrl.trim() : DEFAULT_CONFIG.baseUrl,
    user: typeof source.user === 'string' ? source.user : DEFAULT_CONFIG.user,
    password: typeof source.password === 'string' ? source.password : DEFAULT_CONFIG.password,
    enabled: source.enabled !== false,
    periodMinutes: period >= 1 ? Math.floor(period) : DEFAULT_CONFIG.periodMinutes,
    mirrorRootId: typeof source.mirrorRootId === 'string' ? source.mirrorRootId : DEFAULT_CONFIG.mirrorRootId
  };
}

export function validateConnection(config) {
  if (config.baseUrl.length === 0) {
    return '请填写 WebDAV 地址';
  }
  if (!/^https?:\/\//i.test(config.baseUrl)) {
    return 'WebDAV 地址需以 http:// 或 https:// 开头';
  }
  return '';
}

export function validateConfig(config) {
  const connection = validateConnection(config);
  if (connection.length > 0) {
    return connection;
  }
  if (config.mirrorRootId.length === 0) {
    return '请选择镜像根文件夹';
  }
  return '';
}

export function publicConfig(config) {
  return {
    baseUrl: config.baseUrl,
    user: config.user,
    hasPassword: config.password.length > 0,
    enabled: config.enabled,
    periodMinutes: config.periodMinutes,
    mirrorRootId: config.mirrorRootId
  };
}
