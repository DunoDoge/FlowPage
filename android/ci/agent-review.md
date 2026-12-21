# PR Agent review rules (task 15.7 / design D26)

Automated Agent review is a **first-pass screen only**; its pass never replaces human sign-off on
critical paths (release, privacy, signing, migration). Reviewers apply the checks below to every PR
that touches `android/`.

## 1. Security
- No secrets in code, docs, tests, fixtures or CI files: keystore/`*.jks`, passwords, tokens,
  `Authorization` values, WebDAV credentials. Signing material is injected only via
  environment / CI secret (never committed).
- No new network/upload channel in the diagnostics layer; diagnostics must stay local, bounded, and
  limited to the four allowed fields (result, duration, error category, request count).
- Credentials only in Android Keystore (ciphertext + IV + keyVersion + alias); never logged, never in
  Room/DataStore/fixtures/share payloads. `CredentialMaterial.toString()` stays redacted.
- Release stays HTTPS-only (`network_security_config` base `cleartextTrafficPermitted="false"`);
  debug-only cleartext is limited to controlled local hosts.
- Backups stay disabled (`android:allowBackup="false"`); no implicit device-migration promise.

## 2. Rules / build integrity
- No dynamic dependency versions (`+`, `latest.*`, ranges); version catalog, lockfiles and
  `gradle/verification-metadata.xml` updated together with any dependency change.
- Release keeps R8 minify + resource shrinking; keep rules stay minimal and evidence-based — a PR
  that disables minify/`isShrinkResources`, loosens lint, or broadens keep rules needs justification.
- No test doubles / debug backdoors / fake services compiled into `main`; they belong in
  `src/sharedTest` or `src/test` / `src/androidTest` only.

## 3. Contract-drift
- Changes to `core/contracts`, `core/model`, wire DTOs or golden fixtures are reviewed against the
  owning contract docs (`docs/contracts.md`, `docs/webdav-contract.md`, `docs/error-model.md`).
  Adding methods is preferred over changing existing semantics.
- Serialization/DTO changes update the shared golden fixtures and both serialization + sync tests.

## 4. Test-faking / test-integrity
- No deleted or `@Ignore`d tests to make a gate pass; no assertions weakened to vacuous checks.
- New production behavior ships with JVM tests; Room/migration/permission/share/back behavior with
  device tests (run locally).
- Gate results must come from real command output, not self-reported "all green".

## Gate facts reviewers rely on
- `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` (debug gate)
- `./gradlew :app:lintRelease :app:testReleaseUnitTest :app:assembleRelease` (release gate)
- `./gradlew verifyReleaseCompliance` (licenses + signing + sensitive diagnostics + no debug artifacts)
- Canary grep: tests must assert no canary secret/URL leaks (see `DiagnosticsCanaryTest`).
- Forbidden-term grep on docs: Android-only vocabulary (no other mobile-platform terminology).