// Login and visitor walls can answer HTTP 200 with a real body. Weibo's
// "Sina Visitor System" gate is the common case: the response looks like a
// success to the generic fetcher, so without this check the wall title
// overwrites the bookmark and the wall page is snapshotted as the article.
// The marker list stays deliberately small to avoid rejecting real pages.
const BLOCKED_TITLE_MARKERS: string[] = ['sina visitor system', '访问验证', '安全验证'];
const BLOCKED_HTML_MARKERS: string[] = [
  'sina visitor system',
  'passport.weibo.com/visitor',
  'visitor/genvisitor'
];

export function isBlockedPage(title: string, html: string): boolean {
  const lowerTitle = title.toLowerCase();
  for (let i = 0; i < BLOCKED_TITLE_MARKERS.length; i++) {
    if (lowerTitle.indexOf(BLOCKED_TITLE_MARKERS[i]) >= 0) {
      return true;
    }
  }
  const lowerHtml = html.toLowerCase();
  for (let i = 0; i < BLOCKED_HTML_MARKERS.length; i++) {
    if (lowerHtml.indexOf(BLOCKED_HTML_MARKERS[i]) >= 0) {
      return true;
    }
  }
  return false;
}