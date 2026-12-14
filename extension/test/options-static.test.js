import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));

test('options page exposes default roots, connection test and diagnostics', () => {
  const html = readFileSync(join(here, '../options/options.html'), 'utf8');
  assert.ok(html.includes('../icons/icon-48.png'));
  assert.ok(html.includes('value="toolbar"'));
  assert.ok(html.includes('value="unfiled"'));
  assert.ok(html.includes('id="customRoot"'));
  assert.ok(html.includes('id="test"'));
  assert.ok(html.includes('id="diagnose"'));
  assert.ok(html.includes('id="rollback"'));
});

test('options script uses the structural root helper and connection test message', () => {
  const js = readFileSync(join(here, '../options/options.js'), 'utf8');
  assert.ok(js.includes("from '../src/core/roots.js'"));
  assert.ok(js.includes("type: 'test-connection'"));
  assert.ok(js.includes('friendlyError'));
  assert.ok(js.includes('startStatusPolling'));
  assert.ok(js.includes('channelClosed'));
});

test('background handles connection test and root validity', () => {
  const js = readFileSync(join(here, '../background.js'), 'utf8');
  assert.ok(js.includes("type === 'test-connection'"));
  assert.ok(js.includes('rootValid'));
  assert.ok(js.includes('mergeConfig'));
  assert.ok(js.includes('startSyncJob'));
  assert.ok(js.includes('startTakeoverJob'));
  assert.ok(js.includes('startRollbackJob'));
  assert.ok(js.includes('activeJob'));
});
