import { describe, it, expect } from '@ohos/hypium';
import { ArticleBlockType } from '../main/ets/model/Article';
import { MetadataResult } from '../main/ets/model/MetadataResult';
import {
  applyBilibiliOpusExtraction,
  opusDetailJsonOf,
  parseBilibiliOpus,
  shouldWriteBilibiliOpusSnapshot
} from '../main/ets/common/BilibiliOpus';
import { BilibiliOpusExtractService } from '../main/ets/core/service/BilibiliOpusExtractService';

const OPUS_DETAIL: string =
  '{"id_str":"1275976374287335448","modules":[' +
  '{"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"帕姆展览馆"}},' +
  '{"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[' +
  '{"para_type":1,"text":{"nodes":[' +
  '{"type":"TEXT_NODE_TYPE_RICH","rich":{"text":"#崩坏星穹铁道#","orig_text":"#崩坏星穹铁道#"}},' +
  '{"type":"TEXT_NODE_TYPE_WORD","word":{"words":" 「帕姆展览馆 | 此刻，将群星付之一笑•其二」\\n\\n' +
  '「出发吧。用我们的声音，去改写银河的未来。」"}}' +
  ']}},' +
  '{"para_type":2,"pic":{"pics":[' +
  '{"url":"http:\\u002F\\u002Fi0.hdslb.com\\u002Fa.jpg","width":1920,"height":1080},' +
  '{"url":"https:\\u002F\\u002Fi0.hdslb.com\\u002Fa.jpg","width":1920,"height":1080},' +
  '{"url":"https:\\u002F\\u002Fi0.hdslb.com\\u002Fb.jpg","width":1280,"height":720}' +
  ']}},' +
  '{"para_type":6,"link_card":{"card":{"type":"LINK_CARD_TYPE_COMMON","common":' +
  '{"title":"崩坏：星穹铁道","desc1":"角色扮演\\u002F箱庭\\u002F二次元",' +
  '"desc2":"全新4.7版本「此刻，将群星付之一笑」现已推出！"}}}}' +
  ']}},' +
  '{"module_type":"MODULE_TYPE_STAT","module_stat":{"like":{"count":17834}}}' +
  ']}';

const WWW_STATE: string = `{"detail":${OPUS_DETAIL}}`;
const M_STATE: string = `{"opus":{"id":"1275976374287335448","detail":${OPUS_DETAIL}}}`;
const RAW_HTML: string = `<html><body><script>window.__INITIAL_STATE__=${OPUS_DETAIL}</script></body></html>`;

export default function bilibiliOpusTest() {
  describe('BilibiliOpusTest', () => {
    it('parsesTextParagraphsWithoutChrome', 0, () => {
      const extraction = parseBilibiliOpus(WWW_STATE);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      const paragraphs = extraction.article.blocks.filter((block) =>
        block.type === ArticleBlockType.PARAGRAPH);
      expect(paragraphs.length).assertEqual(2);
      expect(paragraphs[0].text).assertEqual('#崩坏星穹铁道# 「帕姆展览馆 | 此刻，将群星付之一笑•其二」');
      expect(paragraphs[1].text).assertEqual('「出发吧。用我们的声音，去改写银河的未来。」');
      expect(extraction.title).assertEqual('帕姆展览馆');
      const plain = extraction.article.plainText();
      expect(plain.indexOf('收起')).assertEqual(-1);
      expect(plain.indexOf('查看大图')).assertEqual(-1);
      expect(plain.indexOf('崩坏：星穹铁道')).assertEqual(-1);
      expect(plain.indexOf('角色扮演')).assertEqual(-1);
    });

    it('restoresLineBreaksNoLiteralEscape', 0, () => {
      const extraction = parseBilibiliOpus(WWW_STATE);
      if (extraction === undefined) {
        expect(false).assertTrue();
        return;
      }
      const plain = extraction.article.plainText();
      expect(plain.indexOf('\\n')).assertEqual(-1);
      expect(plain.indexOf('\n\n')).assertTrue();
    });

    it('normalizesWwwMAndDetailRoots', 0, () => {
      const www = parseBilibiliOpus(WWW_STATE);
      const m = parseBilibiliOpus(M_STATE);
      const detailOnly = parseBilibiliOpus(OPUS_DETAIL);
      const html = parseBilibiliOpus(RAW_HTML);
      expect(www !== undefined).assertTrue();
      expect(m !== undefined).assertTrue();
      expect(detailOnly !== undefined).assertTrue();
      expect(html !== undefined).assertTrue();
      if (www === undefined || m === undefined || detailOnly === undefined || html === undefined) {
        return;
      }
      const expected = www.article.plainText();
      expect(m.article.plainText()).assertEqual(expected);
      expect(detailOnly.article.plainText()).assertEqual(expected);
      expect(html.article.plainText()).assertEqual(expected);
    });

    it('upgradesAndDeduplicatesImages', 0, () => {
      const extraction = parseBilibiliOpus(WWW_STATE);
      if (extraction === undefined) {
        expect(false).assertTrue();
        return;
      }
      const images = extraction.article.blocks.filter((block) => block.type === ArticleBlockType.IMAGE);
      expect(images.length).assertEqual(2);
      expect(images[0].imageUrl).assertEqual('https://i0.hdslb.com/a.jpg');
      expect(images[0].imageWidth).assertEqual(1920);
      expect(images[0].imageHeight).assertEqual(1080);
      expect(images[1].imageUrl).assertEqual('https://i0.hdslb.com/b.jpg');
    });

    it('extractsDetailFromBothStateRoots', 0, () => {
      expect(opusDetailJsonOf(WWW_STATE).length > 0).assertTrue();
      expect(opusDetailJsonOf(M_STATE).length > 0).assertTrue();
      expect(opusDetailJsonOf(OPUS_DETAIL).length > 0).assertTrue();
      expect(opusDetailJsonOf('{"detail":{"id_str":"1","modules":[]}}').length > 0).assertTrue();
    });

    it('returnsUndefinedWithoutContentModule', 0, () => {
      expect(parseBilibiliOpus('{"detail":{"id_str":"1","modules":[]}}') === undefined).assertTrue();
      expect(parseBilibiliOpus('') === undefined).assertTrue();
    });

    it('parsesVideoModuleIntoLeadingVideoBlock', 0, () => {
      const state = '{"detail":{"id_str":"1","modules":[' +
        '{"module_type":"MODULE_TYPE_VIDEO","module_content":{"archive":{' +
        '"aid":170001,"bvid":"BV1GJ411x7h7","cid":279847,"title":"视频标题",' +
        '"cover":"http://i2.hdslb.com/bfs/archive/v.jpg","desc":"视频简介\\n第二行","duration":315,' +
        '"stat":{"aid":170001,"view":100},"dimension":{"width":1920,"height":1080}}}},' +
        '{"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[' +
        '{"para_type":1,"text":{"nodes":[' +
        '{"type":"TEXT_NODE_TYPE_WORD","word":{"words":"视频动态的正文"}}]}}]}}' +
        ']}}';
      const extraction = parseBilibiliOpus(state);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      expect(extraction.article.blocks.length).assertEqual(2);
      const video = extraction.article.blocks[0];
      expect(video.type).assertEqual(ArticleBlockType.VIDEO);
      expect(video.videoPlatform).assertEqual('platform:bilibili');
      expect(video.videoVid).assertEqual('BV1GJ411x7h7');
      expect(video.videoPageUrl).assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7');
      expect(video.videoCover).assertEqual('https://i2.hdslb.com/bfs/archive/v.jpg');
      expect(video.videoTitle).assertEqual('视频标题');
      expect(video.videoDuration).assertEqual(315);
      expect(video.videoDesc).assertEqual('视频简介\n第二行');
      expect(extraction.article.blocks[1].type).assertEqual(ArticleBlockType.PARAGRAPH);
    });

    it('parsesVideoOnlyDynamic', 0, () => {
      const state = '{"detail":{"id_str":"1","modules":[' +
        '{"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"纯视频动态"}},' +
        '{"module_type":"MODULE_TYPE_VIDEO","module_content":{"archive":{' +
        '"aid":170001,"bvid":"BV1GJ411x7h7","title":"视频标题",' +
        '"cover":"https://i2.hdslb.com/bfs/archive/v.jpg","duration":315}}}' +
        ']}}';
      const extraction = parseBilibiliOpus(state);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      expect(extraction.title).assertEqual('纯视频动态');
      expect(extraction.article.blocks.length).assertEqual(1);
      expect(extraction.article.blocks[0].type).assertEqual(ArticleBlockType.VIDEO);
    });

    it('fallsBackToFlatVideoShapeAndAidIdentity', 0, () => {
      const state = '{"detail":{"id_str":"1","modules":[' +
        '{"module_type":"MODULE_TYPE_VIDEO","module_content":{' +
        '"aid":170001,"title":"旧形态视频","cover":"//i2.hdslb.com/bfs/archive/f.jpg","duration":42}}' +
        ']}}';
      const extraction = parseBilibiliOpus(state);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      const video = extraction.article.blocks[0];
      expect(video.videoVid).assertEqual('av170001');
      expect(video.videoPageUrl).assertEqual('https://player.bilibili.com/player.html?aid=170001');
      expect(video.videoCover).assertEqual('https://i2.hdslb.com/bfs/archive/f.jpg');
    });

    it('dedupesRepeatedVideosAndSkipsIdentityless', 0, () => {
      const state = '{"detail":{"id_str":"1","modules":[' +
        '{"module_type":"MODULE_TYPE_VIDEO","module_content":{"archive":{' +
        '"aid":170001,"bvid":"BV1GJ411x7h7","title":"v","cover":"","duration":1}}},' +
        '{"module_type":"MODULE_TYPE_VIDEO","module_content":{"archive":{' +
        '"aid":170001,"bvid":"BV1GJ411x7h7","title":"v","cover":"","duration":1}}},' +
        '{"module_type":"MODULE_TYPE_VIDEO","module_content":{"archive":{' +
        '"title":"no identity"}}}' +
        ']}}';
      const extraction = parseBilibiliOpus(state);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      const videos = extraction.article.blocks.filter((block) =>
        block.type === ArticleBlockType.VIDEO);
      expect(videos.length).assertEqual(1);
    });

    it('serviceSyncFallbackExtracts', 0, () => {
      const extraction = BilibiliOpusExtractService.extractSync(WWW_STATE);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      expect(extraction.article.blocks.length > 0).assertTrue();
      expect(extraction.article.plainText().indexOf('收起')).assertEqual(-1);
    });

    it('keepsSingleNewlineInsideOneBlock', 0, () => {
      const state = '{"detail":{"id_str":"1","modules":[{"module_type":"MODULE_TYPE_CONTENT",' +
        '"module_content":{"paragraphs":[{"para_type":1,"text":{"nodes":[' +
        '{"type":"TEXT_NODE_TYPE_WORD","word":{"words":"line1\\nline2"}}]}}]}}]}}';
      const extraction = parseBilibiliOpus(state);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      const paragraphs = extraction.article.blocks.filter((block) =>
        block.type === ArticleBlockType.PARAGRAPH);
      expect(paragraphs.length).assertEqual(1);
      expect(paragraphs[0].text).assertEqual('line1\nline2');
    });

    it('capsImagesAtOneHundred', 0, () => {
      let pics = '';
      for (let i = 0; i < 101; i++) {
        const separator = i === 0 ? '' : ',';
        pics = `${pics}${separator}{"url":"https:\\u002F\\u002Fimg.hdslb.com\\u002F${i}.jpg",` +
          `"width":1,"height":1}`;
      }
      const state = `{"detail":{"id_str":"1","modules":[{"module_type":"MODULE_TYPE_CONTENT",` +
        `"module_content":{"paragraphs":[{"para_type":2,"pic":{"pics":[${pics}]}}]}}]}}`;
      const extraction = parseBilibiliOpus(state);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      const images = extraction.article.blocks.filter((block) =>
        block.type === ArticleBlockType.IMAGE);
      expect(images.length).assertEqual(100);
    });

    it('fillsMetadataResultFromExtraction', 0, () => {
      const extraction = parseBilibiliOpus(WWW_STATE);
      const result = new MetadataResult();
      expect(applyBilibiliOpusExtraction(extraction, result, true)).assertTrue();
      expect(result.success).assertTrue();
      expect(result.article.blocks.length > 0).assertTrue();
      expect(result.description.length > 0).assertTrue();

      const off = new MetadataResult();
      expect(applyBilibiliOpusExtraction(extraction, off, false)).assertTrue();
      expect(off.article.blocks.length).assertEqual(0);

      const missing = new MetadataResult();
      expect(applyBilibiliOpusExtraction(undefined, missing, true)).assertFalse();
      expect(missing.success).assertFalse();
    });

    it('decidesOpusSnapshotWrite', 0, () => {
      expect(shouldWriteBilibiliOpusSnapshot(true, true, true)).assertTrue();
      expect(shouldWriteBilibiliOpusSnapshot(true, false, true)).assertFalse();
      expect(shouldWriteBilibiliOpusSnapshot(false, true, true)).assertFalse();
      expect(shouldWriteBilibiliOpusSnapshot(true, true, false)).assertFalse();
    });
  });
}
