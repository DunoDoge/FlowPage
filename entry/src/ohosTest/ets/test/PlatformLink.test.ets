import { describe, it, expect } from '@ohos/hypium';
import {
  PlatformKind,
  appUriOf,
  canonicalize,
  detectPlatform,
  folderNameOf,
  isShortLink,
  platformKeyOf,
  platformKindTag,
  platformOfKindTag,
  platformTokenOf,
  samePlatformPage
} from '../../../main/ets/common/PlatformLink';
import { isBlockedPage } from '../../../main/ets/common/BlockedPage';

export default function platformLinkTest() {
  describe('PlatformLinkTest', () => {
    it('detectsBilibiliLongAndShortLinks', 0, () => {
      expect(detectPlatform('https://www.bilibili.com/video/BV1xx411c7mD')).assertEqual(PlatformKind.BILIBILI);
      expect(detectPlatform('https://b23.tv/abcd123')).assertEqual(PlatformKind.BILIBILI);
      expect(detectPlatform('https://m.bilibili.com/video/BV1xx411c7mD')).assertEqual(PlatformKind.BILIBILI);
      expect(isShortLink('https://b23.tv/abcd123')).assertTrue();
      expect(isShortLink('https://www.bilibili.com/video/BV1xx411c7mD')).assertFalse();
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
      expect(detectPlatform('https://xhslink.cn/o/1jBqMuy136M')).assertEqual(PlatformKind.XIAOHONGSHU);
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

    it('keepsXhsIdentityParamsWhileStrippingShareNoise', 0, () => {
      // xsec_token is the note's access credential (its loss degrades the
      // link to a login wall) and app_platform selects the og-carrying SSR
      // variant; per-share noise is still dropped.
      expect(canonicalize('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?xsec_token=CBUU_TOK%3D&app_platform=harmony&share_from_user_hidden=true&xsec_source=app_share&share_id=9&app_version=9.53.0'))
        .assertEqual('https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd?app_platform=harmony&xsec_token=CBUU_TOK=');
      expect(canonicalize('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd?xhsshare=copyLink&app_platform=android&appuid=1'))
        .assertEqual('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd?app_platform=android');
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
      expect(isShortLink('https://xhslink.cn/o/1jBqMuy136M')).assertTrue();
      expect(isShortLink('https://v.douyin.com/iRNBh7kx/')).assertTrue();
      expect(isShortLink('https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd')).assertFalse();
      expect(isShortLink('https://www.douyin.com/video/7301234567890123456')).assertFalse();
      expect(isShortLink('https://mp.weixin.qq.com/s/AbCdEf123')).assertFalse();
      expect(isShortLink('https://t.cn/A6abcdEFG')).assertTrue();
    });

    it('detectsWeiboLinksAndRules', 0, () => {
      expect(detectPlatform('https://weibo.com/1642591402/NabcdEfGh')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://video.weibo.com/show?fid=1034:4900000000000000'))
        .assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://m.weibo.cn/detail/5012345678901234')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://weibo.cn/status/5012345678901234')).assertEqual(PlatformKind.WEIBO);
      expect(detectPlatform('https://t.cn/A6abcdEFG')).assertEqual(PlatformKind.NONE);
      expect(canonicalize('https://weibo.com/1642591402/NabcdEfGh?from=page_100505_profile&wvr=6'))
        .assertEqual('https://weibo.com/1642591402/NabcdEfGh');
      expect(canonicalize('https://weibo.com/ttarticle/p/show?id=2309404900000000000000&from=feed'))
        .assertEqual('https://weibo.com/ttarticle/p/show?id=2309404900000000000000');
      expect(canonicalize('https://video.weibo.com/show?fid=1034:4900000000000000&from=share'))
        .assertEqual('https://video.weibo.com/show?fid=1034:4900000000000000');
      expect(platformKeyOf('https://weibo.com/1642591402/NabcdEfGh')).assertEqual('weibo:mid:NabcdEfGh');
      expect(platformKeyOf('https://m.weibo.cn/detail/5012345678901234'))
        .assertEqual('weibo:status:5012345678901234');
      expect(platformTokenOf('https://weibo.com/1642591402/NabcdEfGh')).assertEqual('NabcdEfGh');
      expect(folderNameOf(PlatformKind.WEIBO)).assertEqual('微博');
      expect(platformKindTag(PlatformKind.WEIBO)).assertEqual('platform:weibo');
      expect(platformOfKindTag('platform:weibo')).assertEqual(PlatformKind.WEIBO);
      expect(appUriOf('https://weibo.com/1642591402/NabcdEfGh'))
        .assertEqual('sinaweibo://detail?mblogid=NabcdEfGh');
    });

    it('matchesBilibiliVisibleExtractPages', 0, () => {
      expect(samePlatformPage('https://m.bilibili.com/opus/123?share_source=COPY',
        'https://www.bilibili.com/opus/123?spm_id_from=x')).assertTrue();
      expect(samePlatformPage('https://b23.tv/AbCdEf',
        'https://www.bilibili.com/opus/123')).assertTrue();
      expect(samePlatformPage('https://www.bilibili.com/opus/123',
        'https://www.bilibili.com/opus/456')).assertFalse();
      expect(samePlatformPage('https://www.bilibili.com/video/BV1xx411c7mD',
        'https://www.bilibili.com/video/BV1xx411c7mD?p=1')).assertTrue();
    });

    it('matchesDouyinVisibleExtractPages', 0, () => {
      // Share page jumps to the www page in ArkWeb; identity is the aweme id.
      expect(samePlatformPage('https://www.iesdouyin.com/share/video/7715721874362651237/',
        'https://www.douyin.com/video/7715721874362651237')).assertTrue();
      expect(samePlatformPage('https://www.iesdouyin.com/share/note/7715721874362651237',
        'https://www.douyin.com/note/7715721874362651237')).assertTrue();
      expect(samePlatformPage('https://www.douyin.com/video/7715721874362651237',
        'https://www.douyin.com/video/9998887776665554443')).assertFalse();
    });

    it('matchesWeiboRedirectedTokenForm', 0, () => {
      // A mobile client redirects the PC /<uid>/<token> form to
      // m.weibo.cn/status/<same token>; the token is string-equal so the
      // write-back gate and the save-side dedupe must recognize it
      // (real-device 6.2 finding: transient fallback instead of write-back).
      expect(samePlatformPage('https://weibo.com/7507837327/RuFW7xdvN',
        'https://m.weibo.cn/status/RuFW7xdvN?jumpfrom=weibocom')).assertTrue();
      expect(platformKeyOf('https://m.weibo.cn/status/RuFW7xdvN'))
        .assertEqual('weibo:mid:RuFW7xdvN');
      expect(platformTokenOf('https://m.weibo.cn/status/RuFW7xdvN')).assertEqual('RuFW7xdvN');
      // Numeric mobile status ids stay underivable from the PC mid token.
      expect(samePlatformPage('https://weibo.com/7507837327/RuFW7xdvN',
        'https://m.weibo.cn/status/5173546826684096')).assertFalse();
      // 10-25 digit numerics in the status path keep the numeric-id semantics.
      expect(platformKeyOf('https://m.weibo.cn/status/5012345678901234'))
        .assertEqual('weibo:status:5012345678901234');
    });

    it('detectsVisitorWalls', 0, () => {
      expect(isBlockedPage('Sina Visitor System', '<html></html>')).assertTrue();
      expect(isBlockedPage('', '<a href="https://passport.weibo.com/visitor/visitor">x</a>')).assertTrue();
      expect(isBlockedPage('某条微博 - 微博', '<html>正文</html>')).assertFalse();
    });
  });
}