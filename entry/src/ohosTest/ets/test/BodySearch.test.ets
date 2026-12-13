import { describe, beforeAll, beforeEach, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { relationalStore } from '@kit.ArkData';
import { Database } from '../../../main/ets/core/db/Database';
import { BookmarkDao } from '../../../main/ets/core/db/BookmarkDao';
import { BodyIndexDao } from '../../../main/ets/core/db/BodyIndexDao';
import { Bookmark } from '../../../main/ets/model/Bookmark';
import { BookmarkQuery } from '../../../main/ets/model/BookmarkQuery';
import { ArticleBlock, ArticleBlockType, ArticleDocument } from '../../../main/ets/model/Article';
import { ArticleCodec } from '../../../main/ets/core/service/ArticleCodec';
import { BodyTextService } from '../../../main/ets/core/service/BodyTextService';
import { SnapshotStore } from '../../../main/ets/core/service/SnapshotStore';
import { FlowRepository } from '../../../main/ets/repository/FlowRepository';
import { extractSnippet } from '../../../main/ets/common/Snippet';
import { BookmarkSource, SnapshotStatus } from '../../../main/ets/common/Constants';

function hasLoneSurrogate(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code >= 0xD800 && code <= 0xDBFF) {
      if (i + 1 >= text.length) {
        return true;
      }
      const next = text.charCodeAt(i + 1);
      if (next < 0xDC00 || next > 0xDFFF) {
        return true;
      }
      i = i + 1;
    } else if (code >= 0xDC00 && code <= 0xDFFF) {
      return true;
    }
  }
  return false;
}

function paragraphDocument(text: string): ArticleDocument {
  const document = new ArticleDocument();
  document.blocks.push(ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, text));
  return document;
}

export default function bodySearchTest() {
  describe('BodySearchTest', () => {
    let context: common.Context | undefined = undefined;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      await Database.init(context, 'flowpage_body_search_test.db');
      await FlowRepository.get().init(context);
      await Database.reset();
    });

    beforeEach(async () => {
      await Database.reset();
    });

    it('createsBookmarkBodyTableOnLegacyDatabase', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const legacyName = 'flowpage_legacy_body_test.db';
      try {
        await relationalStore.deleteRdbStore(context, legacyName);
      } catch (error) {
      }
      const legacy = await relationalStore.getRdbStore(context, {
        name: legacyName,
        securityLevel: relationalStore.SecurityLevel.S1
      });
      await legacy.executeSql(
        'CREATE TABLE bookmark (' +
        'id TEXT PRIMARY KEY, ' +
        'url TEXT NOT NULL, ' +
        'url_key TEXT NOT NULL, ' +
        'title TEXT NOT NULL DEFAULT \'\', ' +
        'folder_path TEXT NOT NULL DEFAULT \'\', ' +
        'source INTEGER NOT NULL DEFAULT 0, ' +
        'read_state INTEGER NOT NULL DEFAULT 0, ' +
        'starred INTEGER NOT NULL DEFAULT 0, ' +
        'archived INTEGER NOT NULL DEFAULT 0, ' +
        'deleted INTEGER NOT NULL DEFAULT 0, ' +
        'created_at INTEGER NOT NULL, ' +
        'updated_at INTEGER NOT NULL' +
        ')'
      );
      await Database.applySchema(legacy);
      const resultSet = await legacy.querySql('SELECT COUNT(*) AS cnt FROM bookmark_body', []);
      expect(resultSet.goToFirstRow()).assertTrue();
      expect(resultSet.getLong(resultSet.getColumnIndex('cnt'))).assertEqual(0);
      resultSet.close();
      await relationalStore.deleteRdbStore(context, legacyName);
    });

    it('extractsSnippetAroundFirstMatchWithEllipses', 0, () => {
      const body = '前面是一大段铺垫文字，这里 正文关键词 出现在中间，后面还有很多内容需要省略。';
      const snippet = extractSnippet(body, '正文关键词', 5);
      expect(snippet.indexOf('正文关键词') >= 0).assertTrue();
      expect(snippet.startsWith('…')).assertTrue();
      expect(snippet.endsWith('…')).assertTrue();
    });

    it('extractsSnippetCaseInsensitively', 0, () => {
      const snippet = extractSnippet('alpha BETA gamma', 'beta', 20);
      expect(snippet).assertEqual('alpha beta gamma');
    });

    it('extractsSnippetWithoutHittingSurrogateBoundary', 0, () => {
      const body = '😀😀😀关键词😀😀😀';
      const snippet = extractSnippet(body, '关键词', 1);
      expect(snippet.indexOf('关键词') >= 0).assertTrue();
      expect(hasLoneSurrogate(snippet)).assertFalse();
    });

    it('returnsEmptySnippetWhenKeywordMisses', 0, () => {
      expect(extractSnippet('没有任何命中', '缺失词', 10)).assertEqual('');
      expect(extractSnippet('', '缺失词', 10)).assertEqual('');
    });

    it('guardsUpsertAgainstOlderSnapshotAt', 0, async () => {
      const dao = new BodyIndexDao();
      await dao.upsertGuardedBySnapshotAt('guard-id', 'Newest Body', 200);
      await dao.upsertGuardedBySnapshotAt('guard-id', 'Old Body', 100);
      const oldHits = await dao.searchBodies(['guard-id'], 'old body');
      expect(oldHits.length).assertEqual(0);
      const newHits = await dao.searchBodies(['guard-id'], 'newest body');
      expect(newHits.length).assertEqual(1);
      await dao.upsertGuardedBySnapshotAt('guard-id', 'Even Newer Body', 300);
      const latestHits = await dao.searchBodies(['guard-id'], 'even newer');
      expect(latestHits.length).assertEqual(1);
    });

    it('deletesAndClearsIndexRows', 0, async () => {
      const dao = new BodyIndexDao();
      await dao.upsertGuardedBySnapshotAt('delete-a', 'alpha body', 1);
      await dao.upsertGuardedBySnapshotAt('delete-b', 'beta body', 1);
      await dao.deleteById('delete-a');
      expect((await dao.searchBodies(['delete-a'], 'alpha')).length).assertEqual(0);
      await dao.clearAll();
      expect(await dao.count()).assertEqual(0);
    });

    it('stripsMediaBlocksAndLowercasesBodyText', 0, async () => {
      const document = new ArticleDocument();
      document.blocks.push(ArticleBlock.of(ArticleBlockType.PARAGRAPH, 0, 'Hello World'));
      document.blocks.push(ArticleBlock.image('https://img.example.com/a.jpg', '图片说明', 10, 10));
      document.blocks.push(ArticleBlock.video('bilibili', 'https://www.bilibili.com/video/BV1', 'BV1',
        'https://cover.example.com/c.jpg', '视频标题', 30, '视频简介'));
      document.blocks.push(ArticleBlock.of(ArticleBlockType.HEADING, 2, 'Second Part'));
      const encoded = ArticleCodec.encode(document);
      const body = await BodyTextService.extractAsync(encoded);
      expect(body).assertEqual('hello world\n\nsecond part');
      expect(body.indexOf('img.example.com') < 0).assertTrue();
      expect(body.indexOf('视频简介') < 0).assertTrue();
    });

    it('indexesWebExtractSnapshotAndFindsBodyOnlyKeyword', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://body-search.example.com/a', '普通标题', [], '', BookmarkSource.MANUAL);
      const document = paragraphDocument('这段正文只包含 独有正文词 一个检索入口。');
      const wrote = await FlowRepository.get().applyWebExtract(outcome.bookmark.id, document, '普通标题');
      expect(wrote).assertTrue();

      const query = new BookmarkQuery();
      query.keyword = '独有正文词';
      const page = await FlowRepository.get().queryPage(query, 0, 10);
      expect(page.items.length).assertEqual(1);
      expect(page.bodyHits.has(outcome.bookmark.id)).assertTrue();
      const snippet = page.bodyHits.get(outcome.bookmark.id);
      expect(snippet !== undefined).assertTrue();
      if (snippet !== undefined) {
        expect(snippet.indexOf('独有正文词') >= 0).assertTrue();
      }
    });

    it('doesNotMarkMetadataOnlyHitAsBodyHit', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://body-search.example.com/b', '元数据关键词标题', [], '', BookmarkSource.MANUAL);
      const document = paragraphDocument('正文和检索没有关系。');
      await FlowRepository.get().applyWebExtract(outcome.bookmark.id, document, '元数据关键词标题');

      const query = new BookmarkQuery();
      query.keyword = '元数据关键词';
      const page = await FlowRepository.get().queryPage(query, 0, 10);
      expect(page.items.length).assertEqual(1);
      expect(page.bodyHits.has(outcome.bookmark.id)).assertFalse();
    });

    it('skipsIndexWriteForOffSnapshotRows', 0, async () => {
      const bookmark = Bookmark.create('https://body-search.example.com/off', '关闭快照', BookmarkSource.MANUAL);
      bookmark.snapshotStatus = SnapshotStatus.OFF;
      await new BookmarkDao().insert(bookmark);
      const wrote = await FlowRepository.get().applyWebExtract(
        bookmark.id, paragraphDocument('不应写入的正文'), '关闭快照');
      expect(wrote).assertFalse();
      const hits = await new BodyIndexDao().searchBodies([bookmark.id], '不应写入');
      expect(hits.length).assertEqual(0);
    });

    it('keepsIndexOnSoftDeleteAndDropsItOnPurge', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://body-search.example.com/c', '删除路径', [], '', BookmarkSource.MANUAL);
      await FlowRepository.get().applyWebExtract(
        outcome.bookmark.id, paragraphDocument('彻底删除前仍可检索。'), '删除路径');
      await FlowRepository.get().deleteMany([outcome.bookmark.id]);
      const dao = new BodyIndexDao();
      expect((await dao.searchBodies([outcome.bookmark.id], '彻底删除前')).length).assertEqual(1);
      await FlowRepository.get().purge(outcome.bookmark.id);
      expect((await dao.searchBodies([outcome.bookmark.id], '彻底删除前')).length).assertEqual(0);
    });

    it('backfillsExistingSnapshotsIdempotently', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const first = Bookmark.create('https://body-search.example.com/backfill-a', '回填甲', BookmarkSource.MANUAL);
      const second = Bookmark.create('https://body-search.example.com/backfill-b', '回填乙', BookmarkSource.MANUAL);
      first.snapshotPath = SnapshotStore.saveArticle(context, first.id, paragraphDocument('存量快照里的 离线正文词。'));
      second.snapshotPath = SnapshotStore.saveArticle(context, second.id, paragraphDocument('第二篇存量快照正文。'));
      first.snapshotStatus = SnapshotStatus.DONE;
      second.snapshotStatus = SnapshotStatus.DONE;
      first.snapshotAt = 1000;
      second.snapshotAt = 1001;
      const dao = new BookmarkDao();
      await dao.insert(first);
      await dao.insert(second);

      const written = await FlowRepository.get().backfillBodyIndex();
      expect(written).assertLargerOrEqual(2);
      const hits = await new BodyIndexDao().searchBodies([first.id], '离线正文词');
      expect(hits.length).assertEqual(1);
      const secondRun = await FlowRepository.get().backfillBodyIndex();
      expect(secondRun).assertEqual(0);
    });
  });
}
