// Build without a bundler: MV3 loads ES modules directly, so dist/ is a plain
// copy of the manifest, background worker, option page and core modules.

import { cp, mkdir, rm, readFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(dirname(fileURLToPath(import.meta.url)));
const dist = join(root, 'dist');

await rm(dist, { recursive: true, force: true });
await mkdir(dist, { recursive: true });

// Fail the build early if the manifest is not valid JSON.
JSON.parse(await readFile(join(root, 'manifest.json'), 'utf8'));

await cp(join(root, 'manifest.json'), join(dist, 'manifest.json'));
await cp(join(root, 'background.js'), join(dist, 'background.js'));
await cp(join(root, 'src'), join(dist, 'src'), { recursive: true });
await cp(join(root, 'options'), join(dist, 'options'), { recursive: true });
await cp(join(root, 'icons'), join(dist, 'icons'), { recursive: true });

console.log(`built ${dist}`);
