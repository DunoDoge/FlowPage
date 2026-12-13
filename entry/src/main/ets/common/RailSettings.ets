import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';

const SETTINGS_NAME: string = 'flowpage_settings';

// Docked rail section collapse flags. Local-only preference (never synced):
// a collapse only reclaims rail space for the user who set it. Write-through
// toggles keep the store authoritative across restarts; read failures fall
// back to all-expanded, which matches the pre-change rail.
@ObservedV2
export class RailSettings {
  private static instance: RailSettings | undefined = undefined;

  static get shared(): RailSettings {
    if (RailSettings.instance === undefined) {
      RailSettings.instance = new RailSettings();
    }
    return RailSettings.instance;
  }

  @Trace smartCollapsed: boolean = false;
  @Trace foldersCollapsed: boolean = false;
  @Trace tagsCollapsed: boolean = false;
  private loaded: boolean = false;

  load(context: common.Context): void {
    if (this.loaded) {
      return;
    }
    this.loaded = true;
    try {
      const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
      const smart = store.getSync('rail_smart_collapsed', false);
      const folders = store.getSync('rail_folders_collapsed', false);
      const tags = store.getSync('rail_tags_collapsed', false);
      this.smartCollapsed = typeof smart === 'boolean' ? smart : false;
      this.foldersCollapsed = typeof folders === 'boolean' ? folders : false;
      this.tagsCollapsed = typeof tags === 'boolean' ? tags : false;
    } catch (error) {
      this.smartCollapsed = false;
      this.foldersCollapsed = false;
      this.tagsCollapsed = false;
    }
  }

  toggleSmart(context: common.Context): void {
    this.smartCollapsed = !this.smartCollapsed;
    this.persist(context);
  }

  toggleFolders(context: common.Context): void {
    this.foldersCollapsed = !this.foldersCollapsed;
    this.persist(context);
  }

  toggleTags(context: common.Context): void {
    this.tagsCollapsed = !this.tagsCollapsed;
    this.persist(context);
  }

  private persist(context: common.Context): void {
    try {
      const store = preferences.getPreferencesSync(context, { name: SETTINGS_NAME });
      store.putSync('rail_smart_collapsed', this.smartCollapsed);
      store.putSync('rail_folders_collapsed', this.foldersCollapsed);
      store.putSync('rail_tags_collapsed', this.tagsCollapsed);
      store.flush().catch(() => {});
    } catch (error) {
      return;
    }
  }
}
