import { describe, it, expect } from '@ohos/hypium';
import {
  PlatformKind,
  appUriOf,
  bilibiliEmbedPlayerUrl,
  canonicalize,
  detectPlatform,
  folderNameOf,
  isBilibiliOpusUrl,
  isShortLink,
  platformKeyOf,
  platformKindTag,
  platformOfKindTag,
  platformTokenOf,
  platformVideoOf,
  samePlatformPage,
  xhsContentUrl,
  xhsPageIdentity
} from '../main/ets/common/PlatformLink';

export default function platformLinkTest() {
  describe('PlatformLinkTest', () => {
    it('detectsBilibiliLongAndShortLinks', 0, () => {
      expect(detectPlatform('https://www.bilibili.com/video/BV1xx411c7mD')).assertEqual(PlatformKind.BILIBILI);
      expect(detectPlatform('https://b23.tv/abcd123')).assertEqual(PlatformKind.BILIBILI);
      expect(detectPlatform('https://m.bilibili.com/video/BV1xx411c7mD')).assertEqual(PlatformKind.BILIBILI);
      expect(isShortLink('https://b23.tv/abcd123')).assertTrue();
      expect(isShortLink('https://www.bilibili.com/video/BV1xx411c7mD')).assertFalse();
    });

    it('detectsBilibiliOpusUrls', 0, () => {
      expect(isBilibiliOpusUrl('https://www.bilibili.com/opus/1275976374287335448')).assertTrue();
      expect(isBilibiliOpusUrl('https://m.bilibili.com/opus/1275976374287335448')).assertTrue();
      expect(isBilibiliOpusUrl('https://www.bilibili.com/video/BV1xx411c7mD')).assertFalse();
      expect(isBilibiliOpusUrl('https://t.bilibili.com/1275976374287335448')).assertFalse();
      expect(isBilibiliOpusUrl('https://www.bilibili.com/opusfoo/123')).assertFalse();
      expect(isBilibiliOpusUrl('https://example.com/opus/123')).assertFalse();
    });

    it('detectsZhihuAnswerAndArticle', 0, () => {
      expect(detectPlatform('https://www.zhihu.com/question/123/answer/456')).assertEqual(PlatformKind.ZHIHU);
      expect(detectPlatform('https://zhuanlan.zhihu.com/p/789')).assertEqual(PlatformKind.ZHIHU);
      expect(detectPlatform('https://www.zhihu.com/pin/321')).assertEqual(PlatformKind.ZHIHU);
    });

    it('leavesNonPlatformLinksUntouched', 0, () => {
      const url = 'https://example.com/post?a=1&utm_source=x';
      expect(detectPlatform(url)).assertEqual(PlatformKind.NONE);
      expect(canonicalize(url)).assertEqual(url);
      expect(platformKeyOf(url)).assertEqual('');
      expect(appUriOf(url)).assertEqual('');
    });

    it('stripsBilibiliShareParamsButKeepsPart', 0, () => {
      expect(canonicalize('https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333.1007&vd_source=abc'))
        .assertEqual('https://www.bilibili.com/video/BV1xx411c7mD');
      const withPart = canonicalize('https://www.bilibili.com/video/BV1xx411c7mD?p=3&spm_id_from=1');
      expect(withPart).assertEqual('https://www.bilibili.com/video/BV1xx411c7mD?p=3');
    });

    it('stripsZhihuShareParams', 0, () => {
      expect(canonicalize('https://www.zhihu.com/question/123/answer/456?utm_psn=1&utm_source=wechat'))
        .assertEqual('https://www.zhihu.com/question/123/answer/456');
    });

    it('derivesStablePlatformKeys', 0, () => {
      expect(platformKeyOf('https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=1'))
        .assertEqual('bilibili:BV1XX411C7MD#p=1');
      expect(platformKeyOf('https://www.bilibili.com/video/BV1xx411c7mD?p=3'))
        .assertEqual('bilibili:BV1XX411C7MD#p=3');
      expect(platformKeyOf('https://www.zhihu.com/question/123/answer/456'))
        .assertEqual('zhihu:answer:456');
      expect(platformKeyOf('https://zhuanlan.zhihu.com/p/789')).assertEqual('zhihu:article:789');
    });

    it('extractsLikeTokensForDedupeFallback', 0, () => {
      expect(platformTokenOf('https://www.bilibili.com/video/BV1xx411c7mD?p=2')).assertEqual('BV1xx411c7mD');
      expect(platformTokenOf('https://www.zhihu.com/question/123/answer/456')).assertEqual('456');
      expect(platformTokenOf('https://zhuanlan.zhihu.com/p/789')).assertEqual('789');
      expect(platformTokenOf('https://example.com/a')).assertEqual('');
    });

    it('mapsFolderNamesAndKindTags', 0, () => {
      expect(folderNameOf(PlatformKind.BILIBILI)).assertEqual('B站');
      expect(folderNameOf(PlatformKind.ZHIHU)).assertEqual('知乎');
      expect(folderNameOf(PlatformKind.NONE)).assertEqual('');
      expect(platformKindTag(PlatformKind.BILIBILI)).assertEqual('platform:bilibili');
      expect(platformKindTag(PlatformKind.ZHIHU)).assertEqual('platform:zhihu');
      expect(platformKindTag(PlatformKind.NONE)).assertEqual('');
    });

    it('buildsNativeAppUris', 0, () => {
      expect(appUriOf('https://www.bilibili.com/video/BV1xx411c7mD')).assertEqual('bilibili://video/BV1xx411c7mD');
      expect(appUriOf('https://www.bilibili.com/video/BV1xx411c7mD?p=3')).assertEqual('bilibili://video/BV1xx411c7mD?p=3');
      expect(appUriOf('https://www.bilibili.com/bangumi/play/ep123')).assertEqual('bilibili://bangumi/play/ep123');
      expect(appUriOf('https://www.zhihu.com/question/123/answer/456')).assertEqual('zhihu://answers/456');
      expect(appUriOf('https://zhuanlan.zhihu.com/p/789')).assertEqual('zhihu://article/789');
    });

    it('detectsWechatMpArticleLinks', 0, () => {
      expect(detectPlatform('https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123'))
        .assertEqual(PlatformKind.WECHAT_MP);
      expect(detectPlatform('https://mp.weixin.qq.com/s/AbCdEf123')).assertEqual(PlatformKind.WECHAT_MP);
      expect(detectPlatform('https://weixin.qq.com/s/AbCdEf123')).assertEqual(PlatformKind.NONE);
    });

    it('detectsXiaohongshuNoteAndShortLinks', 0, () => {
      expect(detectPlatform('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd'))
        .assertEqual(PlatformKind.XIAOHONGSHU);
      expect(detectPlatform('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd'))
        .assertEqual(PlatformKind.XIAOHONGSHU);
      expect(detectPlatform('https://xhslink.com/abcd')).assertEqual(PlatformKind.XIAOHONGSHU);
    });

    it('detectsDouyinWorkAndShortLinks', 0, () => {
      expect(detectPlatform('https://www.douyin.com/video/7301234567890123456')).assertEqual(PlatformKind.DOUYIN);
      expect(detectPlatform('https://www.douyin.com/note/7301234567890123456')).assertEqual(PlatformKind.DOUYIN);
      expect(detectPlatform('https://www.iesdouyin.com/share/video/7301234567890123456'))
        .assertEqual(PlatformKind.DOUYIN);
      expect(detectPlatform('https://v.douyin.com/iRNBh7kx/')).assertEqual(PlatformKind.DOUYIN);
    });

    it('stripsWechatSessionParamsButKeepsIdentity', 0, () => {
      expect(canonicalize('https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc&scene=126&sessionid=svr_1&clicktime=123&subscene=1'))
        .assertEqual('https://mp.weixin.qq.com/s?__biz=MzA1&idx=1&mid=10&sn=abc');
      expect(canonicalize('https://mp.weixin.qq.com/s/AbCdEf123?scene=126&chksm=xyz'))
        .assertEqual('https://mp.weixin.qq.com/s/AbCdEf123');
    });

    it('stripsXiaohongshuAndDouyinShareParams', 0, () => {
      expect(canonicalize('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd?xhsshare=copyLink&app_platform=android&appuid=1'))
        .assertEqual('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd');
      expect(canonicalize('https://www.douyin.com/video/7301234567890123456?u_code=abc&previous_at=1&modeFrom=user'))
        .assertEqual('https://www.douyin.com/video/7301234567890123456');
      expect(canonicalize('https://www.iesdouyin.com/share/video/7301234567890123456?u_code=abc'))
        .assertEqual('https://www.iesdouyin.com/share/video/7301234567890123456');
    });

    it('derivesNewPlatformKeys', 0, () => {
      expect(platformKeyOf('https://mp.weixin.qq.com/s/AbCdEf123')).assertEqual('wechat-mp:token:AbCdEf123');
      expect(platformKeyOf('https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123'))
        .assertEqual('wechat-mp:sn:abc123');
      expect(platformKeyOf('https://www.xiaohongshu.com/explore/64F0ABC123DEF4567890ABCD'))
        .assertEqual('xiaohongshu:note:64f0abc123def4567890abcd');
      expect(platformKeyOf('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd'))
        .assertEqual('xiaohongshu:note:64f0abc123def4567890abcd');
      expect(platformKeyOf('https://www.douyin.com/video/7301234567890123456'))
        .assertEqual('douyin:aweme:7301234567890123456');
      expect(platformKeyOf('https://www.douyin.com/note/7301234567890123456'))
        .assertEqual('douyin:aweme:7301234567890123456');
      expect(platformKeyOf('https://www.iesdouyin.com/share/video/7301234567890123456'))
        .assertEqual('douyin:aweme:7301234567890123456');
    });

    it('extractsNewPlatformTokensForDedupe', 0, () => {
      expect(platformTokenOf('https://mp.weixin.qq.com/s/AbCdEf123')).assertEqual('AbCdEf123');
      expect(platformTokenOf('https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123')).assertEqual('abc123');
      expect(platformTokenOf('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd'))
        .assertEqual('64f0abc123def4567890abcd');
      expect(platformTokenOf('https://www.douyin.com/video/7301234567890123456'))
        .assertEqual('7301234567890123456');
      expect(platformTokenOf('https://xhslink.com/abcd')).assertEqual('');
      expect(platformTokenOf('https://v.douyin.com/iRNBh7kx/')).assertEqual('');
    });

    it('mapsNewPlatformFolderNamesAndKindTags', 0, () => {
      expect(folderNameOf(PlatformKind.WECHAT_MP)).assertEqual('公众号');
      expect(folderNameOf(PlatformKind.XIAOHONGSHU)).assertEqual('小红书');
      expect(folderNameOf(PlatformKind.DOUYIN)).assertEqual('抖音');
      expect(platformKindTag(PlatformKind.WECHAT_MP)).assertEqual('platform:wechat-mp');
      expect(platformKindTag(PlatformKind.XIAOHONGSHU)).assertEqual('platform:xiaohongshu');
      expect(platformKindTag(PlatformKind.DOUYIN)).assertEqual('platform:douyin');
      expect(platformOfKindTag('platform:wechat-mp')).assertEqual(PlatformKind.WECHAT_MP);
      expect(platformOfKindTag('platform:xiaohongshu')).assertEqual(PlatformKind.XIAOHONGSHU);
      expect(platformOfKindTag('platform:douyin')).assertEqual(PlatformKind.DOUYIN);
    });

    it('buildsNewPlatformAppUris', 0, () => {
      expect(appUriOf('https://mp.weixin.qq.com/s/AbCdEf123')).assertEqual('');
      expect(appUriOf('https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123')).assertEqual('');
      expect(appUriOf('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd'))
        .assertEqual('xhsdiscover://item/64f0abc123def4567890abcd');
      expect(appUriOf('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd'))
        .assertEqual('xhsdiscover://item/64f0abc123def4567890abcd');
      expect(appUriOf('https://www.douyin.com/video/7301234567890123456'))
        .assertEqual('snssdk1128://aweme/detail/7301234567890123456');
      expect(appUriOf('https://www.iesdouyin.com/share/video/7301234567890123456'))
        .assertEqual('snssdk1128://aweme/detail/7301234567890123456');
      expect(appUriOf('https://v.douyin.com/iRNBh7kx/')).assertEqual('');
    });

    it('recognizesNewShortLinkHosts', 0, () => {
      expect(isShortLink('https://b23.tv/abcd123')).assertTrue();
      expect(isShortLink('https://xhslink.com/abcd')).assertTrue();
      expect(isShortLink('https://v.douyin.com/iRNBh7kx/')).assertTrue();
      expect(isShortLink('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd')).assertFalse();
      expect(isShortLink('https://www.douyin.com/video/7301234567890123456')).assertFalse();
      expect(isShortLink('https://mp.weixin.qq.com/s/AbCdEf123')).assertFalse();
      expect(isShortLink('https://t.cn/A6abcdEFG')).assertTrue();
      expect(isShortLink('https://weibo.com/1642591402/NabcdEfGh')).assertFalse();
    });

    it('detectsWeiboLongAndMobileLinks', 0, () => {
      expect(detectPlatform('https://weibo.com/1642591402/NabcdEfGh')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://video.weibo.com/show?fid=1034:4900000000000000'))
        .assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://m.weibo.cn/detail/5012345678901234')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://m.weibo.cn/status/5012345678901234')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://weibo.cn/status/5012345678901234')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://t.cn/A6abcdEFG')).assertEqual(PlatformKind.NONE);
    });

    it('stripsWeiboShareParams', 0, () => {
      expect(canonicalize('https://weibo.com/1642591402/NabcdEfGh?from=page_100505_profile&wvr=6&mod=noticeboard&type=comment'))
        .assertEqual('https://weibo.com/1642591402/NabcdEfGh');
      expect(canonicalize('https://m.weibo.cn/detail/5012345678901234?wx=1&share_from=app'))
        .assertEqual('https://m.weibo.cn/detail/5012345678901234');
      expect(canonicalize('https://weibo.cn/status/5012345678901234?from=home'))
        .assertEqual('https://weibo.cn/status/5012345678901234');
    });

    it('keepsWeiboArticleIdAndVideoFid', 0, () => {
      expect(canonicalize('https://weibo.com/ttarticle/p/show?id=2309404900000000000000&from=feed'))
        .assertEqual('https://weibo.com/ttarticle/p/show?id=2309404900000000000000');
      expect(canonicalize('https://video.weibo.com/show?fid=1034:4900000000000000&from=share'))
        .assertEqual('https://video.weibo.com/show?fid=1034:4900000000000000');
      expect(canonicalize('https://weibo.com/tv/show/1034:4900000000000000?from=feed'))
        .assertEqual('https://weibo.com/tv/show/1034:4900000000000000');
      expect(canonicalize('https://weibo.com/tv/show?fid=1034:4900000000000000&from=feed'))
        .assertEqual('https://weibo.com/tv/show?fid=1034:4900000000000000');
    });

    it('derivesWeiboKeys', 0, () => {
      expect(platformKeyOf('https://weibo.com/1642591402/NabcdEfGh?from=x'))
        .assertEqual('weibo:mid:NabcdEfGh');
      expect(platformKeyOf('https://m.weibo.cn/detail/5012345678901234'))
        .assertEqual('weibo:status:5012345678901234');
      expect(platformKeyOf('https://weibo.cn/status/5012345678901234'))
        .assertEqual('weibo:status:5012345678901234');
      expect(platformKeyOf('https://weibo.com/ttarticle/p/show?id=2309404900000000000000'))
        .assertEqual('weibo:article:2309404900000000000000');
      expect(platformKeyOf('https://weibo.com/tv/show/1034:4900000000000000'))
        .assertEqual('weibo:video:1034:4900000000000000');
      expect(platformKeyOf('https://weibo.com/tv/show?fid=1034:4900000000000000&from=x'))
        .assertEqual('weibo:video:1034:4900000000000000');
      expect(platformKeyOf('https://video.weibo.com/show?fid=1034:4900000000000000'))
        .assertEqual('weibo:video:1034:4900000000000000');
    });

    it('extractsWeiboTokensForDedupe', 0, () => {
      expect(platformTokenOf('https://weibo.com/1642591402/NabcdEfGh')).assertEqual('NabcdEfGh');
      expect(platformTokenOf('https://m.weibo.cn/detail/5012345678901234')).assertEqual('5012345678901234');
      expect(platformTokenOf('https://weibo.com/ttarticle/p/show?id=2309404900000000000000'))
        .assertEqual('2309404900000000000000');
      expect(platformTokenOf('https://weibo.com/tv/show?fid=1034:4900000000000000'))
        .assertEqual('1034:4900000000000000');
      expect(platformTokenOf('https://t.cn/A6abcdEFG')).assertEqual('');
    });

    it('mapsWeiboFolderNameAndKindTag', 0, () => {
      expect(folderNameOf(PlatformKind.WEIBO)).assertEqual('微博');
      expect(platformKindTag(PlatformKind.WEIBO)).assertEqual('platform:weibo');
      expect(platformOfKindTag('platform:weibo')).assertEqual(PlatformKind.WEIBO);
      expect(platformOfKindTag('platform:unknown')).assertEqual(PlatformKind.NONE);
    });

    it('buildsWeiboAppUris', 0, () => {
      expect(appUriOf('https://weibo.com/1642591402/NabcdEfGh'))
        .assertEqual('sinaweibo://detail?mblogid=NabcdEfGh');
      expect(appUriOf('https://m.weibo.cn/detail/5012345678901234'))
        .assertEqual('sinaweibo://detail?mblogid=5012345678901234');
      expect(appUriOf('https://weibo.com/ttarticle/p/show?id=2309404900000000000000')).assertEqual('');
      expect(appUriOf('https://weibo.com/tv/show/1034:4900000000000000')).assertEqual('');
    });

    it('buildsXhsContentFetchUrl', 0, () => {
      expect(xhsContentUrl('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd?xsec_token=CBUU%3D&app_platform=harmony&share_id=1'))
        .assertEqual('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?xsec_token=CBUU%3D');
      expect(xhsContentUrl('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?xsec_token=CBUU%3D&app_platform=android'))
        .assertEqual('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?xsec_token=CBUU%3D');
      expect(xhsContentUrl('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd'))
        .assertEqual('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd');
      const profile = 'https://www.xiaohongshu.com/user/profile/abc';
      expect(xhsContentUrl(profile)).assertEqual(profile);
      const shortLink = 'https://xhslink.cn/o/5PFkjPznuZa';
      expect(xhsContentUrl(shortLink)).assertEqual(shortLink);
      const nonXhs = 'https://example.com/explore/64f0abc123def4567890abcd';
      expect(xhsContentUrl(nonXhs)).assertEqual(nonXhs);
    });

    it('buildsXhsPageIdentity', 0, () => {
      const shortLink = 'https://xhslink.cn/o/5PFkjPznuZa';
      const noteUrl = 'https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?xsec_token=abc';
      const fromShort = xhsPageIdentity(shortLink, noteUrl);
      expect(fromShort.candidate).assertTrue();
      expect(fromShort.shortLink).assertTrue();
      expect(fromShort.noteId).assertEqual('64f0abc123def4567890abcd');

      const shortOnly = xhsPageIdentity(shortLink, shortLink);
      expect(shortOnly.candidate).assertTrue();
      expect(shortOnly.shortLink).assertTrue();
      expect(shortOnly.noteId).assertEqual('');

      const profile = 'https://www.xiaohongshu.com/user/profile/abc';
      expect(xhsPageIdentity(profile, profile).candidate).assertFalse();
      expect(xhsPageIdentity(noteUrl, noteUrl).candidate).assertTrue();
    });

    it('matchesSamePlatformPageAcrossUrlDrift', 0, () => {
      // The visible-session extractor compares platform identity, so a live
      // URL carrying share or risk-control params still updates the snapshot.
      expect(samePlatformPage('https://www.zhihu.com/question/123?utm_source=x',
        'https://www.zhihu.com/question/123')).assertTrue();
      expect(samePlatformPage('https://zhuanlan.zhihu.com/p/789',
        'https://zhuanlan.zhihu.com/p/789?share_code=xyz')).assertTrue();
      expect(samePlatformPage('https://www.zhihu.com/question/123',
        'https://www.zhihu.com/question/999')).assertFalse();
      expect(samePlatformPage('https://weibo.com/1642591402/NabcdEfGh?from=x',
        'https://weibo.com/1642591402/NabcdEfGh#comment')).assertTrue();
      expect(samePlatformPage('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd?xsec_token=a',
        'https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?share_id=b')).assertTrue();
      expect(samePlatformPage('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd',
        'https://www.xiaohongshu.com/explore/deadbeef1234567890abcdef')).assertFalse();
      expect(samePlatformPage('https://xhslink.cn/o/5PFkjPznuZa',
        'https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd')).assertFalse();
      expect(samePlatformPage('https://example.com/a', 'https://example.com/a')).assertFalse();
      expect(platformKeyOf('https://www.bilibili.com/opus/123'))
        .assertEqual('bilibili:/opus/123');
      expect(samePlatformPage('https://m.bilibili.com/opus/123?share_source=COPY',
        'https://www.bilibili.com/opus/123?spm_id_from=x')).assertTrue();
      expect(samePlatformPage('https://b23.tv/AbCdEf',
        'https://www.bilibili.com/opus/123')).assertTrue();
      expect(samePlatformPage('https://www.bilibili.com/opus/123',
        'https://www.bilibili.com/opus/456')).assertFalse();
    });

    it('recognizesBilibiliVideoPagesAndBuildsEmbedUrls', 0, () => {
      const bv = platformVideoOf('https://www.bilibili.com/video/BV1GJ411x7h7?spm_id_from=333');
      expect(bv === undefined).assertFalse();
      if (bv !== undefined) {
        expect(bv.kind).assertEqual(PlatformKind.BILIBILI);
        expect(bv.vid).assertEqual('BV1GJ411x7h7');
        expect(bv.page).assertEqual(1);
        expect(bv.playPageUrl).assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7');
      }
      const part = platformVideoOf('https://www.bilibili.com/video/BV1GJ411x7h7?p=3');
      expect(part === undefined).assertFalse();
      if (part !== undefined) {
        expect(part.vid).assertEqual('BV1GJ411x7h7');
        expect(part.page).assertEqual(3);
        expect(part.playPageUrl).assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7&page=3');
      }
      const av = platformVideoOf('https://www.bilibili.com/video/av170001');
      expect(av === undefined).assertFalse();
      if (av !== undefined) {
        expect(av.vid).assertEqual('av170001');
        expect(av.playPageUrl).assertEqual('https://player.bilibili.com/player.html?aid=170001');
      }
      const embed = platformVideoOf(
        'https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7&page=2&autoplay=0&danmaku=1');
      expect(embed === undefined).assertFalse();
      if (embed !== undefined) {
        expect(embed.kind).assertEqual(PlatformKind.BILIBILI);
        expect(embed.vid).assertEqual('BV1GJ411x7h7');
        expect(embed.page).assertEqual(2);
        expect(embed.playPageUrl).assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7&page=2');
      }
      const aidEmbed = platformVideoOf('https://player.bilibili.com/player.html?aid=170001&page=2');
      expect(aidEmbed === undefined).assertFalse();
      if (aidEmbed !== undefined) {
        expect(aidEmbed.vid).assertEqual('av170001');
        expect(aidEmbed.playPageUrl).assertEqual('https://player.bilibili.com/player.html?aid=170001&page=2');
      }
      expect(bilibiliEmbedPlayerUrl('av170001', 1))
        .assertEqual('https://player.bilibili.com/player.html?aid=170001');
      expect(bilibiliEmbedPlayerUrl('BV1GJ411x7h7', 1))
        .assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7');
    });

    it('rejectsNonVideoPagesForPlatformVideo', 0, () => {
      expect(platformVideoOf('https://www.bilibili.com/opus/1275976374287335448') === undefined).assertTrue();
      expect(platformVideoOf('https://t.bilibili.com/1275976374287335448') === undefined).assertTrue();
      expect(platformVideoOf('https://www.bilibili.com/bangumi/play/ep123') === undefined).assertTrue();
      expect(platformVideoOf('https://player.bilibili.com/player.html?cid=123') === undefined).assertTrue();
      expect(platformVideoOf('https://example.com/video/BV1GJ411x7h7') === undefined).assertTrue();
      expect(platformVideoOf('https://mp.weixin.qq.com/s/AbCdEf123') === undefined).assertTrue();
      expect(platformVideoOf('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd') === undefined)
        .assertTrue();
      expect(platformVideoOf('https://b23.tv/AbCdEf') === undefined).assertTrue();
      expect(platformVideoOf('not a url') === undefined).assertTrue();
    });

    it('recognizesWeiboAndDouyinVideoPages', 0, () => {
      const tv = platformVideoOf('https://weibo.com/tv/show/1034:4900000000000000?from=feed');
      expect(tv === undefined).assertFalse();
      if (tv !== undefined) {
        expect(tv.kind).assertEqual(PlatformKind.WEIBO);
        expect(tv.vid).assertEqual('1034:4900000000000000');
        expect(tv.playPageUrl).assertEqual('https://weibo.com/tv/show/1034:4900000000000000');
      }
      const query = platformVideoOf('https://weibo.com/tv/show?fid=1034:4900000000000000&from=x');
      expect(query === undefined).assertFalse();
      if (query !== undefined) {
        expect(query.vid).assertEqual('1034:4900000000000000');
        expect(query.playPageUrl).assertEqual('https://weibo.com/tv/show?fid=1034:4900000000000000');
      }
      const show = platformVideoOf('https://video.weibo.com/show?fid=1034:4900000000000000&from=share');
      expect(show === undefined).assertFalse();
      if (show !== undefined) {
        expect(show.vid).assertEqual('1034:4900000000000000');
        expect(show.playPageUrl).assertEqual('https://video.weibo.com/show?fid=1034:4900000000000000');
      }
      const douyin = platformVideoOf('https://www.douyin.com/video/7301234567890123456?u_code=abc');
      expect(douyin === undefined).assertFalse();
      if (douyin !== undefined) {
        expect(douyin.kind).assertEqual(PlatformKind.DOUYIN);
        expect(douyin.vid).assertEqual('7301234567890123456');
        expect(douyin.playPageUrl).assertEqual('https://www.douyin.com/video/7301234567890123456');
      }
      const shareForm = platformVideoOf('https://www.iesdouyin.com/share/video/7301234567890123456/');
      expect(shareForm === undefined).assertFalse();
      if (shareForm !== undefined) {
        expect(shareForm.vid).assertEqual('7301234567890123456');
      }
      expect(platformVideoOf('https://v.douyin.com/iRNBh7kx/') === undefined).assertTrue();
      expect(platformVideoOf('https://weibo.com/1642591402/NabcdEfGh') === undefined).assertTrue();
      expect(platformVideoOf('https://m.weibo.cn/detail/5012345678901234') === undefined).assertTrue();
    });
  });
}
