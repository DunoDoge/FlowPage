import { describe, it, expect } from '@ohos/hypium';
import { ArticleBlockType } from '../main/ets/model/Article';
import { parseBilibiliViewPayload } from '../main/ets/core/service/BilibiliMetadata';

const VIEW_PAYLOAD: string =
  '{"code":0,"message":"0","ttl":1,"data":{"bvid":"BV1GJ411x7h7","aid":170001,"videos":1,' +
  '"tid":21,"tname":"日常","copyright":1,"pic":"http://i0.hdslb.com/bfs/archive/cover.jpg",' +
  '"title":"【官方MV】标题","pubdate":1590000000,"ctime":1590000000,"desc":"描述文字",' +
  '"state":0,"duration":315,"rights":{"bp":0,"elec":0},' +
  '"owner":{"mid":1,"name":"UP主","face":"https://i0.hdslb.com/bfs/face/a.jpg"},' +
  '"stat":{"aid":170001,"view":100,"danmaku":1,"reply":2},"cid":279847,' +
  '"dimension":{"width":1920,"height":1080,"rotate":0}}}';

export default function bilibiliMetadataTest() {
  describe('BilibiliMetadataTest', () => {
    it('parsesRowMetadataFromViewPayload', 0, () => {
      const result = parseBilibiliViewPayload(VIEW_PAYLOAD);
      expect(result.success).assertTrue();
      expect(result.title).assertEqual('【官方MV】标题');
      expect(result.description).assertEqual('描述文字');
      expect(result.siteName).assertEqual('UP主');
      expect(result.coverUrl).assertEqual('https://i0.hdslb.com/bfs/archive/cover.jpg');
    });

    it('buildsVideoBlockFromViewPayload', 0, () => {
      const result = parseBilibiliViewPayload(VIEW_PAYLOAD);
      expect(result.article.blocks.length).assertEqual(1);
      const block = result.article.blocks[0];
      expect(block.type).assertEqual(ArticleBlockType.VIDEO);
      expect(block.videoPlatform).assertEqual('platform:bilibili');
      expect(block.videoVid).assertEqual('BV1GJ411x7h7');
      expect(block.videoPageUrl).assertEqual('https://player.bilibili.com/player.html?bvid=BV1GJ411x7h7');
      expect(block.videoCover).assertEqual('https://i0.hdslb.com/bfs/archive/cover.jpg');
      expect(block.videoTitle).assertEqual('【官方MV】标题');
      expect(block.videoDuration).assertEqual(315);
      expect(block.videoDesc).assertEqual('描述文字');
    });

    it('unescapesDescEscapesIntoVideoBlock', 0, () => {
      const payload = '{"code":0,"data":{"bvid":"BV1GJ411x7h7","title":"t",' +
        '"pic":"https://i0.hdslb.com/bfs/p.jpg",' +
        '"desc":"第一行\\n第二行\\u4e2d\\ud83d\\ude00\\/引号\\"尾","duration":10}}';
      const result = parseBilibiliViewPayload(payload);
      expect(result.success).assertTrue();
      const expected = '第一行\n第二行中😀/引号"尾';
      expect(result.description).assertEqual(expected);
      expect(result.article.blocks[0].videoDesc).assertEqual(expected);
    });

    it('keepsUnknownEscapesAndMissingDescEmpty', 0, () => {
      const payload = '{"code":0,"data":{"bvid":"BV1GJ411x7h7","title":"t",' +
        '"pic":"https://i0.hdslb.com/bfs/p.jpg","desc":"保留\\q与结尾反斜杠\\\\","duration":10}}';
      const result = parseBilibiliViewPayload(payload);
      expect(result.description).assertEqual('保留\\q与结尾反斜杠\\');
      const noDesc = parseBilibiliViewPayload(
        '{"code":0,"data":{"bvid":"BV1GJ411x7h7","title":"t",' +
        '"pic":"https://i0.hdslb.com/bfs/p.jpg","duration":10}}');
      expect(noDesc.article.blocks[0].videoDesc).assertEqual('');
    });

    it('trimsWhitespaceOnlyDescToEmpty', 0, () => {
      const padded = parseBilibiliViewPayload(
        '{"code":0,"data":{"bvid":"BV1GJ411x7h7","title":"t",' +
        '"pic":"https://i0.hdslb.com/bfs/p.jpg","desc":"\\n  第一行\\n第二行  \\n","duration":10}}');
      expect(padded.article.blocks[0].videoDesc).assertEqual('第一行\n第二行');
      const blank = parseBilibiliViewPayload(
        '{"code":0,"data":{"bvid":"BV1GJ411x7h7","title":"t",' +
        '"pic":"https://i0.hdslb.com/bfs/p.jpg","desc":"\\n \\n","duration":10}}');
      expect(blank.article.blocks[0].videoDesc).assertEqual('');
    });

    it('returnsEmptyOnErrorCodeWithoutThrowing', 0, () => {
      const missing = parseBilibiliViewPayload('{"code":-400,"message":"啥都没有"}');
      expect(missing.success).assertFalse();
      expect(missing.article.blocks.length).assertEqual(0);
      const blank = parseBilibiliViewPayload('');
      expect(blank.success).assertFalse();
      expect(blank.article.blocks.length).assertEqual(0);
    });

    it('skipsVideoBlockWhenIdentityMissing', 0, () => {
      const payload = '{"code":0,"data":{"title":"只有标题","pic":"https://i0.hdslb.com/bfs/p.jpg"}}';
      const result = parseBilibiliViewPayload(payload);
      expect(result.success).assertTrue();
      expect(result.article.blocks.length).assertEqual(0);
    });

    it('clampsInvalidDurationToZero', 0, () => {
      const payload = '{"code":0,"data":{"bvid":"BV1x411c7mD","title":"t",' +
        '"pic":"https://i0.hdslb.com/bfs/p.jpg","duration":-1}}';
      const result = parseBilibiliViewPayload(payload);
      expect(result.success).assertTrue();
      expect(result.article.blocks[0].videoDuration).assertEqual(0);
    });
  });
}
