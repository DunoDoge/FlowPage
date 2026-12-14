import { Bookmark } from '../../model/Bookmark';

// Records uploaded by the browser extension carry this deviceId prefix. The
// extension mirrors only browser-expressible fields (url/title/folderId and
// timestamps); every other field is app-only and a browser round-trip must not
// wipe it. See openspec/changes/browser-bookmark-sync/design.md D7.
export const EXT_DEVICE_PREFIX: string = 'ext:';

export function isExtensionDevice(deviceId: string): boolean {
  return deviceId.indexOf(EXT_DEVICE_PREFIX) === 0;
}

// True means the incoming remote record wins a url_key collision. The tie goes
// to the remote record: two clients that created the same URL in the same
// millisecond must still converge on one survivor instead of tombstoning each
// other on alternating rounds. See design D6.
export function remoteWinsUrlKeyCollision(localUpdatedAt: number, remoteUpdatedAt: number): boolean {
  return remoteUpdatedAt >= localUpdatedAt;
}

// Snapshot fields are never serialized in SyncRecord. A converging merge must
// explicitly inherit the row that still owns the snapshot file, or the winner
// would point at nothing.
export function carrySnapshotFields(target: Bookmark, source: Bookmark): void {
  if (source.snapshotPath.length === 0) {
    return;
  }
  target.snapshotPath = source.snapshotPath;
  target.snapshotStatus = source.snapshotStatus;
  target.snapshotAt = source.snapshotAt;
}

// Merge the app-only fields of an existing local row onto an incoming extension
// record. The extension never transmits these, so applying its defaults would
// silently un-read, un-star or un-tag the bookmark in the app.
export function carryExtensionLocalFields(target: Bookmark, existing: Bookmark): void {
  target.description = existing.description;
  target.siteName = existing.siteName;
  target.faviconUrl = existing.faviconUrl;
  target.coverUrl = existing.coverUrl;
  target.note = existing.note;
  target.excerpt = existing.excerpt;
  target.tags = existing.tags.slice();
  target.readState = existing.readState;
  target.readAt = existing.readAt;
  target.starred = existing.starred;
  target.archived = existing.archived;
  target.source = existing.source;
  target.linkStatus = existing.linkStatus;
  target.linkCheckedAt = existing.linkCheckedAt;
  target.rebuildSearch();
}
