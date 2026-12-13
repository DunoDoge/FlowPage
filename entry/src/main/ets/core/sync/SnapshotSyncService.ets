import { common } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { SnapshotStore } from '../service/SnapshotStore';
import { SyncStateDao } from '../db/SyncStateDao';
import { SyncConfigStore } from './SyncConfigStore';
import { SyncTransport } from './SyncTransport';
import { SnapshotSyncSettings } from './SnapshotSyncSettings';
import { WebDavTransport } from './WebDavTransport';

const SNAPSHOT_HEADER: string = 'FLOWPAGE-ARTICLE-';

export class SnapshotFetchResult {
  // Local snapshot path on success; empty otherwise.
  path: string = '';
  // True when a remote snapshot was expected but the download/validation
  // failed, so the caller can surface a visible hint instead of staying silent.
  failed: boolean = false;
}

// Lazy, local-first snapshot retrieval. A bookmark only downloads when it has
// no readable local snapshot, the switch is on, and the remote index (written
// by the last sync round) lists it. Existing local snapshots are never replaced.
export class SnapshotSyncService {
  static readonly REMOTE_PREFIX: string = 'snap_remote:';
  static readonly LEDGER_PREFIX: string = 'snap_ledger:';

  static remoteKey(id: string): string {
    return `${SnapshotSyncService.REMOTE_PREFIX}${id}`;
  }

  static ledgerKey(id: string): string {
    return `${SnapshotSyncService.LEDGER_PREFIX}${id}`;
  }

  static idOfRemoteKey(key: string): string {
    return key.substring(SnapshotSyncService.REMOTE_PREFIX.length);
  }

  static async tryFetch(
    context: common.Context,
    id: string,
    injected?: SyncTransport
  ): Promise<SnapshotFetchResult> {
    const result = new SnapshotFetchResult();
    if (!SnapshotSyncSettings.isEnabled(context)) {
      return result;
    }
    const stateDao = new SyncStateDao();
    const indexed = await stateDao.get(SnapshotSyncService.remoteKey(id));
    if (indexed === undefined) {
      return result;
    }
    let transport: SyncTransport | undefined = injected;
    if (transport === undefined) {
      const config = await SyncConfigStore.load(context);
      if (config === undefined || config.credentialInvalid || config.password.length === 0) {
        result.failed = true;
        return result;
      }
      transport = new WebDavTransport(config);
    }
    try {
      const response = await transport.getSnapshot(id);
      if (response.status !== 200 || response.body.length === 0 || !response.body.startsWith(SNAPSHOT_HEADER)) {
        result.failed = true;
        return result;
      }
      const path = SnapshotStore.save(context, id, response.body);
      // Record the ledger entry so the next upload round does not echo it back.
      await stateDao.set(SnapshotSyncService.ledgerKey(id), SnapshotStore.signature(context, id));
      result.path = path;
      return result;
    } catch (error) {
      hilog.warn(0x0000, 'flowpage', 'snapshot lazy fetch failed id=%{public}s', id);
      result.failed = true;
      return result;
    }
  }
}
