import { describe, it, expect } from '@ohos/hypium';
import {
  CARD_FIELD_SEPARATOR,
  cardLineOf,
  cardTitleOf,
  parseCardLine,
  parseCardLines
} from '../main/ets/common/CardFormat';
import { HighlightSegment, highlightSegments } from '../main/ets/common/Highlight';
import { splitIntoChunks } from '../main/ets/common/TextUtil';
import { ArticleBlock, ArticleBlockType, ArticleDocument } from '../main/ets/model/Article';
import { ArticleCodec } from '../main/ets/core/service/ArticleCodec';
import { ArticleExtractor } from '../main/ets/core/parser/ArticleExtractor';
import { readerProgressRatio } from '../main/ets/common/ReaderProgress';
import { cleanWeiboPostText, isMeaningfulPostText, weiboPostBodyScript } from '../main/ets/common/WeiboDom';
import { Limits } from '../main/ets/common/Constants';

function joinedSegments(segments: HighlightSegment[]): string {
  let joined = '';
  for (let i = 0; i < segments.length; i++) {
    joined = joined + segments[i].text;
  }
  return joined;
}

function repeatedText(chunk: string, times: number): string {
  let text = '';
  for (let i = 0; i < times; i++) {
    text = text + chunk;
  }
  return text;
}

export default function localUnitTest() {
  describe('LocalUnitTest', () => {
    it('encodesCardLineWithSeparatorSafeTitle', 0, () => {
      const line = cardLineOf('标\u0001题\n第二行', 'example.com', 'id-1');
      expect(line.indexOf(CARD_FIELD_SEPARATOR)).assertLarger(0);
      expect(line.indexOf('\u0001')).assertEqual(-1);
      expect(line.indexOf('\n')).assertEqual(-1);
      const parsed = parseCardLine(line);
      expect(parsed === undefined).assertFalse();
      if (parsed !== undefined) {
        expect(parsed.title).assertEqual('标 题 第二行');
        expect(parsed.domain).assertEqual('example.com');
        expect(parsed.id).assertEqual('id-1');
      }
      expect(cardTitleOf('a\r\nb')).assertEqual('a  b');
    });

    it('parsesMultipleCardLinesAndSkipsBrokenOnes', 0, () => {
      const raw = `${cardLineOf('甲', 'a.com', '1')}\nbroken\n${cardLineOf('乙', 'b.com', '2')}`;
      const items = parseCardLines(raw);
      expect(items.length).assertEqual(2);
      expect(items[0].id).assertEqual('1');
      expect(items[1].title).assertEqual('乙');
      expect(parseCardLines('').length).assertEqual(0);
      expect(parseCardLine('only-one-field') === undefined).assertTrue();
      const percentTitle = parseCardLine(cardLineOf('甲%01乙', 'a.com', '3'));
      expect(percentTitle === undefined).assertFalse();
      if (percentTitle !== undefined) {
        expect(percentTitle.title).assertEqual('甲%01乙');
      }
    });

    it('highlightsKeywordsCaseInsensitively', 0, () => {
      const first = highlightSegments('HarmonyOS harm', 'HARM');
      expect(joinedSegments(first)).assertEqual('HarmonyOS harm');
      let matched = 0;
      for (let i = 0; i < first.length; i++) {
        if (first[i].matched) {
          matched = matched + 1;
        }
      }
      expect(matched).assertEqual(2);
      expect(highlightSegments('', 'x').length).assertEqual(0);
      expect(highlightSegments('abc', '  ').length).assertEqual(1);
    });

    it('splitsTextIntoChunksWithoutDroppingContent', 0, () => {
      const chunks = splitIntoChunks('第一段\n\n第二段', 100);
      expect(chunks.length).assertEqual(1);
      expect(chunks[0].indexOf('第一段')).assertEqual(0);
      expect(chunks[0].indexOf('第二段')).assertLarger(0);
      const long = splitIntoChunks('aaaaaaaaaaaaaaaaaaaaaaaaa', 10);
      expect(long.length).assertEqual(3);
      expect(long[0].length).assertEqual(10);
      expect(long[2].length).assertEqual(5);
    });

    it('roundTripsStructuredArticleCodec', 0, () => {
      const document = new ArticleDocument();
      document.blocks = [
        ArticleBlock.of(ArticleBlockType.HEADING, 2, '小标题'),
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, '第一段 & 第二段'),
        ArticleBlock.of(ArticleBlockType.QUOTE, 0, '一句引用'),
        ArticleBlock.of(ArticleBlockType.LIST_ITEM, 0, '条目一'),
        ArticleBlock.of(ArticleBlockType.CODE, 0, 'let a = 1;\t// tab\nlet b = 2;\\path')
      ];
      const encoded = ArticleCodec.encode(document);
      const decoded = ArticleCodec.decode(encoded);
      expect(decoded.blocks.length).assertEqual(5);
      expect(decoded.blocks[0].type).assertEqual(ArticleBlockType.HEADING);
      expect(decoded.blocks[0].level).assertEqual(2);
      expect(decoded.blocks[2].type).assertEqual(ArticleBlockType.QUOTE);
      expect(decoded.blocks[4].text).assertEqual('let a = 1;\t// tab\nlet b = 2;\\path');
      const legacy = ArticleCodec.decode('第一段\n\n第二段');
      expect(legacy.blocks.length).assertEqual(2);
      expect(legacy.blocks[1].text).assertEqual('第二段');
    });

    it('excludesVideoBlocksFromTextMetrics', 0, () => {
      const document = new ArticleDocument();
      document.blocks = [
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, '前段'),
        ArticleBlock.video('platform:bilibili',
          'https://player.bilibili.com/player.html?bvid=BV1xx411c7mD&page=2',
          'BV1xx411c7mD', 'https://i0.hdslb.com/bfs/archive/cover.jpg', '视频标题', 315),
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, '后段')
      ];
      expect(document.charCount()).assertEqual(4);
      expect(document.plainText()).assertEqual('前段\n\n后段');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('platform:bilibili');
      expect(document.blocks[1].videoVid).assertEqual('BV1xx411c7mD');
      expect(document.blocks[1].videoCover).assertEqual('https://i0.hdslb.com/bfs/archive/cover.jpg');
      expect(document.blocks[1].videoTitle).assertEqual('视频标题');
      expect(document.blocks[1].videoDuration).assertEqual(315);
    });

    it('keepsVideoBlocksInsideTruncatedWindow', 0, () => {
      const document = new ArticleDocument();
      document.blocks = [
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, 'abcdef'),
        ArticleBlock.video('platform:bilibili',
          'https://player.bilibili.com/player.html?bvid=BV1xx411c7mD',
          'BV1xx411c7mD', '', '标题', 0),
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, 'ghijkl')
      ];
      document.truncate(8);
      expect(document.blocks.length).assertEqual(3);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[2].text).assertEqual('gh');
      expect(document.charCount()).assertEqual(8);
    });

    it('roundTripsVideoBlocksThroughCodecV4', 0, () => {
      const document = new ArticleDocument();
      document.blocks = [
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, '前段'),
        ArticleBlock.video('platform:bilibili',
          'https://player.bilibili.com/player.html?bvid=BV1xx411c7mD&page=2',
          'BV1xx411c7mD', 'https://i0.hdslb.com/bfs/archive/cover.jpg', '标题\t含制表', 315,
          '简介第一行\n简介\t第二行\\path'),
        ArticleBlock.image('https://example.com/a.png', '替代', 640, 480),
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, '后段')
      ];
      const encoded = ArticleCodec.encode(document);
      expect(encoded.indexOf('FLOWPAGE-ARTICLE-4')).assertEqual(0);
      const decoded = ArticleCodec.decode(encoded);
      expect(decoded.blocks.length).assertEqual(4);
      expect(decoded.blocks[0].text).assertEqual('前段');
      expect(decoded.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(decoded.blocks[1].videoPlatform).assertEqual('platform:bilibili');
      expect(decoded.blocks[1].videoPageUrl)
        .assertEqual('https://player.bilibili.com/player.html?bvid=BV1xx411c7mD&page=2');
      expect(decoded.blocks[1].videoVid).assertEqual('BV1xx411c7mD');
      expect(decoded.blocks[1].videoCover).assertEqual('https://i0.hdslb.com/bfs/archive/cover.jpg');
      expect(decoded.blocks[1].videoTitle).assertEqual('标题\t含制表');
      expect(decoded.blocks[1].videoDuration).assertEqual(315);
      expect(decoded.blocks[1].videoDesc).assertEqual('简介第一行\n简介\t第二行\\path');
      expect(decoded.blocks[2].type).assertEqual(ArticleBlockType.IMAGE);
      expect(decoded.blocks[3].text).assertEqual('后段');
      const dropped = ArticleCodec.decode(
        'FLOWPAGE-ARTICLE-4\nvideo\tplatform:bilibili\t\tBV1xx\tcover\ttitle\t10\np\t正文');
      expect(dropped.blocks.length).assertEqual(1);
      expect(dropped.blocks[0].text).assertEqual('正文');
    });

    it('readsLegacySevenFieldVideoLinesWithEmptyDesc', 0, () => {
      const decoded = ArticleCodec.decode(
        'FLOWPAGE-ARTICLE-4\nvideo\tplatform:bilibili\t' +
        'https://player.bilibili.com/player.html?bvid=BV1xx411c7mD\tBV1xx411c7mD\t' +
        'https://i0.hdslb.com/bfs/archive/cover.jpg\t视频标题\t315\np\t正文');
      expect(decoded.blocks.length).assertEqual(2);
      expect(decoded.blocks[0].type).assertEqual(ArticleBlockType.VIDEO);
      expect(decoded.blocks[0].videoTitle).assertEqual('视频标题');
      expect(decoded.blocks[0].videoDuration).assertEqual(315);
      expect(decoded.blocks[0].videoDesc).assertEqual('');
      expect(decoded.blocks[1].text).assertEqual('正文');
    });

    it('readsLegacyV3SnapshotWithoutVideoRows', 0, () => {
      const decoded = ArticleCodec.decode(
        'FLOWPAGE-ARTICLE-3\np\t第一段\nimg\thttps://example.com/a.png\t替代\t100\t80\nq\t引用');
      expect(decoded.blocks.length).assertEqual(3);
      expect(decoded.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
      expect(decoded.blocks[2].type).assertEqual(ArticleBlockType.QUOTE);
      expect(decoded.plainText()).assertEqual('第一段\n\n引用');
    });

    it('extractsVideoBlocksFromEmbedIframesWithoutContentLeak', 0, () => {
      const html = '<article><p>前文</p>' +
        '<iframe src="https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7&page=2&autoplay=0" ' +
        'scrolling="no">您的浏览器不支持 iframe 标签</iframe>' +
        '<iframe src="https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7&page=2&danmaku=0">重复嵌入</iframe>' +
        '<p>后文</p>' +
        '<iframe src="https://weibo.com/tv/show/1034:4900000000000000?from=feed">weibo fallback</iframe>' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      expect(document.blocks.length).assertEqual(4);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('前文');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('platform:bilibili');
      expect(document.blocks[1].videoVid).assertEqual('BV1GJ411x7h7');
      expect(document.blocks[1].videoPageUrl)
        .assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7&page=2');
      expect(document.blocks[2].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[2].text).assertEqual('后文');
      expect(document.blocks[3].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[3].videoPlatform).assertEqual('platform:weibo');
      expect(document.blocks[3].videoVid).assertEqual('1034:4900000000000000');
      expect(document.blocks[3].videoPageUrl)
        .assertEqual('https://weibo.com/tv/show/1034:4900000000000000');
      const plain = document.plainText();
      expect(plain.indexOf('iframe 标签')).assertEqual(-1);
      expect(plain.indexOf('重复嵌入')).assertEqual(-1);
      expect(plain.indexOf('weibo fallback')).assertEqual(-1);
      expect(plain).assertEqual('前文\n\n后文');
    });

    it('extractsWeChatVideoPosterAndIframeCards', 0, () => {
      const html = '<div class="rich_media_content" id="js_content"><p>视频正文。</p>' +
        '<img class="img_video_iframe" src="https://inews.gtimg.com/poster/640" ' +
        'data-src="https://v.qq.com/iframe/player.html?vid=n0681fdc6ij&amp;auto=0">' +
        '<iframe class="video_iframe" data-src="https://v.qq.com/txp/iframe/player.html?vid=m3552f8gxet&auto=0" ' +
        'data-cover="https://inews.gtimg.com/cover/640">wechat fallback</iframe></div>';
      const document = ArticleExtractor.extract(html);
      expect(document.blocks.length).assertEqual(3);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('');
      expect(document.blocks[1].videoVid).assertEqual('n0681fdc6ij');
      expect(document.blocks[1].videoPageUrl)
        .assertEqual('https://v.qq.com/iframe/player.html?vid=n0681fdc6ij&auto=0');
      expect(document.blocks[1].videoCover).assertEqual('https://inews.gtimg.com/poster/640');
      expect(document.blocks[2].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[2].videoVid).assertEqual('m3552f8gxet');
      expect(document.blocks[2].videoPageUrl)
        .assertEqual('https://v.qq.com/txp/iframe/player.html?vid=m3552f8gxet&auto=0');
      expect(document.blocks[2].videoCover).assertEqual('https://inews.gtimg.com/cover/640');
      const plain = document.plainText();
      expect(plain).assertEqual('视频正文。');
      expect(plain.indexOf('wechat fallback')).assertEqual(-1);
      for (let i = 0; i < document.blocks.length; i++) {
        expect(document.blocks[i].type === ArticleBlockType.IMAGE).assertFalse();
      }
    });

    it('discardsUnplayableMediaAndSkipsFallbackText', 0, () => {
      const html = '<article><p>开头。</p>' +
        '<iframe src="https://player.bilibili.com/player.html?cid=12345">cid fallback</iframe>' +
        '<iframe src="https://maps.example.com/embed?x=1">map fallback</iframe>' +
        '<video src="https://example.com/clip.mp4" poster="https://example.com/poster.jpg">video fallback</video>' +
        '<p>结尾。</p></article>';
      const document = ArticleExtractor.extract(html);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].text).assertEqual('开头。');
      expect(document.blocks[1].text).assertEqual('结尾。');
      const plain = document.plainText();
      expect(plain.indexOf('fallback')).assertEqual(-1);
      expect(plain.indexOf('poster.jpg')).assertEqual(-1);
      for (let i = 0; i < document.blocks.length; i++) {
        const type = document.blocks[i].type;
        expect(type === ArticleBlockType.VIDEO || type === ArticleBlockType.IMAGE).assertFalse();
      }
    });

    it('promotesBareVideoOnDouyinSharePageWithPosterAndDuration', 0, () => {
      const html = '<article><p>看这个视频</p>' +
        '<video poster="https://p3.douyinpic.com/img/tos-cn-i-0000/cover.jpeg" duration="61.4" ' +
        'src="https://aweme.snssdk.com/obj/video.mp4">video fallback</video></article>';
      const document = ArticleExtractor.extract(html, '',
        'https://www.iesdouyin.com/share/video/7301234567890123456/');
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('看这个视频');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('platform:douyin');
      expect(document.blocks[1].videoVid).assertEqual('7301234567890123456');
      expect(document.blocks[1].videoPageUrl)
        .assertEqual('https://www.iesdouyin.com/share/video/7301234567890123456/');
      expect(document.blocks[1].videoCover).assertEqual('https://p3.douyinpic.com/img/tos-cn-i-0000/cover.jpeg');
      expect(document.blocks[1].videoDuration).assertEqual(61);
      expect(document.plainText()).assertEqual('看这个视频');
    });

    it('promotesBareVideoOnWeiboTvPageWithoutCover', 0, () => {
      const html = '<article><video src="https://f.us.sinaimg.cn/clip.mp4">loading</video></article>';
      const document = ArticleExtractor.extract(html, '',
        'https://weibo.com/tv/show/1034:4900000000000000?from=feed');
      expect(document.blocks.length).assertEqual(1);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[0].videoPlatform).assertEqual('platform:weibo');
      expect(document.blocks[0].videoVid).assertEqual('1034:4900000000000000');
      expect(document.blocks[0].videoPageUrl)
        .assertEqual('https://weibo.com/tv/show/1034:4900000000000000');
      expect(document.blocks[0].videoCover).assertEqual('');
      expect(document.blocks[0].videoDuration).assertEqual(0);
    });

    it('keepsBareVideoDroppedOnNonVideoPages', 0, () => {
      const html = '<article><p>正文段落。</p>' +
        '<video src="https://example.com/clip.mp4">fallback</video></article>';
      const document = ArticleExtractor.extract(html, '', 'https://mp.weixin.qq.com/s/AbCdEf123');
      expect(document.blocks.length).assertEqual(1);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('正文段落。');
    });

    it('extractsArticleBlocksAndDropsChrome', 0, () => {
      const html = '<html><head><title>标题</title></head><body>' +
        '<nav>导航</nav><article><h1>分布式事务详解</h1>' +
        '<details class="baseline-indicator high"><summary>Baseline</summary>' +
        '<div class="pill">Widely available</div></details>' +
        '<p>第一段 &amp; &#39;引号&#39;</p>' +
        '<blockquote>一句引用</blockquote>' +
        '<ul><li>条目一</li><li>条目二</li></ul>' +
        '<pre><code>let a = 1;\nlet b = 2;</code></pre>' +
        '<footer>页脚</footer></article></body></html>';
      const document = ArticleExtractor.extract(html, '分布式事务详解 - 站点');
      expect(document.blocks.length).assertEqual(5);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('第一段 & \'引号\'');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.QUOTE);
      expect(document.blocks[2].type).assertEqual(ArticleBlockType.LIST_ITEM);
      expect(document.blocks[4].type).assertEqual(ArticleBlockType.CODE);
      const plain = document.plainText();
      expect(plain.indexOf('导航')).assertEqual(-1);
      expect(plain.indexOf('页脚')).assertEqual(-1);
      expect(plain.indexOf('Baseline')).assertEqual(-1);
      expect(plain.indexOf('Widely available')).assertEqual(-1);
      expect(document.blocks[4].text.indexOf('\n')).assertLarger(0);
    });

    it('fallsBackToContentContainerAndPlainText', 0, () => {
      const html = '<html><body><div class="post-content"><p>正文段落</p>' +
        '<div class="share">分享按钮</div></div></body></html>';
      const document = ArticleExtractor.extract(html);
      expect(document.blocks.length).assertEqual(1);
      expect(document.blocks[0].text).assertEqual('正文段落');
      const inline = ArticleExtractor.extract('<p>没有容器的正文</p>');
      expect(inline.blocks.length).assertEqual(1);
      expect(inline.blocks[0].text).assertEqual('没有容器的正文');
      const empty = ArticleExtractor.extract('');
      expect(empty.blocks.length).assertEqual(0);
    });

    it('extractsWeiboPostBodyWithoutPageChrome', 0, () => {
      const html = '<html><body><div class="WB_frame">' +
        '<div class="hot-list">热门推荐 微博热搜 文娱 社会</div>' +
        '<div class="WB_text" node-type="feed_list_content_full">' +
        '<p>这是主帖正文第一段。</p><p>这是主帖正文第二段。</p></div>' +
        '<div class="comment-list"><div class="item">按热度 按时间 评论内容</div></div>' +
        '<div class="recommend">推荐内容</div></div></body></html>';
      const document = ArticleExtractor.extract(html);
      const plain = document.plainText();
      expect(plain.indexOf('这是主帖正文第一段')).assertLargerOrEqual(0);
      expect(plain.indexOf('这是主帖正文第二段')).assertLargerOrEqual(0);
      expect(plain.indexOf('热门推荐')).assertEqual(-1);
      expect(plain.indexOf('评论内容')).assertEqual(-1);
      expect(plain.indexOf('推荐内容')).assertEqual(-1);
    });

    it('extractsShortWeiboPostBelowArticleFloor', 0, () => {
      const html = '<div class="weibo-text">短微博正文。</div>' +
        '<div class="hot-list">热搜导航</div>';
      const document = ArticleExtractor.extract(html);
      expect(document.plainText().indexOf('短微博正文')).assertLargerOrEqual(0);
      expect(document.plainText().indexOf('热搜导航')).assertEqual(-1);
    });

    it('cleansWeiboRenderedPageChrome', 0, () => {
      const raw = '登录注册\n推荐\n热门推荐\n微博热搜\n我的\n热搜\n文娱\n社会\n科技\n生活\n' +
        '体育\nACG\n同城\n返回\n经济日报\n公开\n26-11-26 19:58\n来自 微博网页版\n' +
        '#安大副校长付某被免职# 正文第一段。\n正文第二段。\n' +
        '抱歉，该昵称目前不存在哦(*^__^*)\nVideo Player is loading.\nLoaded: 0%\n' +
        'Current Time 00:00\nDuration 00:00\nThis is a modal window.\n按住画面可移动小窗\n' +
        '播放视频\n00:41\n55.6万次观看\n1,234次播放';
      const clean = cleanWeiboPostText(raw);
      expect(clean.indexOf('正文第一段')).assertLargerOrEqual(0);
      expect(clean.indexOf('正文第二段')).assertLargerOrEqual(0);
      expect(clean.indexOf('热门推荐')).assertEqual(-1);
      expect(clean.indexOf('微博热搜')).assertEqual(-1);
      expect(clean.indexOf('Video Player')).assertEqual(-1);
      expect(clean.indexOf('抱歉，该昵称')).assertEqual(-1);
      expect(clean.indexOf('按住画面')).assertEqual(-1);
      // Player overlay nested inside the text container (wbpro variant).
      expect(clean.indexOf('播放视频')).assertEqual(-1);
      expect(clean.indexOf('00:41')).assertEqual(-1);
      expect(clean.indexOf('55.6万次观看')).assertEqual(-1);
      expect(clean.indexOf('1,234次播放')).assertEqual(-1);
      expect(weiboPostBodyScript().indexOf('feed_list_content')).assertLargerOrEqual(0);
    });

    it('keepsWeiboScriptContainmentAndCoverFallbackFragments', 0, () => {
      const script = weiboPostBodyScript();
      // Phase-1 collection skips inline imgs inside the text container; the
      // inside-node fallback pass drops that skip for variants that nest the
      // picture grid in the text container.
      expect(script.indexOf('node.contains(img)')).assertLargerOrEqual(0);
      expect(script.indexOf('collect(node,false)')).assertLargerOrEqual(0);
      // Every climb stops at the post card — recommendation panels beyond
      // it must not contribute pictures, covers or videos.
      expect(script.indexOf('woo-panel-main')).assertLargerOrEqual(0);
      // An empty poster attribute falls back to the rendered player cover.
      expect(script.indexOf('coverImgOf(video.el)')).assertLargerOrEqual(0);
      // h5.sinaimg.cn is Weibo's UI-asset CDN (vip badges, timeline cards);
      // post media lives on wx*/ww* — both collectors must block it.
      expect(script.indexOf('h5.sinaimg.cn')).assertLargerOrEqual(0);
    });

    it('stripsZeroWidthSpacesButKeepsJoiner', 0, () => {
      // Zero-width spaces / BOM between glyphs poison search and highlight.
      expect(cleanWeiboPostText('正\u200B文内\uFEFF容')).assertEqual('正文内容');
      // The zero-width joiner is meaningful inside emoji sequences.
      const joined = cleanWeiboPostText('做法\u200D一样');
      expect(joined.indexOf('\u200D')).assertLargerOrEqual(0);
    });

    it('rejectsQuoteOnlyWeiboPostText', 0, () => {
      expect(cleanWeiboPostText('""')).assertEqual('');
      expect(cleanWeiboPostText('“”')).assertEqual('');
      expect(cleanWeiboPostText('""\n...')).assertEqual('');
      expect(isMeaningfulPostText('""')).assertFalse();
      expect(isMeaningfulPostText('“”')).assertFalse();
      expect(isMeaningfulPostText('——')).assertFalse();
      expect(isMeaningfulPostText('短')).assertTrue();
      expect(isMeaningfulPostText('#话题# 正文')).assertTrue();
    });

    it('decodesEscapedBreaksAndStripsWrappingQuotes', 0, () => {
      const clean = cleanWeiboPostText('"第一段\\n\\n第二段"');
      expect(clean.indexOf('第一段')).assertLargerOrEqual(0);
      expect(clean.indexOf('第二段')).assertLargerOrEqual(0);
      expect(clean.indexOf('\\n')).assertEqual(-1);
      expect(clean.indexOf('\n\n')).assertLargerOrEqual(0);
      expect(clean.charAt(0) === '"').assertFalse();
      expect(clean.charAt(clean.length - 1) === '"').assertFalse();

      const curly = cleanWeiboPostText('“只有正文”');
      expect(curly).assertEqual('只有正文');

      const innerQuote = cleanWeiboPostText('"你好" 他说');
      expect(innerQuote.indexOf('你好')).assertLargerOrEqual(0);
      expect(innerQuote.charAt(0) === '"').assertTrue();
    });

    it('keepsArticleTextAfterNestedJunkBlocks', 0, () => {
      const first = '<article><p>前段正文</p><div class="related">' +
        '<div class="share-tools">x</div></div><p>后段正文</p></article>';
      const firstDocument = ArticleExtractor.extract(first);
      expect(firstDocument.plainText().indexOf('前段正文')).assertLargerOrEqual(0);
      expect(firstDocument.plainText().indexOf('后段正文')).assertLargerOrEqual(0);
      expect(firstDocument.plainText().indexOf('share-tools')).assertEqual(-1);

      const second = '<article><div class="comments"><div class="share">share text</div></div>' +
        '<p>被吞掉的正文段落</p></article>';
      const secondDocument = ArticleExtractor.extract(second);
      expect(secondDocument.plainText().indexOf('被吞掉的正文段落')).assertLargerOrEqual(0);
      expect(secondDocument.plainText().indexOf('share text')).assertEqual(-1);
    });

    it('doesNotLetTinyArticleOrContentCandidateHijackPage', 0, () => {
      const longBody = repeatedText('真正的长正文第一段。', 40);
      const teaser = `<article class="teaser">相关推荐</article><main><p>${longBody}</p><p>第二段。</p></main>`;
      const teaserDocument = ArticleExtractor.extract(teaser);
      expect(teaserDocument.plainText().indexOf('相关推荐')).assertEqual(-1);
      expect(teaserDocument.plainText().indexOf('真正的长正文第一段')).assertLargerOrEqual(0);

      const smallCandidate = '<div class="post-title">文章标题</div>' +
        '<div class="story-body"><p>真正的正文第一段。</p><p>第二段。</p></div>';
      const candidateDocument = ArticleExtractor.extract(smallCandidate, '文章标题');
      expect(candidateDocument.blocks.length).assertLarger(0);
      expect(candidateDocument.blocks[0].text.indexOf('真正的正文第一段')).assertLargerOrEqual(0);
      expect(candidateDocument.plainText().indexOf('文章标题')).assertEqual(-1);
    });

    it('keepsRealStoryWhenTeaserArticleCoversMinorityOfBody', 0, () => {
      const teaser = repeatedText('推荐卡片内容。', 65);
      const story = repeatedText('真正的正文内容。', 200);
      const html = `<article class="teaser">${teaser}</article>` +
        `<div class="prose"><p>${story}</p></div>`;
      const document = ArticleExtractor.extract(html);
      // Keeping a stray teaser is acceptable; losing the real story is not.
      expect(document.plainText().indexOf('真正的正文内容')).assertLargerOrEqual(0);
      expect(document.charCount()).assertLargerOrEqual(story.length);
    });

    it('keepsMainHeaderLeadOnPagesWithoutArticle', 0, () => {
      const html = '<main><header><h1>标题</h1><p>导语段落也应该保留。</p></header>' +
        '<p>正文。</p></main>';
      const document = ArticleExtractor.extract(html, '标题');
      expect(document.plainText().indexOf('导语段落也应该保留。')).assertLargerOrEqual(0);
      expect(document.plainText().indexOf('正文。')).assertLargerOrEqual(0);
      expect(document.blocks.length).assertEqual(2);
    });

    it('preservesBreaksLiteralAngleBracketsAndNamedEntities', 0, () => {
      const breaks = ArticleExtractor.extract('<p>第一行<br>第二行</p>');
      expect(breaks.blocks[0].text).assertEqual('第一行\n第二行');

      const literal = ArticleExtractor.extract('<p>5 < 10 且 x > 3</p>');
      expect(literal.blocks[0].text).assertEqual('5 < 10 且 x > 3');

      const entities = ArticleExtractor.extract('<p>A&mdash;B&hellip;&rsquo;&amp;</p>');
      expect(entities.blocks[0].text).assertEqual('A\u2014B\u2026\u2019&');
    });

    it('keepsPreContentInOneCodeBlock', 0, () => {
      const html = '<pre>line1\n<div>line2</div>\nline3</pre>';
      const document = ArticleExtractor.extract(html);
      expect(document.blocks.length).assertEqual(1);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.CODE);
      expect(document.blocks[0].text).assertEqual('line1\nline2\nline3');
    });

    it('truncatesArticleAtSnapshotLimit', 0, () => {
      const document = new ArticleDocument();
      document.blocks = [
        ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, repeatedText('正文', 120000))
      ];
      document.truncate(Limits.snapshotBytes);
      expect(document.charCount()).assertEqual(Limits.snapshotBytes);
      const empty = ArticleExtractor.extract('<div></div>');
      expect(empty.blocks.length).assertEqual(0);
      expect(ArticleCodec.decode('').blocks.length).assertEqual(0);
    });

    it('computesReaderProgressFromScrollableContent', 0, () => {
      expect(readerProgressRatio(0, 2000, 800)).assertEqual(0);
      expect(readerProgressRatio(600, 2000, 800)).assertEqual(0.5);
      expect(readerProgressRatio(1200, 2000, 800)).assertEqual(1);
      expect(readerProgressRatio(2000, 2000, 800)).assertEqual(1);
      expect(readerProgressRatio(0, 500, 800)).assertEqual(1);
      expect(readerProgressRatio(100, 0, 800)).assertEqual(0);
      expect(readerProgressRatio(100, 2000, 0)).assertEqual(0);
    });
  });
}
