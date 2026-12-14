// One browser profile is one device. The 'ext:' prefix tells the app that
// this peer can only express browser-able fields (design D7).

import { EXT_DEVICE_PREFIX, isExtensionDevice } from './projection.js';

export const DEVICE_KEY = 'deviceId';

export function newDeviceId() {
  return `${EXT_DEVICE_PREFIX}${globalThis.crypto.randomUUID()}`;
}

export async function ensureDeviceId(ledger) {
  const existing = await ledger.getMeta(DEVICE_KEY);
  if (typeof existing === 'string' && isExtensionDevice(existing)) {
    return existing;
  }
  const created = newDeviceId();
  await ledger.setMeta(DEVICE_KEY, created);
  return created;
}
