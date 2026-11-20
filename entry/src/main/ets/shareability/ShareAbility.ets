import { ShareExtensionAbility, UIExtensionContentSession, Want } from '@kit.AbilityKit';
import { systemShare } from '@kit.ShareKit';
import { BusinessError } from '@kit.BasicServicesKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { extractFirstUrl } from '../common/UrlUtil';
import { AppState } from '../common/AppState';
import { platformFailure } from '../common/PlatformError';

const DOMAIN = 0x0000;

// Single-link intake only: bookmark HTML files are received by EntryAbility
// directly (share panel starts it via its sendData skill), not routed through
// this extension.
export default class ShareAbility extends ShareExtensionAbility {
  onSessionCreate(want: Want, session: UIExtensionContentSession): void {
    AppState.shared.shareSession = session;
    systemShare.getSharedData(want).then((data: systemShare.SharedData) => {
      const records = data.getRecords();
      let sharedUrl = '';
      let sharedTitle = '';
      for (let i = 0; i < records.length; i++) {
        const record = records[i];
        if (sharedTitle.length === 0 && record.title !== undefined) {
          sharedTitle = record.title;
        }
        if (sharedUrl.length === 0 && record.content !== undefined) {
          sharedUrl = extractFirstUrl(record.content);
        }
        if (sharedUrl.length === 0 && record.uri !== undefined) {
          sharedUrl = extractFirstUrl(record.uri);
        }
      }
      AppStorage.setOrCreate('shared_url', sharedUrl);
      AppStorage.setOrCreate('shared_title', sharedTitle);
      session.loadContent('pages/SharePage');
    }).catch((error: BusinessError) => {
      // Official detail-page sample: abort the session instead of loading an
      // unusable empty form the user cannot submit.
      const failure = platformFailure(error);
      hilog.error(DOMAIN, 'flowpage', 'getSharedData failed code=%{public}d message=%{public}s',
        failure.code, failure.message);
      session.terminateSelf().catch(() => {});
    });
  }
}
