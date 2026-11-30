import { describe, it, expect } from '@ohos/hypium';
import { isBlockedPage } from '../main/ets/common/BlockedPage';

export default function blockedPageTest() {
  describe('BlockedPageTest', () => {
    it('flagsWeiboVisitorWall', 0, () => {
      expect(isBlockedPage('Sina Visitor System', '<html><body>gate</body></html>')).assertTrue();
      expect(isBlockedPage('', '<script src="https://passport.weibo.com/visitor/visitor"></script>'))
        .assertTrue();
      expect(isBlockedPage('随便看看', 'href="/visitor/genvisitor"')).assertTrue();
    });

    it('flagsGenericVerificationWalls', 0, () => {
      expect(isBlockedPage('安全验证', '<html></html>')).assertTrue();
      expect(isBlockedPage('访问验证 - 某站', '<html></html>')).assertTrue();
    });

    it('keepsRealPages', 0, () => {
      expect(isBlockedPage('某条微博 - 微博', '<html><body>正文</body></html>')).assertFalse();
      expect(isBlockedPage('', '')).assertFalse();
      expect(isBlockedPage('知乎 - 有问题，就会有答案', '<html></html>')).assertFalse();
    });
  });
}