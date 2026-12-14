import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { BookmarkSort, normalizeSort } from '../model/BookmarkQuery';

const SETTINGS_NAME: string = 'flowpage_settings';
const KEY_SORT: string = 'stream_sort';

// Sort choice is a local view preference: it survives restarts and component
// rebuilds but never enters WebDAV sync. Unknown or missing values fall back to
// the historical newest-first order.
@ObservedV2
export class StreamSortSettings {
  private static instance: StreamSortSettings | undefined = undefined;

  static get shared(): StreamSortSettings {
    if (StreamSortSettings.instance === undefined) {
      StreamSortSettings.instance = new StreamSortSettings();
    }
    return StreamSortSettings.instance;
  }

  @Trace sort: number = BookmarkSort.CREATED_DESC;
  private loaded: boolean = false;

  load(context: common.Context): void {
    if (this.loaded) {
      return;
    }
    this.loaded = true;
    try {
      const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
      const value = store.getSync(KEY_SORT, BookmarkSort.CREATED_DESC);
      this.sort = normalizeSort(typeof value === 'number' ? value : -1);
    } catch (error) {
      this.sort = BookmarkSort.CREATED_DESC;
    }
  }

  setSort(context: common.Context, value: number): void {
    this.sort = normalizeSort(value);
    try {
      const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
      store.putSync(KEY_SORT, this.sort);
      store.flush().catch(() => {});
    } catch (error) {
      return;
    }
  }

}
