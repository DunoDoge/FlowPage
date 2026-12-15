import { describe, it, expect } from '@ohos/hypium';
import { ArticleBlock, ArticleBlockType, ArticleDocument } from '../../../main/ets/model/Article';
import { ArticleExtractor } from '../../../main/ets/core/parser/ArticleExtractor';
import {
  normalizeWeiboImageUrl,
  parseWeiboPostBody,
  weiboPostDocument
} from '../../../main/ets/common/WeiboDom';
import { ReaderImageCache } from '../../../main/ets/core/service/ReaderImageCache';
import { needsVisibleExtract } from '../../../main/ets/common/PlatformLink';

function imagesOf(document: ArticleDocument): ArticleBlock[] {
  const images: ArticleBlock[] = [];
  for (let i = 0; i < document.blocks.length; i++) {
    if (document.blocks[i].type === ArticleBlockType.IMAGE) {
      images.push(document.blocks[i]);
    }
  }
  return images;
}

function paragraphText(chunk: string, times: number): string {
  let text = '';
  for (let i = 0; i < times; i++) {
    text = text + chunk;
  }
  return text;
}

export default function readerImageTest() {
  describe('ReaderImageTest', () => {
    it('extractsLazyLoadedImageAddress', 0, () => {
      const html = '<article><p>图片前正文。</p>' +
        '<img src="data:image/svg+xml,%3Csvg/%3E" data-src="https://mmbiz.qpic.cn/a.jpg?wx_fmt=jpeg&amp;tp=webp" width="1080" height="608">' +
        '<p>图片后正文。</p></article>';
      const document = ArticleExtractor.extract(html, '', 'https://mp.weixin.qq.com/s/abc');
      expect(document.blocks.length).assertEqual(3);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
      expect(document.blocks[1].imageUrl).assertEqual('https://mmbiz.qpic.cn/a.jpg?wx_fmt=jpeg&tp=webp');
      expect(document.blocks[1].imageWidth).assertEqual(1080);
      expect(document.blocks[1].imageHeight).assertEqual(608);
      expect(document.blocks[2].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[2].text).assertEqual('图片后正文。');
    });

    it('prefersActualSourceOverThumbnail', 0, () => {
      const html = '<article><p>知乎配图正文。</p>' +
        '<img src="https://pic1.zhimg.com/a_thumb.jpg" data-actualsrc="https://pic1.zhimg.com/a_720w.jpg">' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      expect(imagesOf(document).length).assertEqual(1);
      expect(imagesOf(document)[0].imageUrl).assertEqual('https://pic1.zhimg.com/a_720w.jpg');
    });

    it('picksWidestSrcsetCandidate', 0, () => {
      const html = '<article><p>响应式配图正文。</p>' +
        '<img srcset="https://img.example/s.jpg 640w, https://img.example/l.jpg 1280w, https://img.example/m.jpg 960w">' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      expect(imagesOf(document).length).assertEqual(1);
      expect(imagesOf(document)[0].imageUrl).assertEqual('https://img.example/l.jpg');
    });

    it('resolvesRelativeImageAddress', 0, () => {
      const html = '<article><p>相对路径配图。</p><img src="/img/a.png" width="800" height="600"></article>';
      const document = ArticleExtractor.extract(html, '', 'https://example.com/dir/page');
      expect(imagesOf(document).length).assertEqual(1);
      expect(imagesOf(document)[0].imageUrl).assertEqual('https://example.com/img/a.png');
    });

    it('filtersTrackingEmojiAndNonHttpImages', 0, () => {
      const html = '<article><p>过滤噪声配图正文。</p>' +
        '<img src="https://t.example/pixel.gif" width="1" height="1">' +
        '<img class="weibo-emoji" src="https://e.example/e.png" width="200" height="200">' +
        '<img src="data:image/png;base64,AAAA">' +
        '<img src="javascript:void(0)">' +
        '<img src="https://img.example/kept.jpg" width="800" height="600">' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://img.example/kept.jpg');
    });

    it('filtersVideoCoverImages', 0, () => {
      const html = '<article><p>视频卡片正文。</p>' +
        '<img class="video-card-cover" src="https://img.example/cover.jpg" width="800" height="450">' +
        '<img src="https://img.example/kept.jpg" width="800" height="600"></article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://img.example/kept.jpg');
    });

    it('dropsSiteBadgeIconsByName', 0, () => {
      const html = '<article><p>徽标过滤正文。</p>' +
        '<img class="vip-article-tag" src="https://img.example/vip.png" width="800" height="600">' +
        '<img class="identity-icon" src="https://img.example/identity.png" width="800" height="600">' +
        '<img class="have-heart-img" src="https://img.example/heart.png" width="800" height="600">' +
        '<img class="article-collect-img" src="https://img.example/collect.png" width="800" height="600">' +
        '<img class="btn-tag" src="https://img.example/tag.png" width="800" height="600">' +
        '<img src="https://img.example/kept.jpg" width="800" height="600">' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://img.example/kept.jpg');
    });

    it('dropsSiteUiAssetHostsButKeepsArticleImages', 0, () => {
      const html = '<article><p>资源域过滤正文。</p>' +
        '<img src="https://csdnimg.cn/identity/blog5.png" width="800" height="600">' +
        '<img src="https://i-operation.csdnimg.cn/images/btn.png" width="800" height="600">' +
        '<img src="https://img-home.csdnimg.cn/images/ad.png" width="800" height="600">' +
        '<img src="https://profile-avatar.csdnimg.cn/default.jpg" width="800" height="600">' +
        '<img src="https://i-blog.csdnimg.cn/blog_migrate/x.png" width="800" height="600">' +
        '<img src="https://img-blog.csdnimg.cn/direct/y.png" width="800" height="600">' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(2);
      expect(images[0].imageUrl).assertEqual('https://i-blog.csdnimg.cn/blog_migrate/x.png');
      expect(images[1].imageUrl).assertEqual('https://img-blog.csdnimg.cn/direct/y.png');
    });

    it('prefersInnerContentContainerOverCsdnShell', 0, () => {
      const body = paragraphText('真实正文内容，讲解 ArkUI 组件的布局与状态管理。', 12);
      const html = '<div id="article" class="margin_sides">' +
        '<h1 class="article_title"><span class="article-type">原创</span>鸿蒙 ArkUI 组件实战</h1>' +
        '<img class="vip-article-tag" src="https://csdnimg.cn/release/blogv2/dist/mobile/img/vip-article-tag.png">' +
        '<div class="author-info"><img class="identity-icon" src="https://csdnimg.cn/identity/blog5.png">作者昵称</div>' +
        '<div id="content_views" class="markdown_views">' +
        '<p>' + body + '</p>' +
        '<img src="https://i-blog.csdnimg.cn/blog_migrate/x.png" alt="正文配图">' +
        '<p>真实正文结尾段落，继续说明组件用法。</p>' +
        '</div>' +
        '<img class="btn-tag" src="https://i-operation.csdnimg.cn/images/2d0f18b6deed4c638b69974a7ceb8a11.png">' +
        '</div>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://i-blog.csdnimg.cn/blog_migrate/x.png');
      let hasTitle = false;
      for (let i = 0; i < document.blocks.length; i++) {
        if (document.blocks[i].text.indexOf('原创') >= 0) {
          hasTitle = true;
        }
      }
      expect(hasTitle).assertFalse();
    });

    it('keepsOuterContainerWhenInnerCandidateIsTooSmall', 0, () => {
      const longBody = paragraphText('这是一段很长的正文内容用于通过容器评分与长度阈值。', 30);
      const html = '<div id="article">' +
        '<p>' + longBody + '</p>' +
        '<div id="post-note">短</div>' +
        '</div>';
      const document = ArticleExtractor.extract(html);
      let found = false;
      for (let i = 0; i < document.blocks.length; i++) {
        if (document.blocks[i].text.indexOf('这是一段很长的正文内容') >= 0) {
          found = true;
        }
      }
      expect(found).assertTrue();
    });

    it('keepsImageQueryParamsUntouched', 0, () => {
      const html = '<article><p>参数保留正文。</p>' +
        '<img src="https://mmbiz.qpic.cn/b.jpg?wx_fmt=jpeg&amp;tp=webp&amp;wxfrom=5&amp;wx_lazy=1" width="800" height="600">' +
        '</article>';
      const document = ArticleExtractor.extract(html, '', 'https://mp.weixin.qq.com/s/abc');
      expect(imagesOf(document).length).assertEqual(1);
      expect(imagesOf(document)[0].imageUrl)
        .assertEqual('https://mmbiz.qpic.cn/b.jpg?wx_fmt=jpeg&tp=webp&wxfrom=5&wx_lazy=1');
    });

    it('dropsImageInsideCodeBlock', 0, () => {
      const html = '<article><p>代码段落正文。</p>' +
        '<pre>line1<img src="https://img.example/in-code.jpg" width="800" height="600">line2</pre>' +
        '</article>';
      const document = ArticleExtractor.extract(html);
      expect(imagesOf(document).length).assertEqual(0);
    });

    it('capsImageCountPerArticle', 0, () => {
      let images = '';
      for (let i = 0; i < 105; i++) {
        images = `${images}<img src="https://img.example/${i}.jpg" width="800" height="600">`;
      }
      const body = paragraphText('正文内容用于通过容器评分。', 40);
      const html = `<article><p>${body}</p>${images}</article>`;
      const document = ArticleExtractor.extract(html);
      expect(imagesOf(document).length).assertEqual(100);
    });

    it('keepsImageOrderBetweenParagraphs', 0, () => {
      const html = '<article><p>第一段。</p><img src="https://img.example/1.jpg" width="800" height="600">' +
        '<p>第二段。</p><img src="https://img.example/2.jpg" width="800" height="600">' +
        '<p>第三段。</p></article>';
      const document = ArticleExtractor.extract(html);
      const types: number[] = [];
      for (let i = 0; i < document.blocks.length; i++) {
        types.push(document.blocks[i].type);
      }
      expect(types.length).assertEqual(5);
      expect(types[0]).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(types[1]).assertEqual(ArticleBlockType.IMAGE);
      expect(types[2]).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(types[3]).assertEqual(ArticleBlockType.IMAGE);
      expect(types[4]).assertEqual(ArticleBlockType.PARAGRAPH);
    });

    it('parsesWeiboPostBodyWithImages', 0, () => {
      const raw = '今天拍到九张照片' + '\u001F' +
        '//wx1.sinaimg.cn/orj360/a.jpg' + '\u001E' +
        '//wx2.sinaimg.cn/orj360/b.jpg';
      const body = parseWeiboPostBody(raw);
      expect(body.text).assertEqual('今天拍到九张照片');
      expect(body.images.length).assertEqual(2);
      expect(body.images[0]).assertEqual('https://wx1.sinaimg.cn/mw2000/a.jpg');
      expect(body.images[1]).assertEqual('https://wx2.sinaimg.cn/mw2000/b.jpg');
    });

    it('normalizesWeiboImageAddresses', 0, () => {
      expect(normalizeWeiboImageUrl('//wx1.sinaimg.cn/orj360/x.jpg'))
        .assertEqual('https://wx1.sinaimg.cn/mw2000/x.jpg');
      expect(normalizeWeiboImageUrl('//wx1.sinaimg.cn/orj360/x.gif'))
        .assertEqual('https://wx1.sinaimg.cn/orj360/x.gif');
      expect(normalizeWeiboImageUrl('http://wx3.sinaimg.cn/mw690/y.jpg'))
        .assertEqual('https://wx3.sinaimg.cn/mw690/y.jpg');
      expect(normalizeWeiboImageUrl('')).assertEqual('');
    });

    it('dedupesWeiboImagesAndKeepsOrder', 0, () => {
      const raw = '配图' + '\u001F' +
        'https://wx1.sinaimg.cn/mw2000/a.jpg' + '\u001E' +
        'https://wx1.sinaimg.cn/mw2000/a.jpg' + '\u001E' +
        'https://wx1.sinaimg.cn/mw2000/b.jpg';
      const body = parseWeiboPostBody(raw);
      expect(body.images.length).assertEqual(2);
      expect(body.images[0]).assertEqual('https://wx1.sinaimg.cn/mw2000/a.jpg');
      expect(body.images[1]).assertEqual('https://wx1.sinaimg.cn/mw2000/b.jpg');
    });

    it('decodesJsonEscapedWeiboBodyFromBridge', 0, () => {
      const raw = '事故正文内容。（记者：姜克红）' + '\\u001F' +
        'https://wx4.sinaimg.cn/orj360/001R0E0aly1ijq8uvwnpkj66dc48w4qw02.jpg' + '\\u001e' +
        'https://wx2.sinaimg.cn/orj360/001R0E0aly1ijq8uvx85jj66dc48whe002.jpg';
      const body = parseWeiboPostBody(raw);
      expect(body.text).assertEqual('事故正文内容。（记者：姜克红）');
      expect(body.images.length).assertEqual(2);
      expect(body.images[0])
        .assertEqual('https://wx4.sinaimg.cn/mw2000/001R0E0aly1ijq8uvwnpkj66dc48w4qw02.jpg');
    });

    it('decodesEscapedQuotesAndNewlinesInWeiboBody', 0, () => {
      const raw = '他说\\"你好\\"\\n第二行' + '\\u001F' + 'https://wx1.sinaimg.cn/orj360/a.jpg';
      const body = parseWeiboPostBody(raw);
      expect(body.text).assertEqual('他说"你好"\n第二行');
      expect(body.images.length).assertEqual(1);
      const document = weiboPostDocument(raw);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].text).assertEqual('他说"你好" 第二行');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
    });

    it('stripsBridgeWrapperQuoteFromLastWeiboImage', 0, () => {
      const raw = '"事故正文内容。' + '\\u001F' +
        'https://wx4.sinaimg.cn/orj360/a.jpg' + '\\u001e' +
        'https://wx2.sinaimg.cn/orj360/b.jpg"';
      const body = parseWeiboPostBody(raw);
      expect(body.text).assertEqual('事故正文内容。');
      expect(body.images.length).assertEqual(2);
      expect(body.images[0]).assertEqual('https://wx4.sinaimg.cn/mw2000/a.jpg');
      expect(body.images[1]).assertEqual('https://wx2.sinaimg.cn/mw2000/b.jpg');
    });

    it('trimsStrayQuoteFromLastWeiboImagePart', 0, () => {
      const raw = '正文' + '\u001F' +
        'https://wx1.sinaimg.cn/mw2000/a.jpg' + '\u001E' +
        'https://wx1.sinaimg.cn/mw2000/b.jpg"';
      const body = parseWeiboPostBody(raw);
      expect(body.images.length).assertEqual(2);
      expect(body.images[1]).assertEqual('https://wx1.sinaimg.cn/mw2000/b.jpg');
    });

    it('buildsWeiboDocumentWithImagesAfterText', 0, () => {
      const raw = '正文第一段。\n正文第二段。' + '\u001F' +
        'https://wx1.sinaimg.cn/mw2000/a.jpg' + '\u001E' +
        'https://wx1.sinaimg.cn/mw2000/b.jpg';
      const document = weiboPostDocument(raw);
      expect(document.blocks.length).assertEqual(3);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('正文第一段。 正文第二段。');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
      expect(document.blocks[1].imageUrl).assertEqual('https://wx1.sinaimg.cn/mw2000/a.jpg');
      expect(document.blocks[2].type).assertEqual(ArticleBlockType.IMAGE);
    });

    it('capsWeiboDocumentImages', 0, () => {
      let raw = '正文' + '\u001F';
      for (let i = 0; i < 105; i++) {
        raw = raw + (i === 0 ? '' : '\u001E') + `https://wx1.sinaimg.cn/mw2000/${i}.jpg`;
      }
      const document = weiboPostDocument(raw);
      expect(imagesOf(document).length).assertEqual(100);
    });

    it('yieldsEmptyDocumentWithoutWeiboPost', 0, () => {
      expect(parseWeiboPostBody('').images.length).assertEqual(0);
      expect(weiboPostDocument('').blocks.length).assertEqual(0);
      expect(weiboPostDocument('登录').blocks.length).assertEqual(0);
    });

    it('parsesWeiboVideoTailWithPosterAndDuration', 0, () => {
      const raw = '视频首发\n看完记得点赞' + '\u001F' +
        'https://wx1.sinaimg.cn/orj360/a.jpg' + '\u001F' +
        '//wx2.sinaimg.cn/orj360/poster.jpg' + '\u001F' + '95.6';
      const body = parseWeiboPostBody(raw);
      expect(body.hasVideo).assertTrue();
      expect(body.videoPoster).assertEqual('https://wx2.sinaimg.cn/mw2000/poster.jpg');
      expect(body.videoDuration).assertEqual(96);
      expect(body.images.length).assertEqual(1);
      expect(body.images[0]).assertEqual('https://wx1.sinaimg.cn/mw2000/a.jpg');
    });

    it('keepsLegacyTwoSegmentBodyWithoutVideo', 0, () => {
      const body = parseWeiboPostBody('纯图文微博' + '\u001F' + 'https://wx1.sinaimg.cn/orj360/a.jpg');
      expect(body.hasVideo).assertFalse();
      expect(body.videoPoster).assertEqual('');
      expect(body.videoDuration).assertEqual(0);
    });

    it('decodesEscapedWeiboVideoTailFromBridge', 0, () => {
      const raw = '视频正文' + '\\u001F' + '\\u001F' +
        '//wx1.sinaimg.cn/orj360/poster.jpg' + '\\u001F' + '61';
      const body = parseWeiboPostBody(raw);
      expect(body.hasVideo).assertTrue();
      expect(body.videoPoster).assertEqual('https://wx1.sinaimg.cn/mw2000/poster.jpg');
      expect(body.videoDuration).assertEqual(61);
    });

    it('appendsWeiboVideoBlockWithPlayPage', 0, () => {
      const raw = '视频首发\n第二行' + '\u001F' + '\u001F' +
        '//wx2.sinaimg.cn/orj360/poster.jpg' + '\u001F' + '95';
      const document = weiboPostDocument(raw, 'https://weibo.com/1642591402/NabcdEfGh');
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('platform:weibo');
      expect(document.blocks[1].videoPageUrl).assertEqual('https://weibo.com/1642591402/NabcdEfGh');
      expect(document.blocks[1].videoVid).assertEqual('');
      expect(document.blocks[1].videoCover).assertEqual('https://wx2.sinaimg.cn/mw2000/poster.jpg');
      expect(document.blocks[1].videoTitle).assertEqual('视频首发');
      expect(document.blocks[1].videoDuration).assertEqual(95);
    });

    it('keepsVideoOnlyWeiboPostPlayableWithoutPageUrl', 0, () => {
      const raw = '\u001F\u001F//wx2.sinaimg.cn/orj360/poster.jpg\u001F61';
      const body = parseWeiboPostBody(raw);
      expect(body.hasVideo).assertTrue();
      // Without a play page the card cannot open, so no video block.
      const bare = weiboPostDocument(raw);
      expect(bare.blocks.length).assertEqual(0);
      const withPage = weiboPostDocument(raw, 'https://weibo.com/tv/show/1034:4900000000000000');
      expect(withPage.blocks.length).assertEqual(1);
      expect(withPage.blocks[0].type).assertEqual(ArticleBlockType.VIDEO);
      expect(withPage.blocks[0].videoTitle).assertEqual('');
      expect(withPage.blocks[0].videoCover).assertEqual('https://wx2.sinaimg.cn/mw2000/poster.jpg');
    });

    it('dedupesWeiboCoverImageByBasenameAcrossVariants', 0, () => {
      // The content climb collected the orj360 cover; the player-area
      // fallback resolved its mw2000 sibling on another wx subdomain — the
      // shared basename means the picture belongs to the video card only.
      const raw = '视频首发' + '\u001F' +
        'https://wx1.sinaimg.cn/orj360/cover.jpg' + '\u001E' +
        'https://wx2.sinaimg.cn/mw2000/pic.jpg' + '\u001F' +
        'https://wx3.sinaimg.cn/mw2000/cover.jpg' + '\u001F' + '88';
      const document = weiboPostDocument(raw, 'https://weibo.com/1642591402/NabcdEfGh');
      expect(document.blocks.length).assertEqual(3);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
      expect(document.blocks[1].imageUrl).assertEqual('https://wx2.sinaimg.cn/mw2000/pic.jpg');
      expect(document.blocks[2].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[2].videoCover).assertEqual('https://wx3.sinaimg.cn/mw2000/cover.jpg');
      expect(document.blocks[2].videoDuration).assertEqual(88);
    });

    it('stripsQueryAndCaseWhenMatchingWeiboCoverBasename', 0, () => {
      const raw = '视频' + '\u001F' +
        'https://wx1.sinaimg.cn/mw2000/cover.JPG?from=detail#ref' + '\u001F' +
        'https://wx2.sinaimg.cn/large/cover.jpg' + '\u001F' + '61';
      const document = weiboPostDocument(raw, 'https://weibo.com/1642591402/NabcdEfGh');
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoCover).assertEqual('https://wx2.sinaimg.cn/large/cover.jpg');
    });

    it('keepsWeiboImagesWithoutVideoBlock', 0, () => {
      // Same basename, different subdomain, but no video: nothing to move
      // the picture onto, so both content images stay.
      const raw = '纯图文' + '\u001F' +
        'https://wx1.sinaimg.cn/orj360/a.jpg' + '\u001E' +
        'https://wx2.sinaimg.cn/mw2000/a.jpg';
      const document = weiboPostDocument(raw);
      expect(imagesOf(document).length).assertEqual(2);
    });

    it('assemblesVideoBlockFromPlayerCoverFallback', 0, () => {
      // The player cover img carries a cover-named class, so the content
      // climb skips it (isPic) and the poster segment holds the fallback
      // result instead; the images segment stays empty.
      const raw = '视频正文' + '\u001F' + '' + '\u001F' +
        '//wx2.sinaimg.cn/orj360/cover.jpg' + '\u001F' + '61.4';
      const body = parseWeiboPostBody(raw);
      expect(body.hasVideo).assertTrue();
      expect(body.images.length).assertEqual(0);
      expect(body.videoPoster).assertEqual('https://wx2.sinaimg.cn/mw2000/cover.jpg');
      expect(body.videoDuration).assertEqual(61);
      const document = weiboPostDocument(raw, 'https://weibo.com/1642591402/NabcdEfGh');
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoCover).assertEqual('https://wx2.sinaimg.cn/mw2000/cover.jpg');
    });

    it('keepsWeiboVideoBlockWhenCoverUnavailable', 0, () => {
      // Poster attribute and player-area cover both missing: the card keeps
      // a readable placeholder instead of failing the extraction.
      const raw = '视频正文' + '\u001F' + '' + '\u001F' + '' + '\u001F' + '61';
      const document = weiboPostDocument(raw, 'https://weibo.com/1642591402/NabcdEfGh');
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoCover).assertEqual('');
      expect(document.blocks[1].videoDuration).assertEqual(61);
    });

    it('derivesStableImageKeysAndExtensions', 0, () => {
      const url = 'https://wx1.sinaimg.cn/mw2000/a.jpg';
      const key = ReaderImageCache.fileKeyOf(url);
      expect(key.length).assertEqual(16);
      expect(ReaderImageCache.fileKeyOf(url)).assertEqual(key);
      expect(ReaderImageCache.fileKeyOf('https://wx1.sinaimg.cn/mw2000/b.jpg') === key).assertFalse();
      expect(ReaderImageCache.extensionOf('https://mmbiz.qpic.cn/a?wx_fmt=png&tp=webp'))
        .assertEqual('png');
      expect(ReaderImageCache.extensionOf('https://a.example/x.GIF')).assertEqual('gif');
      expect(ReaderImageCache.extensionOf('https://a.example/plain')).assertEqual('jpg');
      expect(ReaderImageCache.fileUri('/data/x.jpg')).assertEqual('file:///data/x.jpg');
      expect(ReaderImageCache.fileUri('')).assertEqual('');
    });

    it('extractsPictureSourcesAndDedupesFallbackImg', 0, () => {
      const html = '<article><p>图片段落正文。</p><picture>' +
        '<source type="image/webp" srcset="https://img.example/b.webp 640w, https://img.example/a.webp 1280w">' +
        '<img src="https://img.example/a.webp" width="800" height="600"></picture></article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://img.example/a.webp');
    });

    it('emitsOneImageForMultiFormatPictureGroup', 0, () => {
      const html = '<article><p>B站动态配图。</p><picture>' +
        '<source type="image/avif" srcset="https://i0.hdslb.com/a.jpg@264w.avif">' +
        '<source type="image/webp" srcset="https://i0.hdslb.com/a.jpg@264w.webp">' +
        '<img src="https://i0.hdslb.com/a.jpg@264w" width="264" height="264"></picture></article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://i0.hdslb.com/a.jpg@264w');
      expect(images[0].imageWidth).assertEqual(264);
    });

    it('fallsBackToPictureSourceWhenImgHasNoAddress', 0, () => {
      const html = '<article><p>只有 source 的配图。</p><picture>' +
        '<source type="image/webp" srcset="https://img.example/a.webp 1280w">' +
        '<img src="data:image/gif;base64,AAAA"></picture></article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(1);
      expect(images[0].imageUrl).assertEqual('https://img.example/a.webp');
    });

    it('dedupesOssTransformVariantsOfSameImage', 0, () => {
      const html = '<article><p>同一张图的不同格式。</p>' +
        '<img src="https://i0.hdslb.com/a.jpg@264w_264h_1e_1c.webp" width="264" height="264">' +
        '<img src="https://i0.hdslb.com/a.jpg@264w_264h_1e_1c" width="264" height="264">' +
        '<img src="https://i0.hdslb.com/b.jpg@264w_264h_1e_1c.webp" width="264" height="264"></article>';
      const document = ArticleExtractor.extract(html);
      const images = imagesOf(document);
      expect(images.length).assertEqual(2);
      expect(images[0].imageUrl).assertEqual('https://i0.hdslb.com/a.jpg@264w_264h_1e_1c.webp');
      expect(images[1].imageUrl).assertEqual('https://i0.hdslb.com/b.jpg@264w_264h_1e_1c.webp');
    });

    it('ignoresVideoSourcesOutsidePicture', 0, () => {
      const html = '<article><p>视频段落正文。</p>' +
        '<video><source src="https://media.example/clip.mp4" type="video/mp4"></video></article>';
      const document = ArticleExtractor.extract(html);
      expect(imagesOf(document).length).assertEqual(0);
    });

    it('classifiesPlatformsThatNeedVisibleExtract', 0, () => {
      expect(needsVisibleExtract('https://www.zhihu.com/question/1/answer/2')).assertTrue();
      expect(needsVisibleExtract('https://m.weibo.cn/detail/5012345678901234')).assertTrue();
      expect(needsVisibleExtract('https://t.bilibili.com/998877665544332211')).assertTrue();
      expect(needsVisibleExtract('https://www.bilibili.com/opus/998877665544332211')).assertTrue();
      expect(needsVisibleExtract('https://www.bilibili.com/dynamic/998877665544332211')).assertTrue();
      expect(needsVisibleExtract('https://www.bilibili.com/video/BV1xx411c7mD')).assertFalse();
      expect(needsVisibleExtract('https://mp.weixin.qq.com/s/AbCdEf123')).assertFalse();
      expect(needsVisibleExtract('https://www.douyin.com/video/7715721874362651237')).assertTrue();
      expect(needsVisibleExtract('https://www.iesdouyin.com/share/video/7715721874362651237/')).assertTrue();
      expect(needsVisibleExtract('https://v.douyin.com/iAbCdEf/')).assertTrue();
    });

    it('buildsDownloadAndRefererFallbacks', 0, () => {
      const urls = ReaderImageCache.downloadCandidates('http://wx1.sinaimg.cn/mw2000/a.jpg');
      expect(urls.length).assertEqual(6);
      expect(urls[0]).assertEqual('https://wx1.sinaimg.cn/mw2000/a.jpg');
      expect(urls[1]).assertEqual('http://wx1.sinaimg.cn/mw2000/a.jpg');
      expect(urls[2]).assertEqual('https://wx1.sinaimg.cn/large/a.jpg');
      expect(urls[3]).assertEqual('http://wx1.sinaimg.cn/large/a.jpg');
      expect(urls[4]).assertEqual('https://wx1.sinaimg.cn/orj360/a.jpg');
      const referers = ReaderImageCache.refererCandidates('https://www.xiaohongshu.com/explore/abc?xsec_token=t');
      expect(referers.length).assertEqual(3);
      expect(referers[1]).assertEqual('https://www.xiaohongshu.com/');
      expect(referers[2]).assertEqual('');
    });
  });
}
