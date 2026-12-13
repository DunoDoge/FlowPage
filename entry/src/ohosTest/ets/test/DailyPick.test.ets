import { describe, beforeAll, beforeEach, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { preferences } from '@kit.ArkData';
import { Database } from '../../../main/ets/core/db/Database';
import { BookmarkDao } from '../../../main/ets/core/db/BookmarkDao';
import { Bookmark } from '../../../main/ets/model/Bookmark';
import { BookmarkSource, ReadState } from '../../../main/ets/common/Constants';
import { dateKeyOf, dayOrdinalOf, resolvePick } from '../../../main/ets/common/DailyPick';
import { cardLineOf, parseCardLines } from '../../../main/ets/common/CardFormat';
import {
  CardSnapshot,
  CardValues,
  CARD_KEY_CANDIDATES,
  CARD_KEY_PICK_DATE,
  CARD_KEY_RECENT_LINES,
  CARD_KEY_TODAY_PICK_ID,
  CARD_KEY_TOTAL_COUNT,
  CARD_PREFERENCES_NAME
} from '../../../main/ets/core/service/CardSnapshot';
import { FlowRepository } from '../../../main/ets/repository/FlowRepository';

const DAY_MS: number = 86400000;

function localNoon(year: number, month: number, day: number): number {
  return new Date(year, month - 1, day, 12, 0, 0, 0).getTime();
}

function resetCardPrefs(context: common.Context): void {
  const store = preferences.getPreferencesSync(context, { name: CARD_PREFERENCES_NAME });
  store.deleteSync(CARD_KEY_CANDIDATES);
  store.deleteSync(CARD_KEY_RECENT_LINES);
  store.deleteSync(CARD_KEY_TODAY_PICK_ID);
  store.deleteSync(CARD_KEY_PICK_DATE);
  store.deleteSync(CARD_KEY_TOTAL_COUNT);
  store.flushSync();
}

function sleep(ms: number): Promise<void> {
  return new Promise<void>((resolve: () => void) => {
    setTimeout(resolve, ms);
  });
}

async function waitForCard(context: common.Context, ready: (values: CardValues) => boolean): Promise<CardValues> {
  for (let i = 0; i < 60; i++) {
    const values = CardSnapshot.readValues(context);
    if (ready(values)) {
      return values;
    }
    await sleep(50);
  }
  return CardSnapshot.readValues(context);
}

function candidatesOf(raw: string): string[] {
  const ids: string[] = [];
  const lines = parseCardLines(raw);
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].id.length > 0) {
      ids.push(lines[i].id);
    }
  }
  return ids;
}

export default function dailyPickTest() {
  describe('DailyPickTest', () => {
    let context: common.Context | undefined = undefined;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      await Database.init(context, 'flowpage_daily_pick_test.db');
      await FlowRepository.get().init(context);
      await Database.reset();
    });

    beforeEach(async () => {
      await Database.reset();
      if (context !== undefined) {
        resetCardPrefs(context);
      }
    });

    it('dateKeyUsesLocalCalendarDay', 0, () => {
      expect(dateKeyOf(localNoon(2026, 1, 5))).assertEqual('2026-01-05');
      expect(dateKeyOf(localNoon(2026, 12, 31))).assertEqual('2026-12-31');
    });

    it('dayOrdinalIncrementsByOnePerDay', 0, () => {
      const first = dayOrdinalOf(localNoon(2026, 3, 1));
      const second = dayOrdinalOf(localNoon(2026, 3, 2));
      expect(second - first).assertEqual(1);
    });

    it('keepsSamePickWithinTheDay', 0, () => {
      const now = localNoon(2026, 5, 10);
      const pick = resolvePick(['a', 'b', 'c'], 'b', dateKeyOf(now), now);
      expect(pick).assertEqual('b');
    });

    it('rotatesByDayWhenPoolHasMoreThanOne', 0, () => {
      const today = localNoon(2026, 5, 10);
      const yesterday = today - DAY_MS;
      const pick = resolvePick(['a', 'b', 'c'], 'b', dateKeyOf(yesterday), today);
      expect(pick === 'b').assertFalse();
    });

    it('reselectsWhenLastPickLeftPool', 0, () => {
      const now = localNoon(2026, 5, 10);
      const pick = resolvePick(['a', 'b'], 'gone', dateKeyOf(now), now);
      expect(pick === 'a' || pick === 'b').assertTrue();
      expect(pick === 'gone').assertFalse();
    });

    it('handlesEmptyAndSinglePools', 0, () => {
      const now = localNoon(2026, 5, 10);
      expect(resolvePick([], 'x', dateKeyOf(now), now)).assertEqual('');
      expect(resolvePick(['solo'], 'solo', dateKeyOf(now), now)).assertEqual('solo');
      expect(resolvePick(['solo'], 'other', '2000-01-01', now)).assertEqual('solo');
    });

    it('listDustPoolReturnsOldestUnreadFirst', 0, async () => {
      const dao = new BookmarkDao();
      const oldest = Bookmark.create('https://dust.example.com/old', '最老未读', BookmarkSource.MANUAL);
      oldest.createdAt = 1000;
      const newer = Bookmark.create('https://dust.example.com/new', '次老未读', BookmarkSource.MANUAL);
      newer.createdAt = 2000;
      const read = Bookmark.create('https://dust.example.com/read', '已读', BookmarkSource.MANUAL);
      read.createdAt = 500;
      read.readState = ReadState.READ;
      const archived = Bookmark.create('https://dust.example.com/arch', '归档', BookmarkSource.MANUAL);
      archived.createdAt = 400;
      archived.archived = true;
      const deleted = Bookmark.create('https://dust.example.com/del', '删除', BookmarkSource.MANUAL);
      deleted.createdAt = 300;
      deleted.deleted = true;
      await dao.insert(oldest);
      await dao.insert(newer);
      await dao.insert(read);
      await dao.insert(archived);
      await dao.insert(deleted);

      const pool = await dao.listDustPool(50);
      expect(pool.length).assertEqual(2);
      expect(pool[0].id).assertEqual(oldest.id);
      expect(pool[1].id).assertEqual(newer.id);
      const limited = await dao.listDustPool(1);
      expect(limited.length).assertEqual(1);
      expect(limited[0].id).assertEqual(oldest.id);
      const rerun = await new BookmarkDao().listDustPool(50);
      expect(rerun.length).assertEqual(2);
    });

    it('recomputePickWritesOnDateChangeAndSkipsSameDay', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const store = preferences.getPreferencesSync(context, { name: CARD_PREFERENCES_NAME });
      const raw = `${cardLineOf('甲', 'a.example', 'id-a')}\n${cardLineOf('乙', 'b.example', 'id-b')}`;
      store.putSync(CARD_KEY_CANDIDATES, raw);
      store.putSync(CARD_KEY_TODAY_PICK_ID, 'id-a');
      store.putSync(CARD_KEY_PICK_DATE, '2000-01-01');
      store.flushSync();

      expect(CardSnapshot.recomputePick(context)).assertTrue();
      const values = CardSnapshot.readValues(context);
      expect(values.pickDate).assertEqual(dateKeyOf(Date.now()));
      expect(values.todayPickId.length > 0).assertTrue();
      expect(CardSnapshot.recomputePick(context)).assertFalse();
    });

    it('recomputePickIgnoresMissingCandidates', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      resetCardPrefs(context);
      expect(CardSnapshot.recomputePick(context)).assertFalse();
    });

    it('repositoryPicksOldestAndKeepsItSameDay', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const dao = new BookmarkDao();
      const oldest = Bookmark.create('https://card.example.com/old', '旧收藏', BookmarkSource.MANUAL);
      oldest.createdAt = 1000;
      const newer = Bookmark.create('https://card.example.com/new', '新收藏', BookmarkSource.MANUAL);
      newer.createdAt = 5000;
      await dao.insert(oldest);
      await dao.insert(newer);

      FlowRepository.get().afterSync();
      const first = await waitForCard(context, (values: CardValues): boolean => values.candidates.length > 0);
      const firstIds = candidatesOf(first.candidates);
      expect(firstIds.length).assertEqual(2);
      expect(firstIds[0]).assertEqual(oldest.id);
      const firstPick = first.todayPickId;
      expect(firstPick.length > 0).assertTrue();

      FlowRepository.get().afterSync();
      const second = await waitForCard(context, (values: CardValues): boolean => values.todayPickId.length > 0);
      expect(second.todayPickId).assertEqual(firstPick);
      expect(second.pickDate).assertEqual(dateKeyOf(Date.now()));
    });

    it('repositoryFallsBackToRecentWhenAllRead', 0, async () => {
      if (context === undefined) {
        expect(context === undefined).assertFalse();
        return;
      }
      const dao = new BookmarkDao();
      const one = Bookmark.create('https://card.example.com/r1', '已读一', BookmarkSource.MANUAL);
      one.createdAt = 1000;
      one.readState = ReadState.READ;
      const two = Bookmark.create('https://card.example.com/r2', '已读二', BookmarkSource.MANUAL);
      two.createdAt = 2000;
      two.readState = ReadState.READ;
      await dao.insert(one);
      await dao.insert(two);

      FlowRepository.get().afterSync();
      const values = await waitForCard(context, (card: CardValues): boolean => card.candidates.length > 0);
      const ids = candidatesOf(values.candidates);
      expect(ids.length).assertEqual(2);
      expect(values.todayPickId.length > 0).assertTrue();
    });
  });
}
