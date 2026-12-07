import localUnitTest from './LocalUnit.test';
import platformLinkTest from './PlatformLink.test';
import blockedPageTest from './BlockedPage.test';
import xhsNoteTest from './XhsNote.test';
import bilibiliOpusTest from './BilibiliOpus.test';
import bilibiliMetadataTest from './BilibiliMetadata.test';

export default function testsuite() {
  localUnitTest();
  platformLinkTest();
  blockedPageTest();
  xhsNoteTest();
  bilibiliOpusTest();
  bilibiliMetadataTest();
}
