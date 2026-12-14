// WebDAV client for the FlowPage/v1 contract. Mirrors
// entry/src/main/ets/core/sync/WebDavTransport.ets: Basic auth, If-Match
// conditional writes, ETag adoption, and retry/backoff for transient
// failures. A 412 is returned to the caller (never retried) so the bookkeeping
// layer can leave the entry pending for the next round.

import { planForNetworkError, planForStatus, retryAfterMillis } from './retry.js';
import { parseEtag, parseItems } from './xml.js';

const PROPFIND_BODY =
  '<?xml version="1.0" encoding="utf-8"?>' +
  '<D:propfind xmlns:D="DAV:"><D:prop><D:resourcetype/><D:getetag/></D:prop></D:propfind>';

function defaultSleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

export function basicAuthHeader(user, password) {
  const bytes = new TextEncoder().encode(`${user}:${password}`);
  let binary = '';
  for (const byte of bytes) {
    binary += String.fromCharCode(byte);
  }
  return `Basic ${btoa(binary)}`;
}

function trimBase(url) {
  let value = String(url == null ? '' : url).trim();
  while (value.endsWith('/')) {
    value = value.substring(0, value.length - 1);
  }
  return value;
}

function headerValue(headers, name) {
  if (headers == null) {
    return '';
  }
  // Real fetch responses expose a Headers object whose fields are not
  // enumerable; the plain-object path keeps test doubles simple.
  if (typeof headers.get === 'function') {
    const value = headers.get(name);
    return typeof value === 'string' ? value : '';
  }
  const lower = name.toLowerCase();
  for (const key of Object.keys(headers)) {
    if (key.toLowerCase() === lower) {
      const value = headers[key];
      return typeof value === 'string' ? value : '';
    }
  }
  return '';
}

export class WebDavClient {
  constructor(options) {
    this.baseUrl = trimBase(options.baseUrl);
    this.authorization = basicAuthHeader(options.user || '', options.password || '');
    this.fetchImpl = options.fetchImpl || globalThis.fetch.bind(globalThis);
    this.sleep = options.sleep || defaultSleep;
    this.timeoutMs = typeof options.timeoutMs === 'number' && options.timeoutMs > 0
      ? options.timeoutMs
      : 20000;
  }

  async request(method, path, options = {}) {
    const url = `${this.baseUrl}/${path}`;
    const headers = {
      Authorization: this.authorization,
      Accept: '*/*'
    };
    for (const key of Object.keys(options.headers || {})) {
      headers[key] = options.headers[key];
    }
    const init = { method, headers };
    if (typeof options.body === 'string' && options.body.length > 0) {
      init.body = options.body;
    }
    let attempts = 0;
    while (true) {
      attempts += 1;
      let response;
      const controller = new AbortController();
      let timedOut = false;
      const timer = setTimeout(() => {
        timedOut = true;
        controller.abort();
      }, this.timeoutMs);
      try {
        response = await this.fetchImpl(url, { ...init, signal: controller.signal });
      } catch (error) {
        const reason = timedOut || controller.signal.aborted ? 'TIMEOUT' : 'NET_ERROR';
        const detail = error instanceof Error && error.message.length > 0
          ? `:${error.message}`
          : '';
        const decision = planForNetworkError(attempts);
        if (decision.retry) {
          await this.sleep(decision.delayMs);
          continue;
        }
        throw new Error(`${reason}${detail}`);
      } finally {
        clearTimeout(timer);
      }
      const text = await response.text();
      const result = {
        status: response.status,
        body: text,
        etag: headerValue(response.headers, 'etag')
      };
      const decision = planForStatus(attempts, result.status,
        retryAfterMillis(Number(headerValue(response.headers, 'retry-after'))));
      if (decision.retry) {
        await this.sleep(decision.delayMs);
        continue;
      }
      return result;
    }
  }

  async test() {
    const response = await this.request('PROPFIND', '', {
      body: PROPFIND_BODY,
      headers: { Depth: '0', 'Content-Type': 'application/xml; charset=utf-8' }
    });
    if (response.status === 401 || response.status === 403 || response.status === 404) {
      throw new Error(`AUTH_${response.status}`);
    }
    if (response.status !== 207 && response.status !== 200) {
      throw new Error(`STATUS_${response.status}`);
    }
    return response.status;
  }

  async ensureCollection(path) {
    const response = await this.request('MKCOL', path);
    if (response.status === 201 || response.status === 200 || response.status === 405) {
      return;
    }
    throw new Error(`MKCOL_${response.status}`);
  }

  async ensureBase() {
    await this.ensureCollection('FlowPage');
    await this.ensureCollection('FlowPage/v1');
    await this.ensureCollection('FlowPage/v1/items');
    await this.ensureCollection('FlowPage/v1/folders');
    await this.ensureCollection('FlowPage/v1/tombstones');
  }

  async listCollection(dir, emptyOn404) {
    const response = await this.request('PROPFIND', `FlowPage/v1/${dir}/`, {
      body: PROPFIND_BODY,
      headers: { Depth: '1', 'Content-Type': 'application/xml; charset=utf-8' }
    });
    if (response.status === 404 && emptyOn404) {
      return [];
    }
    if (response.status !== 207 && response.status !== 200) {
      throw new Error(`PROPFIND_${response.status}`);
    }
    return parseItems(response.body);
  }

  listItems() {
    return this.listCollection('items', false);
  }

  listFolders() {
    return this.listCollection('folders', true);
  }

  async listTombstones() {
    const items = await this.listCollection('tombstones', true);
    return items.map((item) => item.name);
  }

  getItem(id) {
    return this.request('GET', `FlowPage/v1/items/${encodeURIComponent(id)}.json`);
  }

  getFolder(id) {
    return this.request('GET', `FlowPage/v1/folders/${encodeURIComponent(id)}.json`);
  }

  async collectionPut(dir, id, json, etag) {
    const headers = { 'Content-Type': 'application/json; charset=utf-8' };
    if (etag.length > 0) {
      headers['If-Match'] = etag;
    }
    const response = await this.request('PUT', `FlowPage/v1/${dir}/${encodeURIComponent(id)}.json`, {
      body: json,
      headers
    });
    if (response.status !== 201 && response.status !== 200 && response.status !== 204) {
      throw new Error(`PUT_${response.status}`);
    }
    if (response.etag.length > 0) {
      return response.etag;
    }
    const stat = await this.request('PROPFIND', `FlowPage/v1/${dir}/${encodeURIComponent(id)}.json`, {
      body: PROPFIND_BODY,
      headers: { Depth: '0', 'Content-Type': 'application/xml; charset=utf-8' }
    });
    return stat.status === 207 || stat.status === 200 ? parseEtag(stat.body) : '';
  }

  putItem(id, json, etag) {
    return this.collectionPut('items', id, json, etag);
  }

  putFolder(id, json, etag) {
    return this.collectionPut('folders', id, json, etag);
  }

  async collectionRemove(dir, id) {
    const response = await this.request('DELETE', `FlowPage/v1/${dir}/${encodeURIComponent(id)}.json`);
    if (response.status !== 204 && response.status !== 200 && response.status !== 404) {
      throw new Error(`DELETE_${response.status}`);
    }
  }

  removeItem(id) {
    return this.collectionRemove('items', id);
  }

  removeFolder(id) {
    return this.collectionRemove('folders', id);
  }

  async putTombstone(id) {
    const body = JSON.stringify({ schema: 1, id, purgedAt: Date.now() });
    const response = await this.request(
      'PUT',
      `FlowPage/v1/tombstones/${encodeURIComponent(id)}.json`,
      { body, headers: { 'Content-Type': 'application/json; charset=utf-8' } }
    );
    if (response.status !== 201 && response.status !== 200 && response.status !== 204) {
      throw new Error(`PUT_${response.status}`);
    }
  }
}
