import { Want } from '@kit.AbilityKit';
import { AppState } from './AppState';
import { appUriOf } from './PlatformLink';

// Scheme-first external open shared by the detail pane and the reading layer:
// platform links try their native app first, then fall back to the https
// system chooser. Empty appUriOf (e.g. WeChat MP, which has no scheme) skips
// straight to https; a missing context or a double failure lands on the toast.
export function openExternal(url: string): void {
  const context = AppState.shared.abilityContext;
  if (context === undefined) {
    AppState.shared.toast('没有找到可打开它的应用');
    return;
  }
  const want: Want = {
    action: 'ohos.want.action.viewData',
    uri: url
  };
  const nativeUri = appUriOf(url);
  if (nativeUri.length > 0) {
    const nativeWant: Want = {
      action: 'ohos.want.action.viewData',
      uri: nativeUri
    };
    context.startAbility(nativeWant).catch(() => {
      context.startAbility(want).catch(() => {
        AppState.shared.toast('没有找到可打开它的应用');
      });
    });
    return;
  }
  context.startAbility(want).catch(() => {
    AppState.shared.toast('没有找到可打开它的应用');
  });
}
