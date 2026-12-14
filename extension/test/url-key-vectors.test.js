import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  normalizeUrl,
  canonicalize,
  platformKeyOf,
  detectPlatform,
  isShortLink
} from '../src/core/urlkey.js';

const here = dirname(fileURLToPath(import.meta.url));
const contractsPath = join(here, '../../contracts/url-key-vectors.json');
const rawfilePath = join(here, '../../entry/src/ohosTest/resources/rawfile/url_key_vectors.json');

const contractText = readFileSync(contractsPath, 'utf8');
const vectors = JSON.parse(contractText);

test('contract file parses and carries cases', () => {
  assert.equal(vectors.schema, 1);
  assert.ok(Array.isArray(vectors.cases));
  assert.ok(vectors.cases.length >= 25);
});

test('ohosTest rawfile mirror is byte-identical to the shared contract', () => {
  // The device test package can only read rawfile resources; the two copies
  // must stay identical or the two sides stop consuming one contract.
  assert.equal(readFileSync(rawfilePath, 'utf8'), contractText);
});

for (const vector of vectors.cases) {
  test(`vector: ${vector.name}`, () => {
    assert.equal(normalizeUrl(vector.input), vector.normalizeUrl, 'normalizeUrl');
    assert.equal(canonicalize(vector.input), vector.canonicalize, 'canonicalize');
    assert.equal(platformKeyOf(vector.input), vector.platformKey, 'platformKeyOf');
    assert.equal(detectPlatform(vector.input), vector.platform, 'detectPlatform');
    assert.equal(isShortLink(vector.input), vector.shortLink, 'isShortLink');
    assert.equal(normalizeUrl(canonicalize(vector.input)), vector.intakeUrlKey, 'intakeUrlKey');
  });
}
