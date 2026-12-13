import { describe, it, expect, beforeAll, afterAll } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { RailSettings } from '../../../main/ets/common/RailSettings';

const SETTINGS_NAME: string = 'flowpage_settings';
const KEY_SMART: string = 'rail_smart_collapsed';
const KEY_FOLDERS: string = 'rail_folders_collapsed';
const KEY_TAGS: string = 'rail_tags_collapsed';

function storeOf(context: common.Context): preferences.Preferences {
  return preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
}

function deleteRailKeys(store: preferences.Preferences): void {
  store.deleteSync(KEY_SMART);
  store.deleteSync(KEY_FOLDERS);
  store.deleteSync(KEY_TAGS);
}

export default function railSettingsTest() {
  describe('RailSettingsTest', () => {
    let context: common.Context | undefined = undefined;
    let origSmart: boolean = false;
    let origFolders: boolean = false;
    let origTags: boolean = false;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      const store = storeOf(context);
      const smart = store.getSync(KEY_SMART, false);
      const folders = store.getSync(KEY_FOLDERS, false);
      const tags = store.getSync(KEY_TAGS, false);
      origSmart = typeof smart === 'boolean' ? smart : false;
      origFolders = typeof folders === 'boolean' ? folders : false;
      origTags = typeof tags === 'boolean' ? tags : false;
    });

    afterAll(async () => {
      // Only the three rail keys written by this suite are restored; other
      // flowpage_settings keys are never touched.
      if (context === undefined) {
        return;
      }
      const store = storeOf(context);
      store.putSync(KEY_SMART, origSmart);
      store.putSync(KEY_FOLDERS, origFolders);
      store.putSync(KEY_TAGS, origTags);
      await store.flush();
    });

    it('missingKeysDefaultToAllExpanded', 0, () => {
      expect(context !== undefined).assertTrue();
      if (context === undefined) {
        return;
      }
      deleteRailKeys(storeOf(context));
      const fresh = new RailSettings();
      fresh.load(context);
      expect(fresh.smartCollapsed).assertFalse();
      expect(fresh.foldersCollapsed).assertFalse();
      expect(fresh.tagsCollapsed).assertFalse();
    });

    it('toggleWritesThroughAndReloadKeepsCollapsed', 0, () => {
      expect(context !== undefined).assertTrue();
      if (context === undefined) {
        return;
      }
      deleteRailKeys(storeOf(context));
      const first = new RailSettings();
      first.load(context);
      first.toggleSmart(context);
      first.toggleFolders(context);
      first.toggleTags(context);
      const reloaded = new RailSettings();
      reloaded.load(context);
      expect(reloaded.smartCollapsed).assertTrue();
      expect(reloaded.foldersCollapsed).assertTrue();
      expect(reloaded.tagsCollapsed).assertTrue();
    });

    it('roundTripRestoresDefaults', 0, () => {
      expect(context !== undefined).assertTrue();
      if (context === undefined) {
        return;
      }
      const store = storeOf(context);
      store.putSync(KEY_SMART, true);
      store.putSync(KEY_FOLDERS, true);
      store.putSync(KEY_TAGS, true);
      const first = new RailSettings();
      first.load(context);
      expect(first.smartCollapsed).assertTrue();
      expect(first.foldersCollapsed).assertTrue();
      expect(first.tagsCollapsed).assertTrue();
      first.toggleSmart(context);
      first.toggleFolders(context);
      first.toggleTags(context);
      expect(first.smartCollapsed).assertFalse();
      expect(first.foldersCollapsed).assertFalse();
      expect(first.tagsCollapsed).assertFalse();
      const reloaded = new RailSettings();
      reloaded.load(context);
      expect(reloaded.smartCollapsed).assertFalse();
      expect(reloaded.foldersCollapsed).assertFalse();
      expect(reloaded.tagsCollapsed).assertFalse();
    });
  });
}
