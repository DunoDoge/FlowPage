# Golden Fixtures (logical location)

This is the logical location for the versioned golden fixtures (task 4.5). The fixtures are physically
stored where both JVM and device test source sets can read them as classpath resources:

    android/app/src/test/resources/fixtures/

Layout:

- `fixtures/manifest.json` — the versioned index: every entry declares `id`, `file`, `kind`,
  `version`, `description` and `expected` outcome, tied to the B-05/B-06 decisions.
- `fixtures/json/` — JSON record envelopes and value fixtures (bookmark/folder/tag, tolerant/unknown
  fields, future major version, reject cases, tombstone, condition conflict, snapshot contentHash
  boundary, URL normalization, folder/tag nameKey).
- `fixtures/xml/` — WebDAV `207 Multi-Status` fixtures (normal, namespace prefix, mixed statuses,
  corrupted, missing ETag, invalid ETag).

Constraint: fixtures use placeholder content only — all URLs are `example.com`, and no real accounts,
credentials, bodies or private data appear. The white-list test enforces this.

The tests that load and validate these fixtures live in:

    android/app/src/test/java/com/dunodoge/flowpage/core/testing/