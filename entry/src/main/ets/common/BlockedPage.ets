// Login and visitor walls can answer HTTP 200 with a real body. Weibo's
// "Sina Visitor System" gate is the common case: the response looks like a
// success to the generic fetcher, so without this check the wall title
// overwrites the bookmark and the wall page is snapshotted as the article.
// XHS's security page is the same shape: the note page redirects to a 200
// shell whose only content is "open in the app". Douyin's share error shell
// is the same family: a 200 page whose title is the generic slogan and whose
// body says "open in the app". The marker list stays deliberately small to
// avoid rejecting real pages.
const BLOCKED_TITLE_MARKERS: string[] = ['sina visitor system', '访问验证', '安全验证', '在抖音记录美好生活'];
const BLOCKED_HTML_MARKERS: string[] = [
  'sina visitor system',
  'passport.weibo.com/visitor',
  'visitor/genvisitor',
  'xhs_sec_server',
  '当前内容仅支持在小红书 app 内查看',
  '请尝试在抖音内观看'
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