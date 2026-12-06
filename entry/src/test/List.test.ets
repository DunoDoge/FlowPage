import localUnitTest from './LocalUnit.test';
import platformLinkTest from './PlatformLink.test';
import blockedPageTest from './BlockedPage.test';
import xhsNoteTest from './XhsNote.test';

export default function testsuite() {
  localUnitTest();
  platformLinkTest();
  blockedPageTest();
  xhsNoteTest();
}
