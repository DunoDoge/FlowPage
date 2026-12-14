import { describe, beforeAll, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { normalizeUrl } from '../../../main/ets/common/UrlUtil';
import { canonicalize, detectPlatform, platformKeyOf, PlatformKind } from '../../../main/ets/common/PlatformLink';

// Shared golden vectors: contracts/url-key-vectors.json is canonical and is
// mirrored byte-for-byte into resources/rawfile/url_key_vectors.json for the
// device test package. The extension test asserts the two files are identical,
// so both sides consume one contract.
class UrlKeyVector {
  name: string = '';
  input: string = '';
  normalizeUrl: string = '';
  canonicalize: string = '';
  platformKey: string = '';
  platform: string = '';
  shortLink: boolean = false;
  intakeUrlKey: string = '';
}

class UrlKeyVectorFile {
  schema: number = 0;
  cases: UrlKeyVector[] = [];
}

let vectors: UrlKeyVector[] = [];

function platformKindName(kind: PlatformKind): string {
  if (kind === PlatformKind.BILIBILI) {
    return 'bilibili';
  }
  if (kind === PlatformKind.ZHIHU) {
    return 'zhihu';
  }
  if (kind === PlatformKind.WECHAT_MP) {
    return 'wechat-mp';
  }
  if (kind === PlatformKind.XIAOHONGSHU) {
    return 'xiaohongshu';
  }
  if (kind === PlatformKind.DOUYIN) {
    return 'douyin';
  }
  if (kind === PlatformKind.WEIBO) {
    return 'weibo';
  }
  return 'none';
}

export default function urlKeyVectorsTest() {
  describe('UrlKeyVectorsTest', () => {
    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      const context: common.Context = ability.context;
      const bytes = await context.resourceManager.getRawFileContent('url_key_vectors.json');
      const text = new util.TextDecoder('utf-8').decodeToString(bytes);
      const parsed: UrlKeyVectorFile = JSON.parse(text);
      vectors = parsed.cases;
    });

    it('loadsSharedVectorFile', 0, () => {
      expect(vectors.length > 0).assertTrue();
    });

    it('matchesNormalizeUrlAcrossAllCases', 0, () => {
      for (let i = 0; i < vectors.length; i++) {
        const vector = vectors[i];
        expect(normalizeUrl(vector.input)).assertEqual(vector.normalizeUrl);
      }
    });

    it('matchesCanonicalizeAcrossAllCases', 0, () => {
      for (let i = 0; i < vectors.length; i++) {
        const vector = vectors[i];
        expect(canonicalize(vector.input)).assertEqual(vector.canonicalize);
      }
    });

    it('matchesPlatformKeyAcrossAllCases', 0, () => {
      for (let i = 0; i < vectors.length; i++) {
        const vector = vectors[i];
        expect(platformKeyOf(vector.input)).assertEqual(vector.platformKey);
      }
    });

    it('matchesPlatformKindAcrossAllCases', 0, () => {
      for (let i = 0; i < vectors.length; i++) {
        const vector = vectors[i];
        expect(platformKindName(detectPlatform(vector.input))).assertEqual(vector.platform);
      }
    });

    it('matchesIntakeUrlKeyAcrossAllCases', 0, () => {
      for (let i = 0; i < vectors.length; i++) {
        const vector = vectors[i];
        expect(normalizeUrl(canonicalize(vector.input))).assertEqual(vector.intakeUrlKey);
      }
    });
  });
}
