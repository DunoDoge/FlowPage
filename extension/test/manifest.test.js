import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const manifest = JSON.parse(readFileSync(join(here, '../manifest.json'), 'utf8'));

test('manifest is a chromium MV3 module worker with bookmark access', () => {
  assert.equal(manifest.manifest_version, 3);
  assert.equal(manifest.background.type, 'module');
  assert.equal(manifest.background.service_worker, 'background.js');
  assert.ok(manifest.permissions.includes('bookmarks'));
  assert.ok(manifest.permissions.includes('alarms'));
  assert.ok(manifest.host_permissions.length > 0);
  assert.ok(manifest.options_page.length > 0);
});

test('extension icons use the app mark at every manifest size', () => {
  for (const size of ['16', '32', '48', '128']) {
    const path = join(here, '..', manifest.icons[size]);
    assert.equal(existsSync(path), true, `missing ${path}`);
    const bytes = readFileSync(path);
    assert.ok(statSync(path).size > 100);
    assert.deepEqual(Array.from(bytes.subarray(0, 8)), [137, 80, 78, 71, 13, 10, 26, 10]);
    assert.equal(manifest.action.default_icon[size], manifest.icons[size]);
  }
});
