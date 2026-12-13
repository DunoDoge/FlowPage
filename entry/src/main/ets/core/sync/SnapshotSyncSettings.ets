import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';

const SETTINGS_NAME: string = 'flowpage_settings';
const SNAPSHOT_SYNC_KEY: string = 'sync_snapshots';

// Opt-in snapshot sync. Default off keeps the pre-existing zero-snapshot
// traffic behaviour. Lives beside auto_snapshot in the settings store; the
// engine reads it once per round and the SyncPage toggle writes it.
export class SnapshotSyncSettings {
  static isEnabled(context: common.Context): boolean {
    try {
      const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
      const value = store.getSync(SNAPSHOT_SYNC_KEY, false);
      return typeof value === 'boolean' ? value : false;
    } catch (error) {
      return false;
    }
  }

  static setEnabled(context: common.Context, enabled: boolean): void {
    const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
    store.putSync(SNAPSHOT_SYNC_KEY, enabled);
    store.flush().catch(() => {});
  }
}
