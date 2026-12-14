import test from 'node:test';
import assert from 'node:assert/strict';
import {
  planForStatus,
  planForNetworkError,
  retryAfterMillis,
  isRetryableStatus
} from '../src/core/retry.js';
import { WebDavClient, basicAuthHeader } from '../src/core/webdav.js';
import { parseItems, parseEtag } from '../src/core/xml.js';

const PROPFIND_XML =
  '<?xml version="1.0"?><D:multistatus xmlns:D="DAV:">' +
  '<D:response><D:href>/dav/FlowPage/v1/items/r1.json</D:href>' +
  '<D:propstat><D:prop><D:getetag>"abc"</D:getetag></D:prop></D:propstat></D:response>' +
  '<D:response><D:href>/dav/FlowPage/v1/items/</D:href><D:propstat><D:prop/></D:propstat></D:response>' +
  '</D:multistatus>';

function response(status, body = '', headers = {}) {
  return {
    status,
    headers,
    text: async () => body
  };
}

test('retry planner keeps the app ladder', () => {
  assert.equal(isRetryableStatus(429), true);
  assert.equal(isRetryableStatus(503), true);
  assert.equal(isRetryableStatus(412), false);
  assert.deepEqual(planForStatus(1, 503, 0), { retry: true, delayMs: 500 });
  assert.deepEqual(planForStatus(2, 503, 0), { retry: true, delayMs: 1000 });
  assert.deepEqual(planForStatus(3, 503, 0), { retry: false, delayMs: 0 });
  assert.deepEqual(planForStatus(1, 429, 3000), { retry: true, delayMs: 3000 });
  assert.deepEqual(planForStatus(1, 429, 6000), { retry: false, delayMs: 0 });
  assert.deepEqual(planForNetworkError(1), { retry: true, delayMs: 500 });
  assert.equal(retryAfterMillis(2), 2000);
  assert.equal(retryAfterMillis(-1), 0);
});

test('xml parsing extracts etags and skips directories', () => {
  assert.equal(parseEtag(PROPFIND_XML), '"abc"');
  const items = parseItems(PROPFIND_XML);
  assert.equal(items.length, 1);
  assert.deepEqual(items[0], { name: 'r1', etag: '"abc"' });
});

test('basic auth encodes utf-8 credentials', () => {
  assert.equal(basicAuthHeader('u', 'p'), 'Basic dTpw');
  // UTF-8 bytes are base64 encoded, not the UTF-16 code units.
  assert.equal(basicAuthHeader('用户', ''), `Basic ${btoa('\u00e7\u0094\u00a8\u00e6\u0088\u00b7:')}`);
});

test('transient 503 is retried before succeeding', async () => {
  const calls = [];
  const sleeps = [];
  const fetchImpl = async (url, init) => {
    calls.push({ url, init });
    if (calls.length === 1) {
      return response(503);
    }
    return response(207, PROPFIND_XML);
  };
  const client = new WebDavClient({
    baseUrl: 'https://dav.example.com/dav/',
    user: 'u',
    password: 'p',
    fetchImpl,
    sleep: async (ms) => sleeps.push(ms)
  });
  const items = await client.listItems();
  assert.equal(calls.length, 2);
  assert.deepEqual(sleeps, [500]);
  assert.equal(items[0].name, 'r1');
  assert.equal(calls[0].init.headers.Authorization, 'Basic dTpw');
});

test('Retry-After above the cap fails fast', async () => {
  let calls = 0;
  const client = new WebDavClient({
    baseUrl: 'https://dav.example.com/dav/',
    user: 'u',
    password: 'p',
    fetchImpl: async () => {
      calls += 1;
      return response(503, '', { 'Retry-After': '10' });
    },
    sleep: async () => undefined
  });
  await assert.rejects(() => client.putItem('r1', '{}', ''), /PUT_503/);
  assert.equal(calls, 1);
});

test('conditional PUT sends If-Match and surfaces 412 without retrying', async () => {
  const calls = [];
  const client = new WebDavClient({
    baseUrl: 'https://dav.example.com/dav/',
    user: 'u',
    password: 'p',
    fetchImpl: async (url, init) => {
      calls.push({ url, init });
      return response(412);
    },
    sleep: async () => undefined
  });
  await assert.rejects(() => client.putItem('r1', '{}', '"old"'), /PUT_412/);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].init.headers['If-Match'], '"old"');
  assert.equal(calls[0].init.method, 'PUT');
});

test('reads headers from a real Headers-like object', async () => {
  const client = new WebDavClient({
    baseUrl: 'https://dav.example.com/dav/',
    user: 'u',
    password: 'p',
    fetchImpl: async () => ({
      status: 201,
      headers: {
        get(name) {
          return name.toLowerCase() === 'etag' ? '"from-headers"' : null;
        }
      },
      text: async () => ''
    }),
    sleep: async () => undefined
  });
  assert.equal(await client.putItem('r1', '{}', ''), '"from-headers"');
});

test('network failure surfaces NET_ERROR with the fetch detail', async () => {
  const client = new WebDavClient({
    baseUrl: 'https://dav.example.com/dav/',
    user: 'u',
    password: 'p',
    fetchImpl: async () => {
      throw new TypeError('Failed to fetch');
    },
    sleep: async () => undefined
  });
  await assert.rejects(() => client.test(), /NET_ERROR:Failed to fetch/);
});

test('PUT adopts a returned ETag', async () => {
  const client = new WebDavClient({
    baseUrl: 'https://dav.example.com/dav/',
    user: 'u',
    password: 'p',
    fetchImpl: async () => response(201, '', { ETag: '"new"' }),
    sleep: async () => undefined
  });
  assert.equal(await client.putItem('r1', '{}', ''), '"new"');
});
