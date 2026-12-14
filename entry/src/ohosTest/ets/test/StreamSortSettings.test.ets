import { describe, it, expect, beforeAll, afterAll } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { StreamSortSettings } from '../../../main/ets/common/StreamSortSettings';
import { BookmarkSort } from '../../../main/ets/model/BookmarkQuery';

const SETTINGS_NAME: string = 'flowpage_settings';
const KEY_SORT: string = 'stream_sort';

function storeOf(context: common.Context): preferences.Preferences {
  return preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
}

export default function streamSortSettingsTest() {
  describe('StreamSortSettingsTest', () => {
    let context: common.Context | undefined = undefined;
    let original: number = BookmarkSort.CREATED_DESC;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      const raw = storeOf(context).getSync(KEY_SORT, BookmarkSort.CREATED_DESC);
      original = typeof raw === 'number' ? raw : BookmarkSort.CREATED_DESC;
    });

    afterAll(async () => {
      if (context === undefined) {
        return;
      }
      const store = storeOf(context);
      store.putSync(KEY_SORT, original);
      await store.flush();
    });

    it('missingKeyDefaultsToNewestFirst', 0, () => {
      expect(context !== undefined).assertTrue();
      if (context === undefined) {
        return;
      }
      storeOf(context).deleteSync(KEY_SORT);
      const fresh = new StreamSortSettings();
      fresh.load(context);
      expect(fresh.sort).assertEqual(BookmarkSort.CREATED_DESC);
    });

    it('writesThroughAndReloadKeepsChoice', 0, () => {
      expect(context !== undefined).assertTrue();
      if (context === undefined) {
        return;
      }
      storeOf(context).deleteSync(KEY_SORT);
      const first = new StreamSortSettings();
      first.load(context);
      first.setSort(context, BookmarkSort.TITLE_ASC);
      const reloaded = new StreamSortSettings();
      reloaded.load(context);
      expect(reloaded.sort).assertEqual(BookmarkSort.TITLE_ASC);
    });

    it('rejectsUnknownValue', 0, () => {
      expect(context !== undefined).assertTrue();
      if (context === undefined) {
        return;
      }
      const store = storeOf(context);
      store.putSync(KEY_SORT, 99);
      const fresh = new StreamSortSettings();
      fresh.load(context);
      expect(fresh.sort).assertEqual(BookmarkSort.CREATED_DESC);
    });
  });
}
