import test from 'node:test';
import assert from 'node:assert/strict';
import {
  BOOKMARK_UPLOAD_KEYS,
  bookmarkUploadRecord,
  folderUploadRecord
} from '../src/core/projection.js';
import { expandShortLink } from '../src/core/shortlink.js';
import { sanitizeConfig, validateConfig, publicConfig } from '../src/core/config.js';

test('bookmark uploads carry exactly the browser-expressible fields', () => {
  const record = bookmarkUploadRecord({
    id: 'i',
    url: 'https://example.com/',
    title: 't',
    folderId: 'f',
    createdAt: 1,
    updatedAt: 2,
    rev: 3,
    deviceId: 'ext:x',
    note: 'should be dropped',
    tags: ['should be dropped']
  });
  assert.deepEqual(Object.keys(record).sort(), [...BOOKMARK_UPLOAD_KEYS].sort());
  assert.equal(record.note, undefined);
  assert.equal(record.tags, undefined);
});

test('folder uploads carry the folder contract only', () => {
  const record = folderUploadRecord({
    id: 'i',
    parentId: '',
    name: 'n',
    position: 0,
    kind: 'toolbar',
    createdAt: 1,
    updatedAt: 2,
    rev: 3,
    deviceId: 'ext:x',
    extra: true
  });
  assert.deepEqual(Object.keys(record).sort(), [
    'createdAt', 'deviceId', 'id', 'kind', 'name', 'parentId', 'position', 'rev', 'schema', 'updatedAt'
  ]);
});

test('short links are expanded through a followed redirect', async () => {
  const calls = [];
  const expanded = await expandShortLink('https://b23.tv/abc', {
    fetchImpl: async (url, init) => {
      calls.push({ url, init });
      return { url: 'https://www.bilibili.com/video/BV1xx411c7mD' };
    }
  });
  assert.equal(expanded, 'https://www.bilibili.com/video/BV1xx411c7mD');
  assert.equal(calls[0].init.method, 'HEAD');
  assert.equal(calls[0].init.redirect, 'follow');
});

test('long links and failed expansions fall back to the input', async () => {
  let called = 0;
  const long = await expandShortLink('https://example.com/a', {
    fetchImpl: async () => {
      called += 1;
      return { url: 'https://example.com/b' };
    }
  });
  assert.equal(long, 'https://example.com/a');
  assert.equal(called, 0);

  const failed = await expandShortLink('https://b23.tv/abc', {
    fetchImpl: async () => {
      throw new Error('network');
    }
  });
  assert.equal(failed, 'https://b23.tv/abc');
});

test('config sanitising and validation', () => {
  const config = sanitizeConfig({ baseUrl: ' https://dav.example.com/dav/ ', periodMinutes: 0.5 });
  assert.equal(config.baseUrl, 'https://dav.example.com/dav/');
  assert.equal(config.periodMinutes, 15);
  assert.equal(validateConfig(config).length > 0, true);
  config.mirrorRootId = '1';
  assert.equal(validateConfig(config), '');
  assert.equal(publicConfig(config).hasPassword, false);
  assert.equal(publicConfig(config).password, undefined);
});
