import localUnitTest from './LocalUnit.test';
import platformLinkTest from './PlatformLink.test';

export default function testsuite() {
  localUnitTest();
  platformLinkTest();
}
