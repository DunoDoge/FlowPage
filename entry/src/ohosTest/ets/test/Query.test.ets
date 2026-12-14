import { describe, beforeAll, beforeEach, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { relationalStore } from '@kit.ArkData';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Database } from '../../../main/ets/core/db/Database';
import { BookmarkDao } from '../../../main/ets/core/db/BookmarkDao';
import { Bookmark } from '../../../main/ets/model/Bookmark';
import { BookmarkQuery, BookmarkSort } from '../../../main/ets/model/BookmarkQuery';
import { FlowRepository } from '../../../main/ets/repository/FlowRepository';
import { BookmarkSource, ReadState, StreamFilter } from '../../../main/ets/common/Constants';

function seedBuckets(count: number, keyword: string): relationalStore.ValuesBucket[] {
  const buckets: relationalStore.ValuesBucket[] = [];
  const now = Date.now();
  for (let i = 0; i < count; i++) {
    const bucket: relationalStore.ValuesBucket = {
      'id': `bench-${i}`,
      'url': `https://bench${i}.example.com/page`,
      'url_key': `https://bench${i}.example.com/page`,
      'domain': `bench${i}.example.com`,
      'title': i === 0 ? `${keyword} 命中` : `基准条目 ${i}`,
      'search_text': i === 0 ? `${keyword} 命中` : `基准条目 ${i}`,
      'created_at': now + i,
      'updated_at': now + i
    };
    buckets.push(bucket);
  }
  return buckets;
}

async function insertBuckets(buckets: relationalStore.ValuesBucket[]): Promise<void> {
  const store = Database.getStore();
  const chunk = 500;
  for (let start = 0; start < buckets.length; start = start + chunk) {
    const end = start + chunk < buckets.length ? start + chunk : buckets.length;
    await store.batchInsert('bookmark', buckets.slice(start, end));
  }
}

export default function queryTest() {
  describe('QueryTest', () => {
    let context: common.Context | undefined = undefined;
    const dao = new BookmarkDao();

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      await Database.init(context, 'flowpage_query_test.db');
      if (context !== undefined) {
        await FlowRepository.get().init(context);
      }
      await Database.reset();
    });

    beforeEach(async () => {
      await Database.reset();
    });

    it('pagesThroughResults', 0, async () => {
      const batch: Bookmark[] = [];
      for (let i = 0; i < 120; i++) {
        const bookmark = Bookmark.create(`https://page${i}.example.com/a`, `分页 ${i}`, BookmarkSource.MANUAL);
        batch.push(bookmark);
      }
      await dao.insertBatch(batch);
      const query = new BookmarkQuery();
      query.filter = StreamFilter.ALL;
      const first = await FlowRepository.get().queryPage(query, 0, 50);
      expect(first.items.length).assertEqual(50);
      expect(first.hasMore).assertTrue();
      const second = await FlowRepository.get().queryPage(query, 50, 50);
      expect(second.items.length).assertEqual(50);
      expect(second.hasMore).assertTrue();
      const third = await FlowRepository.get().queryPage(query, 100, 50);
      expect(third.items.length).assertEqual(20);
      expect(third.hasMore).assertFalse();
    });

    it('filtersByKeywordAndTag', 0, async () => {
      const batch: Bookmark[] = [];
      for (let i = 0; i < 120; i++) {
        const bookmark = Bookmark.create(`https://filter${i}.example.com/a`, i === 3 ? 'needle 标题' : `条目 ${i}`, BookmarkSource.MANUAL);
        if (i % 2 === 0) {
          bookmark.tags = ['技术'];
        }
        bookmark.rebuildSearch();
        batch.push(bookmark);
      }
      await dao.insertBatch(batch);
      const keywordQuery = new BookmarkQuery();
      keywordQuery.keyword = 'needle';
      const found = await FlowRepository.get().queryPage(keywordQuery, 0, 50);
      expect(found.items.length).assertEqual(1);
      if (found.items.length === 1) {
        expect(found.items[0].title.indexOf('needle') >= 0).assertTrue();
      }
      const tagQuery = new BookmarkQuery();
      tagQuery.tag = '技术';
      const firstPage = await FlowRepository.get().queryPage(tagQuery, 0, 50);
      expect(firstPage.items.length).assertEqual(50);
      expect(firstPage.hasMore).assertTrue();
      const secondPage = await FlowRepository.get().queryPage(tagQuery, 50, 50);
      expect(secondPage.items.length).assertEqual(10);
      expect(secondPage.hasMore).assertFalse();
    });

    it('sortsByDomain', 0, async () => {
      const older = Bookmark.create('https://a.com/page', '域名甲', BookmarkSource.MANUAL);
      older.createdAt = Date.now() - 10000;
      const newer = Bookmark.create('https://b.com/page', '域名乙', BookmarkSource.MANUAL);
      newer.createdAt = Date.now();
      const batch: Bookmark[] = [];
      batch.push(older);
      batch.push(newer);
      await dao.insertBatch(batch);
      const query = new BookmarkQuery();
      query.sort = BookmarkSort.DOMAIN_ASC;
      const sorted = await FlowRepository.get().queryPage(query, 0, 10);
      expect(sorted.items.length).assertEqual(2);
      if (sorted.items.length === 2) {
        expect(sorted.items[0].url.indexOf('a.com') >= 0).assertTrue();
        expect(sorted.items[1].url.indexOf('b.com') >= 0).assertTrue();
      }
    });

    it('sortsByTitlePinyinWithHashLast', 0, async () => {
      const shanghai = Bookmark.create('https://sh.example.com/a', '上海', BookmarkSource.MANUAL);
      shanghai.createdAt = Date.now();
      const beijing = Bookmark.create('https://bj.example.com/a', '北京', BookmarkSource.MANUAL);
      beijing.createdAt = Date.now() + 1;
      const anhui = Bookmark.create('https://ah.example.com/a', '安徽', BookmarkSource.MANUAL);
      anhui.createdAt = Date.now() + 2;
      const numeric = Bookmark.create('https://num.example.com/a', '123 条', BookmarkSource.MANUAL);
      numeric.createdAt = Date.now() + 3;
      const batch: Bookmark[] = [shanghai, beijing, anhui, numeric];
      await dao.insertBatch(batch);
      const query = new BookmarkQuery();
      query.sort = BookmarkSort.TITLE_ASC;
      const sorted = await FlowRepository.get().queryPage(query, 0, 10);
      expect(sorted.items.length).assertEqual(4);
      if (sorted.items.length === 4) {
        expect(sorted.items[0].title).assertEqual('安徽');
        expect(sorted.items[1].title).assertEqual('北京');
        expect(sorted.items[2].title).assertEqual('上海');
        expect(sorted.items[3].title).assertEqual('123 条');
        expect(sorted.items[0].titleInitial).assertEqual('A');
        expect(sorted.items[3].titleInitial).assertEqual('#');
      }
    });

    it('titleIndexCountsRespectFilters', 0, async () => {
      const apple = Bookmark.create('https://apple.example.com/a', 'Apple', BookmarkSource.MANUAL);
      apple.readState = ReadState.READ;
      const avocado = Bookmark.create('https://avocado.example.com/a', 'Avocado', BookmarkSource.MANUAL);
      avocado.readState = ReadState.READ;
      avocado.folderId = 'f1';
      const banana = Bookmark.create('https://banana.example.com/a', 'Banana', BookmarkSource.MANUAL);
      banana.readState = ReadState.UNREAD;
      banana.folderId = 'f1';
      const berry = Bookmark.create('https://berry.example.com/a', 'Berry', BookmarkSource.MANUAL);
      berry.readState = ReadState.READ;
      const cat = Bookmark.create('https://cat.example.com/a', 'Cat', BookmarkSource.MANUAL);
      cat.readState = ReadState.READ;
      const numeric = Bookmark.create('https://n.example.com/a', '123', BookmarkSource.MANUAL);
      numeric.readState = ReadState.READ;
      await dao.insertBatch([apple, avocado, banana, berry, cat, numeric]);
      const repo = FlowRepository.get();
      const all = new BookmarkQuery();
      all.sort = BookmarkSort.TITLE_ASC;
      expect(await repo.countBeforeInitial(all, 'B')).assertEqual(2);
      expect(await repo.countBeforeInitial(all, '#')).assertEqual(5);
      const counts = await repo.listInitialCounts(all);
      const aCount = counts.get('A');
      const bCount = counts.get('B');
      const cCount = counts.get('C');
      const hashCount = counts.get('#');
      expect(aCount !== undefined && aCount === 2).assertTrue();
      expect(bCount !== undefined && bCount === 2).assertTrue();
      expect(cCount !== undefined && cCount === 1).assertTrue();
      expect(hashCount !== undefined && hashCount === 1).assertTrue();

      const unread = new BookmarkQuery();
      unread.filter = StreamFilter.UNREAD;
      expect(await repo.countBeforeInitial(unread, 'B')).assertEqual(0);
      expect(await repo.countBeforeInitial(unread, '#')).assertEqual(1);
      const unreadCounts = await repo.listInitialCounts(unread);
      const unreadB = unreadCounts.get('B');
      expect(unreadB !== undefined && unreadB === 1).assertTrue();
      expect(unreadCounts.get('A') === undefined).assertTrue();

      const keyword = new BookmarkQuery();
      keyword.keyword = 'berry';
      expect(await repo.countBeforeInitial(keyword, 'B')).assertEqual(0);
      const keywordCounts = await repo.listInitialCounts(keyword);
      const keywordB = keywordCounts.get('B');
      expect(keywordB !== undefined && keywordB === 1).assertTrue();

      const folder = new BookmarkQuery();
      folder.folderId = 'f1';
      expect(await repo.countBeforeInitial(folder, 'C')).assertEqual(2);
      const folderCounts = await repo.listInitialCounts(folder);
      const folderA = folderCounts.get('A');
      const folderB = folderCounts.get('B');
      expect(folderA !== undefined && folderA === 1).assertTrue();
      expect(folderB !== undefined && folderB === 1).assertTrue();
    });

    it('titleKeyUpdatesWhenTitleChanges', 0, async () => {
      const bookmark = Bookmark.create('https://edit.example.com/a', '上海', BookmarkSource.MANUAL);
      await dao.insert(bookmark);
      let loaded = await dao.findById(bookmark.id);
      expect(loaded === undefined).assertFalse();
      if (loaded !== undefined) {
        expect(loaded.titleInitial).assertEqual('S');
      }
      await dao.setTitle(bookmark.id, '安徽');
      loaded = await dao.findById(bookmark.id);
      expect(loaded === undefined).assertFalse();
      if (loaded !== undefined) {
        expect(loaded.titleInitial).assertEqual('A');
      }
      await dao.editContent(bookmark.id, '北京', '', '', []);
      loaded = await dao.findById(bookmark.id);
      expect(loaded === undefined).assertFalse();
      if (loaded !== undefined) {
        expect(loaded.titleInitial).assertEqual('B');
      }
    });

    it('backfillsSortKeysIdempotently', 0, async () => {
      await insertBuckets(seedBuckets(3, 'backfill'));
      const repo = FlowRepository.get();
      const first = await repo.backfillSortKeys();
      expect(first >= 3).assertTrue();
      const second = await repo.backfillSortKeys();
      expect(second).assertEqual(0);
      const query = new BookmarkQuery();
      query.sort = BookmarkSort.TITLE_ASC;
      const rows = await repo.queryPage(query, 0, 10);
      expect(rows.items.length).assertEqual(3);
      for (let i = 0; i < rows.items.length; i++) {
        expect(rows.items[i].titleInitial.length > 0).assertTrue();
      }
    });

    it('preBackfillRowsJoinHashBucketAtEnd', 0, async () => {
      const apple = Bookmark.create('https://apple.example.com/a', 'Apple', BookmarkSource.MANUAL);
      await dao.insert(apple);
      const pending: relationalStore.ValuesBucket = {
        'id': 'pending-empty-key',
        'url': 'https://pending.example.com/a',
        'url_key': 'https://pending.example.com/a',
        'title': '北京',
        'search_text': '北京',
        'created_at': Date.now(),
        'updated_at': Date.now()
      };
      await insertBuckets([pending]);
      const repo = FlowRepository.get();
      const query = new BookmarkQuery();
      query.sort = BookmarkSort.TITLE_ASC;
      const rows = await repo.queryPage(query, 0, 10);
      expect(rows.items.length).assertEqual(2);
      if (rows.items.length === 2) {
        expect(rows.items[0].title).assertEqual('Apple');
        expect(rows.items[1].id).assertEqual('pending-empty-key');
        expect(rows.items[1].titleInitial).assertEqual('');
      }
      expect(await repo.countBeforeInitial(query, '#')).assertEqual(1);
      const counts = await repo.listInitialCounts(query);
      const aCount = counts.get('A');
      const hashCount = counts.get('#');
      expect(aCount !== undefined && aCount === 1).assertTrue();
      expect(hashCount !== undefined && hashCount === 1).assertTrue();
    });

    it('emptyTitleAndUrlUseSentinelAndBackfillIsNoop', 0, async () => {
      const bookmark = new Bookmark();
      bookmark.id = 'empty-sentinel';
      bookmark.url = '';
      bookmark.urlKey = '';
      bookmark.title = '';
      bookmark.createdAt = Date.now();
      bookmark.updatedAt = bookmark.createdAt;
      await dao.insert(bookmark);
      const loaded = await dao.findById(bookmark.id);
      expect(loaded === undefined).assertFalse();
      if (loaded !== undefined) {
        expect(loaded.titleInitial).assertEqual('#');
      }
      expect(await FlowRepository.get().backfillSortKeys()).assertEqual(0);
    });

    it('escapesLikeWildcards', 0, async () => {
      const batch: Bookmark[] = [];
      const underscore = Bookmark.create('https://like.example.com/a_b', 'a_b 字面', BookmarkSource.MANUAL);
      batch.push(underscore);
      const other = Bookmark.create('https://like.example.com/axb', 'axb 其他', BookmarkSource.MANUAL);
      batch.push(other);
      const percent = Bookmark.create('https://like.example.com/100', '100% 进度', BookmarkSource.MANUAL);
      batch.push(percent);
      const plain = Bookmark.create('https://like.example.com/1000', '1000 条', BookmarkSource.MANUAL);
      batch.push(plain);
      await dao.insertBatch(batch);

      const underscoreQuery = new BookmarkQuery();
      underscoreQuery.keyword = 'a_b';
      const underscoreRows = await FlowRepository.get().queryPage(underscoreQuery, 0, 10);
      expect(underscoreRows.items.length).assertEqual(1);
      if (underscoreRows.items.length === 1) {
        expect(underscoreRows.items[0].url.indexOf('a_b') >= 0).assertTrue();
      }

      const percentQuery = new BookmarkQuery();
      percentQuery.keyword = '100%';
      const percentRows = await FlowRepository.get().queryPage(percentQuery, 0, 10);
      expect(percentRows.items.length).assertEqual(1);
      if (percentRows.items.length === 1) {
        expect(percentRows.items[0].url.indexOf('/100') >= 0).assertTrue();
      }
    });

    it('recordsColdQueryBaseline', 0, async () => {
      await insertBuckets(seedBuckets(10000, 'cold10k'));
      const query = new BookmarkQuery();
      query.keyword = 'cold10k';
      const started = Date.now();
      const rows = await FlowRepository.get().queryPage(query, 0, 50);
      const elapsed = Date.now() - started;
      hilog.info(0x0000, 'flowpage', 'bench cold query 10000 rows elapsed=%{public}dms', elapsed);
      expect(rows.items.length).assertEqual(1);
    });

    it('searchesOneThousandWithinBudget', 0, async () => {
      await insertBuckets(seedBuckets(1000, 'needle1k'));
      const query = new BookmarkQuery();
      query.keyword = 'needle1k';
      await FlowRepository.get().queryPage(query, 0, 50);
      const started = Date.now();
      const rows = await FlowRepository.get().queryPage(query, 0, 50);
      const elapsed = Date.now() - started;
      hilog.info(0x0000, 'flowpage', 'bench query 1000 rows elapsed=%{public}dms', elapsed);
      expect(rows.items.length).assertEqual(1);
      expect(elapsed < 100).assertTrue();
    });

    it('searchesTenThousandWithinBudget', 0, async () => {
      await insertBuckets(seedBuckets(10000, 'needle10k'));
      const query = new BookmarkQuery();
      query.keyword = 'needle10k';
      await FlowRepository.get().queryPage(query, 0, 50);
      const started = Date.now();
      const rows = await FlowRepository.get().queryPage(query, 0, 50);
      const elapsed = Date.now() - started;
      hilog.info(0x0000, 'flowpage', 'bench query 10000 rows elapsed=%{public}dms', elapsed);
      expect(rows.items.length).assertEqual(1);
      expect(elapsed < 200).assertTrue();
    });
  });
}
