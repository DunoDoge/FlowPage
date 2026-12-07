import { describe, it, expect } from '@ohos/hypium';
import { ArticleBlockType } from '../main/ets/model/Article';
import { MetadataResult } from '../main/ets/model/MetadataResult';
import {
  XhsExtraction,
  XhsNoteData,
  applyXhsExtraction,
  applyXhsNote,
  canReplaceMetadataTitle,
  isGenericXhsTitle,
  parseXhsNote,
  xhsExtractionFromHtml,
  xhsNoteDocument
} from '../main/ets/common/XhsNote';

const NOTE_ID: string = '6afc335f000000002b007018';
const NOTE_HTML: string =
  '<html><body><script>window.__SETUP_SERVER_STATE__={"LAUNCHER_SSR_STORE_PAGE_DATA":{"noteData":' +
  '{"routeQuery":{},"data":{"noteData":{"type":"normal","title":"画了一些柔软的东西",' +
  '"desc":"#兽人[话题]# #furry[话题]#\\n共同前进的决心[泪崩R]","user":{"nickName":"坏狗"},' +
  '"noteId":"6afc335f000000002b007018","imageList":[' +
  '{"infoList":[{"url":"http:\\u002F\\u002Fsns-webpic-qc.xhscdn.com\\u002Fnotes_pre_post\\u002Fabc!h5_1080jpg"}],' +
  '"height":6135,"width":6135,"url":"http:\\u002F\\u002Fsns-webpic-qc.xhscdn.com\\u002Fnotes_pre_post\\u002Fabc!h5_1080jpg","traceId":""}' +
  ']}}}}}' +
  '</script></body></html>';
const SECURITY_HTML: string =
  '<html><body><script>window.__SETUP_SERVER_STATE__={"noteData":{"routeQuery":{},"data":{}}}</script></body></html>';
const IMAGE_ONLY_HTML: string =
  '<html><body><script>window.__SETUP_SERVER_STATE__={"noteData":{"routeQuery":{},"data":{"noteData":' +
  '{"type":"normal","title":"图片笔记","desc":"","noteId":"id-image","imageList":[' +
  '{"height":100,"width":100,"url":"http:\\u002F\\u002Fa!h5_1080jpg","traceId":""},' +
  '{"height":100,"width":100,"url":"http:\\u002F\\u002Fa!h5_1080jpg","traceId":""},' +
  '{"height":100,"width":100,"url":"https:\\u002F\\u002Fb!h5_1080jpg","traceId":""}' +
  ']}}}}}</script></body></html>';
const ESCAPE_HTML: string =
  '<html><body><script>{"data":{"noteData":{"type":"normal","title":"A\\u002FB",' +
  '"desc":"line1\\nline2\\u4F60\\u597D\\\"q\\\"","noteId":"id1"}}}</script></body></html>';
const EMPTY_HTML: string =
  '<html><body><script>{"data":{"noteData":{"type":"normal","title":"只有标题","desc":"",' +
  '"noteId":"id-empty","imageList":[]}}}</script></body></html>';
const MIXED_IMAGES_HTML: string =
  '<html><body><script>{"data":{"noteData":{"type":"normal","title":"多图","desc":"",' +
  '"noteId":"id-mixed","imageList":[' +
  '{"livePhoto":false,"height":100,"width":100,"url":"http:\\u002F\\u002Fa!h5_1080jpg","traceId":"",' +
  '"infoList":[{"url":"http:\\u002F\\u002Fa!h5_1080jpg"}]},' +
  '{"url":"http:\\u002F\\u002Fb!h5_1080jpg","traceId":"",' +
  '"infoList":[{"url":"http:\\u002F\\u002Fb!h5_1080jpg"}],"height":100,"width":100},' +
  '{"infoList":[{"url":"http:\\u002F\\u002Fc!h5_1080jpg"}],"height":100,"width":100,' +
  '"url":"http:\\u002F\\u002Fc!h5_1080jpg","traceId":""},' +
  '{"url":"http:\\u002F\\u002Fci.xiaohongshu.com\\u002Fabc!nd_dft_wlteh_webp_3","width":1080,"height":1440}' +
  ']}}}</script></body></html>';
const VIDEO_NOTE_HTML: string =
  '<html><body><script>{"data":{"noteData":{"type":"video","title":"我的第一个Vlog",' +
  '"desc":"拍摄于海边","noteId":"6vid0000000000000000abc12","imageList":[' +
  '{"height":100,"width":100,"url":"http:\\u002F\\u002Fsns-webpic-qc.xhscdn.com\\u002Fposter!h5_1080jpg","traceId":""}' +
  ']}}}</script></body></html>';
const VIDEO_NO_FRAME_HTML: string =
  '<html><body><script>{"data":{"noteData":{"type":"video","title":"无封面视频",' +
  '"desc":"","noteId":"6vid0000000000000000abc13"}}}</script></body></html>';

export default function xhsNoteTest() {
  describe('XhsNoteTest', () => {
    it('parsesNoteTitleDescAndImages', 0, () => {
      const note = parseXhsNote(NOTE_HTML, NOTE_ID);
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.title).assertEqual('画了一些柔软的东西');
      expect(note.desc.indexOf('#兽人') === 0).assertTrue();
      expect(note.desc.indexOf('\\n') < 0).assertTrue();
      expect(note.images.length).assertEqual(1);
      expect(note.images[0])
        .assertEqual('https://sns-webpic-qc.xhscdn.com/notes_pre_post/abc!h5_1080jpg');
    });

    it('rejectsSecurityPageWithoutNoteData', 0, () => {
      expect(parseXhsNote(SECURITY_HTML, NOTE_ID) === undefined).assertTrue();
    });

    it('parsesShortLinkHtmlWithoutExpectedId', 0, () => {
      const note = parseXhsNote(NOTE_HTML, '');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.noteId).assertEqual(NOTE_ID);
      expect(note.images.length).assertEqual(1);
    });

    it('rejectsMismatchedNoteId', 0, () => {
      expect(parseXhsNote(NOTE_HTML, 'deadbeef') === undefined).assertTrue();
    });

    it('unescapesJsonStrings', 0, () => {
      const note = parseXhsNote(ESCAPE_HTML, 'id1');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.title).assertEqual('A/B');
      expect(note.desc).assertEqual('line1\nline2你好"q"');
    });

    it('buildsNoteDocumentWithoutChrome', 0, () => {
      const note = parseXhsNote(NOTE_HTML, NOTE_ID);
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      const document = xhsNoteDocument(note);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].text).assertEqual('共同前进的决心[泪崩R]');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
      expect(document.plainText().indexOf('打开App查看更多') < 0).assertTrue();
      expect(document.plainText().indexOf('App内打开') < 0).assertTrue();
    });

    it('stripsTopicOnlyLinesAndDuplicateTitle', 0, () => {
      const note = new XhsNoteData();
      note.title = '标题';
      note.desc = '标题\n#北京[话题]# #上海[话题]#\n正文';
      const document = xhsNoteDocument(note);
      expect(document.plainText()).assertEqual('正文');
    });

    it('keepsInlineTopicAsReadableText', 0, () => {
      const note = new XhsNoteData();
      note.title = '标题';
      note.desc = '今天去了#北京[话题]# 很好';
      const document = xhsNoteDocument(note);
      expect(document.plainText()).assertEqual('今天去了#北京 很好');
    });

    it('keepsImageOnlyNoteAsBlocks', 0, () => {
      const note = parseXhsNote(IMAGE_ONLY_HTML, 'id-image');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.images.length).assertEqual(2);
      expect(note.images[0]).assertEqual('https://a!h5_1080jpg');
      expect(note.images[1]).assertEqual('https://b!h5_1080jpg');
      const document = xhsNoteDocument(note);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.IMAGE);
      expect(document.plainText()).assertEqual('');
    });

    it('extractsImagesAcrossFieldOrders', 0, () => {
      const note = parseXhsNote(MIXED_IMAGES_HTML, 'id-mixed');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.images.length).assertEqual(4);
      expect(note.images[0]).assertEqual('https://a!h5_1080jpg');
      expect(note.images[1]).assertEqual('https://b!h5_1080jpg');
      expect(note.images[2]).assertEqual('https://c!h5_1080jpg');
      expect(note.images[3]).assertEqual('https://ci.xiaohongshu.com/abc!nd_dft_wlteh_webp_3');
    });

    it('appliesNoteToMetadataResult', 0, () => {
      const note = parseXhsNote(NOTE_HTML, NOTE_ID);
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      const result = new MetadataResult();
      expect(applyXhsNote(note, result, true)).assertTrue();
      expect(result.success).assertTrue();
      expect(result.title).assertEqual('画了一些柔软的东西');
      expect(result.article.blocks.length).assertEqual(2);
      expect(result.coverUrl)
        .assertEqual('https://sns-webpic-qc.xhscdn.com/notes_pre_post/abc!h5_1080jpg');

      const withoutSnapshot = new MetadataResult();
      expect(applyXhsNote(note, withoutSnapshot, false)).assertTrue();
      expect(withoutSnapshot.article.blocks.length).assertEqual(0);
      expect(withoutSnapshot.title).assertEqual('画了一些柔软的东西');
      expect(withoutSnapshot.description.length > 0).assertTrue();

      const missing = new MetadataResult();
      expect(applyXhsNote(undefined, missing, true)).assertFalse();
      expect(missing.success).assertFalse();
    });

    it('recognizesGenericXhsTitle', 0, () => {
      expect(isGenericXhsTitle('', 'xiaohongshu.com')).assertTrue();
      expect(isGenericXhsTitle('xiaohongshu.com', 'xiaohongshu.com')).assertTrue();
      expect(isGenericXhsTitle('小红书', 'xiaohongshu.com')).assertTrue();
      expect(isGenericXhsTitle(' - 小红书', 'xiaohongshu.com')).assertTrue();
      expect(isGenericXhsTitle('- 小红书', 'xiaohongshu.com')).assertTrue();
      expect(isGenericXhsTitle('小红书 - 小红书', 'xiaohongshu.com')).assertTrue();
      expect(isGenericXhsTitle('我的自定义标题', 'xiaohongshu.com')).assertFalse();
    });

    it('appliesExtractionAndTitlePredicate', 0, () => {
      const note = parseXhsNote(NOTE_HTML, NOTE_ID);
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      const extraction = new XhsExtraction();
      extraction.title = note.title;
      extraction.article = xhsNoteDocument(note);
      const result = new MetadataResult();
      expect(applyXhsExtraction(extraction, result, true)).assertTrue();
      expect(result.title).assertEqual('画了一些柔软的东西');
      expect(result.article.blocks.length).assertEqual(2);
      expect(result.coverUrl)
        .assertEqual('https://sns-webpic-qc.xhscdn.com/notes_pre_post/abc!h5_1080jpg');

      const withoutSnapshot = new MetadataResult();
      expect(applyXhsExtraction(extraction, withoutSnapshot, false)).assertTrue();
      expect(withoutSnapshot.article.blocks.length).assertEqual(0);
      expect(applyXhsExtraction(undefined, new MetadataResult(), true)).assertFalse();

      const xhs = 'https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd';
      expect(canReplaceMetadataTitle(xhs, '小红书', 'xiaohongshu.com')).assertTrue();
      expect(canReplaceMetadataTitle(xhs, '- 小红书', 'xiaohongshu.com')).assertTrue();
      expect(canReplaceMetadataTitle(xhs, '我的标题', 'xiaohongshu.com')).assertFalse();
      expect(canReplaceMetadataTitle('https://example.com/a', '', 'example.com')).assertTrue();
      expect(canReplaceMetadataTitle('https://example.com/a', 'example.com', 'example.com')).assertTrue();
      expect(canReplaceMetadataTitle('https://example.com/a', '自定义', 'example.com')).assertFalse();
    });

    it('buildsExtractionFromHtml', 0, () => {
      const extraction = xhsExtractionFromHtml(NOTE_HTML, NOTE_ID);
      expect(extraction !== undefined).assertTrue();
      if (extraction === undefined) {
        return;
      }
      expect(extraction.title).assertEqual('画了一些柔软的东西');
      expect(extraction.article.blocks.length).assertEqual(2);
      expect(xhsExtractionFromHtml(SECURITY_HTML, NOTE_ID) === undefined).assertTrue();
      expect(xhsExtractionFromHtml(EMPTY_HTML, 'id-empty') === undefined).assertTrue();
    });

    it('buildsVideoNoteCardWithCoverFrame', 0, () => {
      const note = parseXhsNote(VIDEO_NOTE_HTML, '6vid0000000000000000abc12');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.video).assertTrue();
      expect(note.images.length).assertEqual(1);
      const document = xhsNoteDocument(note);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[0].text).assertEqual('拍摄于海边');
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPlatform).assertEqual('platform:xiaohongshu');
      expect(document.blocks[1].videoPageUrl)
        .assertEqual('https://www.xiaohongshu.com/explore/6vid0000000000000000abc12');
      expect(document.blocks[1].videoVid).assertEqual('6vid0000000000000000abc12');
      expect(document.blocks[1].videoCover)
        .assertEqual('https://sns-webpic-qc.xhscdn.com/poster!h5_1080jpg');
      expect(document.blocks[1].videoTitle).assertEqual('我的第一个Vlog');
      expect(document.blocks[1].videoDuration).assertEqual(0);
      for (let i = 0; i < document.blocks.length; i++) {
        expect(document.blocks[i].type === ArticleBlockType.IMAGE).assertFalse();
      }
    });

    it('prefersSourcePageUrlAsVideoPlayPage', 0, () => {
      const note = parseXhsNote(VIDEO_NOTE_HTML, '6vid0000000000000000abc12');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      // The source URL keeps the xsec_token the https fallback needs; the
      // rebuilt canonical explore URL would degrade to the login wall.
      const source: string =
        'https://www.xiaohongshu.com/discovery/item/6vid0000000000000000abc12' +
        '?app_platform=xhs&xsec_token=abc123';
      const document = xhsNoteDocument(note, source);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[1].videoPageUrl).assertEqual(source);
    });

    it('buildsVideoNoteCardWithoutCoverFrame', 0, () => {
      const note = parseXhsNote(VIDEO_NO_FRAME_HTML, '6vid0000000000000000abc13');
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.video).assertTrue();
      expect(note.images.length).assertEqual(0);
      const document = xhsNoteDocument(note);
      expect(document.blocks.length).assertEqual(1);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.VIDEO);
      expect(document.blocks[0].videoCover).assertEqual('');
      expect(document.blocks[0].videoTitle).assertEqual('无封面视频');
      const extraction = xhsExtractionFromHtml(VIDEO_NO_FRAME_HTML, '6vid0000000000000000abc13');
      expect(extraction !== undefined).assertTrue();
    });

    it('keepsImageNotesMarkedAsNonVideo', 0, () => {
      const note = parseXhsNote(NOTE_HTML, NOTE_ID);
      expect(note !== undefined).assertTrue();
      if (note === undefined) {
        return;
      }
      expect(note.video).assertFalse();
      const document = xhsNoteDocument(note);
      expect(document.blocks.length).assertEqual(2);
      expect(document.blocks[0].type).assertEqual(ArticleBlockType.PARAGRAPH);
      expect(document.blocks[1].type).assertEqual(ArticleBlockType.IMAGE);
    });
  });
}
