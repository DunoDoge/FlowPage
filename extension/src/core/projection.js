// Browser-side field projection. A bookmark that crosses into the browser and
// back must not claim to own app-only fields, so uploads carry exactly the
// browser-expressible set (design D7). Everything else is left to App defaults.

export const EXT_DEVICE_PREFIX = 'ext:';

export function isExtensionDevice(deviceId) {
  return typeof deviceId === 'string' && deviceId.indexOf(EXT_DEVICE_PREFIX) === 0;
}

export function bookmarkUploadRecord(fields) {
  return {
    schema: 3,
    id: fields.id,
    url: fields.url,
    title: fields.title,
    folderId: fields.folderId,
    createdAt: fields.createdAt,
    updatedAt: fields.updatedAt,
    rev: fields.rev,
    deviceId: fields.deviceId
  };
}

export function folderUploadRecord(fields) {
  return {
    schema: 2,
    id: fields.id,
    parentId: fields.parentId,
    name: fields.name,
    position: fields.position,
    kind: fields.kind,
    createdAt: fields.createdAt,
    updatedAt: fields.updatedAt,
    rev: fields.rev,
    deviceId: fields.deviceId
  };
}

export const BOOKMARK_UPLOAD_KEYS = [
  'schema', 'id', 'url', 'title', 'folderId', 'createdAt', 'updatedAt', 'rev', 'deviceId'
];
