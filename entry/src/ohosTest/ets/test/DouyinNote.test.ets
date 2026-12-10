import { describe, it, expect } from '@ohos/hypium';
import { ArticleBlockType } from '../../../main/ets/model/Article';
import {
  DouyinExtraction,
  douyinExtractionFromDetail,
  douyinNoteDocument,
  parseDouyinDetail
} from '../../../main/ets/common/DouyinNote';

// Real capture from an ArkWeb douyin video page (spike round 6, transcribed in
// openspec/changes/douyin-extract/assets/aweme-detail-video.json).
const VIDEO_DETAIL: string = `{"status_code": 0, "aweme_detail": {"aweme_id": "7715721874362651237", "desc": "福建一座漂浮在大海上的村庄，不足一平方公里小岛上密密麻麻建满房子，这里四面环海出入只能坐船#福建莆田 #筶杯村 #海上村庄", "create_time": 1796456490, "duration": 1856200, "media_type": 4, "author": {"uid": "63217778210", "sec_uid": "MS4wLjABAAAAKKZ3btlKEVaD9gmdhZIaIwSET4AMPsWqKBpzbZNflb4", "nickname": "采云飘飘"}, "statistics": {"digg_count": 28912, "comment_count": 1930, "collect_count": 7064, "share_count": 2783}, "text_extra": [{"hashtag_id": "1576637219568653", "hashtag_name": "福建莆田", "start": 45, "end": 50, "type": 1}, {"hashtag_id": "1768914368159752", "hashtag_name": "筶杯村", "start": 51, "end": 55, "type": 1}, {"hashtag_id": "1671280661676039", "hashtag_name": "海上村庄", "start": 56, "end": 61, "type": 1}], "video": {"duration": 1856200, "format": "dash", "cover": {"height": 720, "uri": "image-cut-tos-priv/9fb54a1864ec4fc3d8b5f35d94072cb1", "url_list": ["https://p3-pc-sign.douyinpic.com/image-cut-tos-priv/9fb54a1864ec4fc3d8b5f35d94072cb1~tplv-dy-resize-origshort-autoq-75:330.jpeg?lk3s=138a59ce&x-expires=2112102000&x-signature=6P%2FewwNIV1XQTKBEK%2B%2BSqq%2BP%2F6w%3D&from=327834062&s=PackSourceEnum_AWEME_DETAIL&se=false&sc=cover&biz_tag=pcweb_cover&l=20261208231108231DA5545F7B6402F43F"], "width": 720}, "cover_original_scale": {"height": 360, "uri": "tos-cn-i-0813c000-ce/oQEATrlA6CeAow9O00IAAiiEAwBuhEAmGfXUCn", "url_list": ["https://p3-pc-sign.douyinpic.com/tos-cn-i-0813c000-ce/oQEATrlA6CeAow9O00IAAiiEAwBuhEAmGfXUCn~tplv-dy-360p.jpeg?lk3s=138a59ce&x-expires=1797951600&x-signature=zIGCIaje5bqCf%2BfAKHl1c8Gw1JE%3D&from=327834062&s=PackSourceEnum_AWEME_DETAIL&se=false&sc=origin_cover&biz_tag=pcweb_cover&l=20261208231108231DA5545F7B6402F43F"], "width": 640}, "download_addr": {"data_size": 870733485, "file_cs": "c:0-1993038-0a5e", "height": 720, "uri": "v2700fgi0000dc9rje7og65h47o470sg", "url_list": ["https://v26-web.douyinvod.com/b8be1825dbd4dfef62aa982bced9326d/6b184f7c/video/tos/cn/tos-cn-ve-15c000-ce/oIZ53IexTEWAyzE0edI2DLJB7JjGhgNOCQeUHB/?a=6383&ch=26&cr=3&dr=0&lr=all&cd=0%7C0%7C0%7C3&cv=1&br=3658&bt=3658&cs=0&ds=3&ft=AJkeU_TERR0sTHC4NDv2Nc0iPMgzbLVMQzWU_4A2xqGJNv7TGW&mime_type=video_mp4&qs=0&rc=Mzs8ZzpkNTdnOGU1ZDY5NkBpajM3Oms5cmh1ZjMzbGkzNUAzYF5eXl4wX2AxYmA0NDNjYSNwNGwxMmQ0ZzZhLS1kLTRzcw%3D%3D&btag=80000e00038000&cquery=100x_100z_100o_100w_100B&dy_q=1796742668&feature_id=93c5283e1794c821af5e0ee1411bec9d&l=20261208231108231DA5545F7B6402F43F"], "width": 720}, "bit_rate": [{"bit_rate": 3768437, "duration": null, "width": null, "height": null, "play_addr": {"data_size": 874371739, "file_cs": "c:0-1508364-564a", "file_hash": "3f99a63e3e70dde21408645e6bcf6899", "height": 1080, "res_enum": 1080, "uri": "v2700fgi0000dc9rje7og65h47o470sg", "url_key": "v2700fgi0000dc9rje7og65h47o470sg_h264_1080p_3768437", "url_list": ["https://v26-web.douyinvod.com/c9cdb832ce74a936cf7d4d1d5c037469/6b184f7c/video/tos/cn/tos-cn-ve-15c000-ce/o8BkdfgfDEYrF3BA4UEW78IREBnEQ5Dwio95mA/?a=6383&ch=26&cr=3&dr=0&lr=all&cd=0%7C0%7C0%7C3&cv=1&br=3680&bt=3680&cs=0&ds=4&ft=AJkeU_TERR0sTHC4NDv2Nc0iPMgzbLVMQzWU_4A2xqGJNv7TGW&mime_type=video_mp4&qs=0&rc=OjM0M2ZnNGdkNTRoMzg5ZkBpajM3Oms5cmh1ZjMzbGkzNUBiM14zMF5iXjAxLjY2MzUxYSNwNGwxMmQ0ZzZhLS1kLTRzcw%3D%3D&btag=80000e00038000&cquery=100z_100o_100w_100B_100x&dy_q=1796742668&feature_id=37f92ebd2877ae8e7eba995d406c5150&l=20261208231108231DA5545F7B6402F43F"], "width": 1920}}]}}}`;

const PAGE_URL: string = 'https://www.iesdouyin.com/share/video/7715721874362651237/';
// Gallery shape is unverified on device; the fixture below only exercises the
// defensive parsing contract (https upgrade + dedupe + native dimensions).
const GALLERY_DETAIL: string =
  '{"status_code":0,"aweme_detail":{"aweme_id":"7712345678901234567","desc":"三张图",' +
    '"media_type":2,"images":[' +
    '{"url_list":["http://p3-pc-sign.douyinpic.com/a.jpeg"],"width":1080,"height":1440},' +
    '{"url_list":["https://p3-pc-sign.douyinpic.com/a.jpeg"],"width":1080,"height":1440},' +
    '{"url_list":["https://p3-pc-sign.douyinpic.com/b.jpeg"],"width":720,"height":720}]}}';
const NO_HASHTAG_DETAIL: string =
  '{"status_code":0,"aweme_detail":{"aweme_id":"7712345678901234568",' +
    '"desc":"一段没有话题的正文","duration":15000,"media_type":4,"video":' +
    '{"cover":{"url_list":["https://p3-pc-sign.douyinpic.com/c.jpeg"]}}}}';
const ALL_HASHTAG_DETAIL: string =
  '{"status_code":0,"aweme_detail":{"aweme_id":"7712345678901234569",' +
    '"desc":"#美食 #旅行","media_type":4,"video":' +
    '{"cover":{"url_list":["https://p3-pc-sign.douyinpic.com/d.jpeg"]}}}}';
const EMPTY_WORK_DETAIL: string =
  '{"status_code":0,"aweme_detail":{"aweme_id":"7712345678901234570",' +
    '"desc":"","media_type":0}}';
// Mobile-form share pages (douyin_ug app on phone/tablet) carry no www
// detail XHR; the work hydrates via SSR and reaches the parser as the
// videoInfoRes envelope (status_code + item_list, real key order kept).
const ITEMINFO_DETAIL: string =
  '{"extra":{},"filter_list":[],"is_oversea":0,"item_list":[' +
    '{"aweme_id":"7715699626607485427",' +
    '"desc":"小狗别以为叫得最凶，其实是胆子最小，靠气势给自己壮胆呢#小土狗真的很可",' +
    '"duration":30123,"media_type":4,' +
    '"text_extra":[{"hashtag_name":"小土狗真的很可","start":25,"end":32,"type":1}],' +
    '"video":{"duration":30123,"cover":' +
    '{"url_list":["https://p3-pc-sign.douyinpic.com/e.jpeg"]}}}],"status_code":0}';
const ITEMINFO_PAGE_URL: string =
  'https://www.iesdouyin.com/share/video/7715699626607485427/';
const CAPTION: string =
  '福建一座漂浮在大海上的村庄，不足一平方公里小岛上密密麻麻建满房子，这里四面环海出入只能坐船' +
    '#福建莆田 #筶杯村 #海上村庄';
const TITLE: string =
  '福建一座漂浮在大海上的村庄，不足一平方公里小岛上密密麻麻建满房子，这里四面环海出入只能坐船';

export default function douyinNoteTest() {
  describe('DouyinNoteTest', () => {
    it('parsesVideoWorkFullFields', 0, () => {
      const work = parseDouyinDetail(VIDEO_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      expect(work.awemeId).assertEqual('7715721874362651237');
      expect(work.caption).assertEqual(CAPTION);
      expect(work.title).assertEqual(TITLE);
      expect(work.hashtags.length).assertEqual(3);
      expect(work.hashtags[0]).assertEqual('福建莆田');
      expect(work.hashtags[1]).assertEqual('筶杯村');
      expect(work.hashtags[2]).assertEqual('海上村庄');
      expect(work.mediaType).assertEqual(4);
      expect(work.isVideo).assertTrue();
      // The payload duration is milliseconds: 1856200ms → 1856s.
      expect(work.durationSeconds).assertEqual(1856);
      expect(work.coverUrl.startsWith('https://p3-pc-sign.douyinpic.com/image-cut-tos-priv/'))
        .assertTrue();
      expect(work.images.length).assertEqual(0);
    });

    it('buildsVideoDocumentBlocks', 0, () => {
      const work = parseDouyinDetail(VIDEO_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      const document = douyinNoteDocument(work, PAGE_URL);
      expect(document.blocks.length).assertEqual(2);
      // Body keeps the caption verbatim, hashtags included (design D7).
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual(CAPTION);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('platform:douyin');
      expect(document.blocks[1].videoPageUrl).assertEqual(PAGE_URL);
      expect(document.blocks[1].videoVid).assertEqual('7715721874362651237');
      expect(document.blocks[1].videoCover).assertEqual(work.coverUrl);
      expect(document.blocks[1].videoTitle).assertEqual(TITLE);
      expect(document.blocks[1].videoDuration).assertEqual(1856);
      expect(document.blocks[1].videoDesc).assertEqual('');
    });

    it('fallsBackToCanonicalPlayPageWithoutPageUrl', 0, () => {
      const work = parseDouyinDetail(VIDEO_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      const document = douyinNoteDocument(work);
      expect(document.blocks[1].videoPageUrl)
        .assertEqual('https://www.douyin.com/video/7715721874362651237');
    });

    it('parsesGalleryWorkWithDedupeAndHttpsUpgrade', 0, () => {
      const work = parseDouyinDetail(GALLERY_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      expect(work.isVideo).assertFalse();
      expect(work.images.length).assertEqual(2);
      expect(work.images[0].url).assertEqual('https://p3-pc-sign.douyinpic.com/a.jpeg');
      expect(work.images[0].width).assertEqual(1080);
      expect(work.images[0].height).assertEqual(1440);
      expect(work.images[1].url).assertEqual('https://p3-pc-sign.douyinpic.com/b.jpeg');
      const document = douyinNoteDocument(work);
      expect(document.blocks.length).assertEqual(3);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('三张图');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
      expect(document.blocks[1].imageUrl).assertEqual('https://p3-pc-sign.douyinpic.com/a.jpeg');
      expect(document.blocks[1].imageWidth).assertEqual(1080);
      expect(document.blocks[2].imageUrl).assertEqual('https://p3-pc-sign.douyinpic.com/b.jpeg');
    });

    it('keepsCaptionWithoutHashtagsAsTitle', 0, () => {
      const work = parseDouyinDetail(NO_HASHTAG_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      expect(work.title).assertEqual('一段没有话题的正文');
      expect(work.hashtags.length).assertEqual(0);
      expect(work.durationSeconds).assertEqual(15);
      expect(work.coverUrl).assertEqual('https://p3-pc-sign.douyinpic.com/c.jpeg');
    });

    it('keepsFullCaptionAsTitleWhenAllHashtags', 0, () => {
      const work = parseDouyinDetail(ALL_HASHTAG_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      expect(work.title).assertEqual('#美食 #旅行');
      const document = douyinNoteDocument(work);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('#美食 #旅行');
    });

    it('parsesIteminfoChannelWork', 0, () => {
      const work = parseDouyinDetail(ITEMINFO_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      expect(work.awemeId).assertEqual('7715699626607485427');
      expect(work.caption)
        .assertEqual('小狗别以为叫得最凶，其实是胆子最小，靠气势给自己壮胆呢#小土狗真的很可');
      expect(work.title)
        .assertEqual('小狗别以为叫得最凶，其实是胆子最小，靠气势给自己壮胆呢');
      expect(work.hashtags.length).assertEqual(1);
      expect(work.hashtags[0]).assertEqual('小土狗真的很可');
      expect(work.mediaType).assertEqual(4);
      expect(work.isVideo).assertTrue();
      expect(work.durationSeconds).assertEqual(30);
      expect(work.coverUrl).assertEqual('https://p3-pc-sign.douyinpic.com/e.jpeg');
    });

    it('buildsIteminfoDocumentBlocks', 0, () => {
      const work = parseDouyinDetail(ITEMINFO_DETAIL);
      expect(work !== undefined).assertTrue();
      if (work === undefined) {
        return;
      }
      const document = douyinNoteDocument(work, ITEMINFO_PAGE_URL);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPageUrl).assertEqual(ITEMINFO_PAGE_URL);
      expect(document.blocks[1].videoVid).assertEqual('7715699626607485427');
      expect(document.blocks[1].videoDuration).assertEqual(30);
    });

    it('rejectsEmptyItemList', 0, () => {
      expect(parseDouyinDetail('{"status_code":0,"item_list":[]}') === undefined)
        .assertTrue();
    });

    it('rejectsBadPayloads', 0, () => {
      expect(parseDouyinDetail('{"status_code":9,"aweme_detail":{"aweme_id":"1"}}') === undefined)
        .assertTrue();
      expect(parseDouyinDetail('{"status_code":0}') === undefined).assertTrue();
      expect(parseDouyinDetail('{"status_code":0,"aweme_detail":{"desc":"no id"}}') === undefined)
        .assertTrue();
      expect(parseDouyinDetail('') === undefined).assertTrue();
      expect(parseDouyinDetail('not json at all') === undefined).assertTrue();
    });

    it('extractionWiresTitleTagsAndArticle', 0, () => {
      const extraction: DouyinExtraction | undefined =
        douyinExtractionFromDetail(VIDEO_DETAIL, PAGE_URL);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      expect(extraction.title).assertEqual(TITLE);
      expect(extraction.tags.length).assertEqual(3);
      expect(extraction.tags[0]).assertEqual('福建莆田');
      expect(extraction.article.blocks.length).assertEqual(2);
      expect(douyinExtractionFromDetail(EMPTY_WORK_DETAIL) === undefined).assertTrue();
      expect(douyinExtractionFromDetail('{"status_code":9}') === undefined).assertTrue();
    });
  });
}
