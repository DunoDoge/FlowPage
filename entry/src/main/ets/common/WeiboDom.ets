// Weibo renders its detail page in JS behind a visitor gate, so the raw HTML
// is a shell and container guessing from it is unreliable. The text probe runs
// inside the rendered page to read the post body; the chrome-line filter then
// runs here on the returned text so nav / hot list / video controls never
// become article text. When no post container exists the caller must treat the
// run as failed rather than snapshot the whole page.
const CHROME_EXACT: string[] = [
  '登录', '注册', '推荐', '热门推荐', '热门榜单', '微博热搜', '我的', '热搜',
  '文娱', '社会', '科技', '生活', '体育', 'ACG', '同城', '返回', '公开', '/',
  'Video Player is loading.', 'Loaded: 0%', 'This is a modal window.',
  'Beginning of dialog window. Escape will cancel and close the window.',
  'End of dialog window.', '按住画面可移动小窗'
];
const CHROME_PREFIX: string[] = [
  'Current Time ', 'Duration ', 'TextColor ', 'Opacity ', 'Caption Area ',
  'Font Size ', '抱歉，该昵称目前不存在'
];

export function weiboPostTextScript(): string {
  return `(function(){
    var sels=['[node-type="feed_list_content_full"]','[node-type="feed_list_content"]','.weibo-text','.WB_text'];
    var best='';
    for(var i=0;i<sels.length;i++){
      var nodes=document.querySelectorAll(sels[i]);
      for(var j=0;j<nodes.length;j++){
        var t=(nodes[j].innerText||'').trim();
        if(t.length>best.length)best=t;
      }
    }
    return best;
  })()`;
}

export function cleanWeiboPostText(text: string): string {
  if (text.length === 0) {
    return '';
  }
  const normalized = text.split('\r\n').join('\n').split('\r').join('\n');
  const lines = normalized.split('\n');
  const kept: string[] = [];
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i].trim();
    if (line.length === 0 || isChromeLine(line)) {
      continue;
    }
    kept.push(line);
  }
  return kept.join('\n');
}

function isChromeLine(line: string): boolean {
  for (let i = 0; i < CHROME_EXACT.length; i++) {
    if (line === CHROME_EXACT[i]) {
      return true;
    }
  }
  for (let i = 0; i < CHROME_PREFIX.length; i++) {
    if (line.indexOf(CHROME_PREFIX[i]) === 0) {
      return true;
    }
  }
  return false;
}