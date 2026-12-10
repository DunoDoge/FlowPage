import { describe, beforeAll, beforeEach, it, expect } from '@ohos/hypium';
import { abilityDelegatorRegistry } from '@kit.TestKit';
import { common, UIAbility } from '@kit.AbilityKit';
import { Database } from '../../../main/ets/core/db/Database';
import { BookmarkDao } from '../../../main/ets/core/db/BookmarkDao';
import { FolderDao } from '../../../main/ets/core/db/FolderDao';
import { Bookmark } from '../../../main/ets/model/Bookmark';
import { FlowRepository } from '../../../main/ets/repository/FlowRepository';
import { BookmarkSource } from '../../../main/ets/common/Constants';
import { isBlockedPage } from '../../../main/ets/common/BlockedPage';

export default function platformIntakeTest() {
  describe('PlatformIntakeTest', () => {
    let context: common.Context | undefined = undefined;

    beforeAll(async () => {
      const ability: UIAbility = await abilityDelegatorRegistry.getAbilityDelegator().getCurrentTopAbility();
      context = ability.context;
      await Database.init(context, 'flowpage_platform_test.db');
      if (context !== undefined) {
        await FlowRepository.get().init(context);
      }
      await Database.reset();
    });

    beforeEach(async () => {
      await Database.reset();
      await FlowRepository.get().setPlatformFolderAutoCreate(false);
    });

    it('canonicalizesPlatformUrlBeforeInsert', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=333.1007&vd_source=abc',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertTrue();
      expect(outcome.bookmark.url).assertEqual('https://www.bilibili.com/video/BV1xx411c7mD');
    });

    it('keepsPartParameterWhenCanonicalizing', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.bilibili.com/video/BV1xx411c7mD?p=3&spm_id_from=1',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.url).assertEqual('https://www.bilibili.com/video/BV1xx411c7mD?p=3');
    });

    it('reusesExistingPlatformFolder', 0, async () => {
      const folderDao = new FolderDao();
      const folderId = await folderDao.findOrCreate('', 'B站');
      await folderDao.setKind(folderId, 'platform:bilibili');
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.bilibili.com/video/BV1aa411c7mD',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual(folderId);
      expect(outcome.folderName).assertEqual('B站');
    });

    it('doesNotCreateFolderWhenOptInIsOff', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.zhihu.com/question/1/answer/2',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual('');
      expect(outcome.folderName).assertEqual('');
      expect((await new FolderDao().listAll(false)).length).assertEqual(0);
    });

    it('createsPlatformFolderWhenOptInIsOn', 0, async () => {
      await FlowRepository.get().setPlatformFolderAutoCreate(true);
      const outcome = await FlowRepository.get().saveUrl(
        'https://zhuanlan.zhihu.com/p/789',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.folderName).assertEqual('知乎');
      const folders = await new FolderDao().listAll(false);
      expect(folders.length).assertEqual(1);
      expect(folders[0].kind).assertEqual('platform:zhihu');
    });

    it('doesNotRetagSameNamedManualFolder', 0, async () => {
      const folderDao = new FolderDao();
      const folderId = await folderDao.findOrCreate('', 'B站');
      await FlowRepository.get().setPlatformFolderAutoCreate(true);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.bilibili.com/video/BV1bb411c7mD',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual(folderId);
      const folder = await folderDao.findById(folderId);
      expect(folder !== undefined).assertTrue();
      if (folder !== undefined) {
        expect(folder.kind).assertEqual('');
      }
    });

    it('dedupesLegacyShareParameterRow', 0, async () => {
      const dao = new BookmarkDao();
      const legacy = Bookmark.create(
        'https://www.bilibili.com/video/BV1xx411c7mD?spm_id_from=9',
        '旧条目',
        BookmarkSource.MANUAL
      );
      await dao.insert(legacy);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.bilibili.com/video/BV1xx411c7mD',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertFalse();
      expect(outcome.bookmark.id).assertEqual(legacy.id);
      expect((await dao.listAll(false)).length).assertEqual(1);
    });

    it('keepsDifferentPartsAsSeparateRows', 0, async () => {
      const dao = new BookmarkDao();
      const first = Bookmark.create(
        'https://www.bilibili.com/video/BV1xx411c7mD?p=1',
        '第一话',
        BookmarkSource.MANUAL
      );
      await dao.insert(first);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.bilibili.com/video/BV1xx411c7mD?p=3',
        '第三话',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertTrue();
      expect((await dao.listAll(false)).length).assertEqual(2);
    });

    it('platformTokenQuerySkipsForeignDomain', 0, async () => {
      const dao = new BookmarkDao();
      const video = Bookmark.create(
        'https://www.bilibili.com/video/BV1xx411c7mD',
        '视频',
        BookmarkSource.MANUAL
      );
      await dao.insert(video);
      const foreign = await dao.findByPlatformToken('example.com', 'BV1xx411c7mD');
      expect(foreign.length).assertEqual(0);
      const widened = await dao.findByPlatformToken('', 'BV1xx411c7mD');
      expect(widened.length).assertEqual(1);
      expect(widened[0].id).assertEqual(video.id);
    });

    it('canonicalizesWechatLongFormOnSave', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123&scene=126&sessionid=svr_1&clicktime=1',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertTrue();
      expect(outcome.bookmark.url).assertEqual('https://mp.weixin.qq.com/s?__biz=MzA1&idx=1&mid=10&sn=abc123');
    });

    it('dedupesWechatLongFormAcrossSessionParams', 0, async () => {
      const dao = new BookmarkDao();
      const legacy = Bookmark.create(
        'https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123&scene=126&chksm=xyz',
        '旧文章',
        BookmarkSource.MANUAL
      );
      await dao.insert(legacy);
      const outcome = await FlowRepository.get().saveUrl(
        'https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertFalse();
      expect(outcome.bookmark.id).assertEqual(legacy.id);
      expect((await dao.listAll(false)).length).assertEqual(1);
    });

    it('dedupesWechatShortFormByToken', 0, async () => {
      const dao = new BookmarkDao();
      const legacy = Bookmark.create(
        'https://mp.weixin.qq.com/s/AbCdEf123?scene=126',
        '旧文章',
        BookmarkSource.MANUAL
      );
      await dao.insert(legacy);
      const outcome = await FlowRepository.get().saveUrl(
        'https://mp.weixin.qq.com/s/AbCdEf123',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertFalse();
      expect(outcome.bookmark.id).assertEqual(legacy.id);
      expect((await dao.listAll(false)).length).assertEqual(1);
    });

    it('keepsWechatCrossShapeEntriesSeparate', 0, async () => {
      const dao = new BookmarkDao();
      const shortForm = Bookmark.create(
        'https://mp.weixin.qq.com/s/AbCdEf123',
        '短链形态',
        BookmarkSource.MANUAL
      );
      await dao.insert(shortForm);
      const outcome = await FlowRepository.get().saveUrl(
        'https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertTrue();
      expect((await dao.listAll(false)).length).assertEqual(2);
    });

    it('dedupesXiaohongshuDualPathNotes', 0, async () => {
      const dao = new BookmarkDao();
      const legacy = Bookmark.create(
        'https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd?xhsshare=copyLink',
        '旧笔记',
        BookmarkSource.MANUAL
      );
      await dao.insert(legacy);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.xiaohongshu.com/discovery/item/64f0abc123def4567890abcd',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertFalse();
      expect(outcome.bookmark.id).assertEqual(legacy.id);
      expect((await dao.listAll(false)).length).assertEqual(1);
    });

    it('dedupesDouyinDualDomainWorks', 0, async () => {
      const dao = new BookmarkDao();
      const legacy = Bookmark.create(
        'https://www.iesdouyin.com/share/video/7301234567890123456?u_code=abc',
        '旧作品',
        BookmarkSource.MANUAL
      );
      await dao.insert(legacy);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.douyin.com/video/7301234567890123456',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertFalse();
      expect(outcome.bookmark.id).assertEqual(legacy.id);
      expect((await dao.listAll(false)).length).assertEqual(1);
    });

    it('keepsUnexpandedDouyinShortLinkSeparateFromLongForm', 0, async () => {
      const dao = new BookmarkDao();
      const shortLink = Bookmark.create(
        'https://v.douyin.com/iRNBh7kx/',
        '短链',
        BookmarkSource.MANUAL
      );
      await dao.insert(shortLink);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.douyin.com/video/7301234567890123456',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertTrue();
      expect((await dao.listAll(false)).length).assertEqual(2);
    });

    it('reusesWechatMpFolderForNewShare', 0, async () => {
      const folderDao = new FolderDao();
      const folderId = await folderDao.findOrCreate('', '公众号');
      await folderDao.setKind(folderId, 'platform:wechat-mp');
      const outcome = await FlowRepository.get().saveUrl(
        'https://mp.weixin.qq.com/s?__biz=MzA1&mid=10&idx=1&sn=abc123',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual(folderId);
      expect(outcome.folderName).assertEqual('公众号');
    });

    it('createsXiaohongshuFolderWhenOptInIsOn', 0, async () => {
      await FlowRepository.get().setPlatformFolderAutoCreate(true);
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.xiaohongshu.com/explore/64f0abc123def4567890abcd',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.folderName).assertEqual('小红书');
      const folders = await new FolderDao().listAll(false);
      expect(folders.length).assertEqual(1);
      expect(folders[0].kind).assertEqual('platform:xiaohongshu');
    });

    it('leavesDouyinUnfiledWhenOptInIsOff', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://www.douyin.com/video/7301234567890123456',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual('');
      expect(outcome.folderName).assertEqual('');
      expect((await new FolderDao().listAll(false)).length).assertEqual(0);
    });

    it('flagsDouyinErrorShellAsBlocked', 0, () => {
      // Slogan title + "open in app" body captured from the real douyin share
      // error shell by the on-device spike (2026-12-08).
      expect(isBlockedPage('在抖音记录美好生活20261207 - 抖音', '<html><body>抱歉出错了</body></html>')).assertTrue();
      expect(isBlockedPage('', '<html><body>抱歉出错了<br>请尝试在抖音内观看<br>打开抖音</body></html>')).assertTrue();
    });

    it('keepsRealDouyinPagesFromBlockedGuard', 0, () => {
      expect(isBlockedPage('福建一座漂浮在大海上的村庄 - 抖音', '<html><body>正文</body></html>')).assertFalse();
      expect(isBlockedPage('抖音实用技巧合集', '<html><body>正文讨论抖音</body></html>')).assertFalse();
    });

    it('dropsVisitorWallTitleOnSave', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://weibo.com/1642591402/NabcdEfGh',
        'Sina Visitor System',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.title).assertEqual('weibo.com');
    });

    it('dedupesWeiboLegacyShareParameterRow', 0, async () => {
      const dao = new BookmarkDao();
      const legacy = Bookmark.create(
        'https://weibo.com/1642591402/NabcdEfGh?from=page_100505_profile&wvr=6',
        '旧微博',
        BookmarkSource.MANUAL
      );
      await dao.insert(legacy);
      const outcome = await FlowRepository.get().saveUrl(
        'https://weibo.com/1642591402/NabcdEfGh',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.created).assertFalse();
      expect(outcome.bookmark.id).assertEqual(legacy.id);
      expect((await dao.listAll(false)).length).assertEqual(1);
    });

    it('reusesWeiboFolderForNewShare', 0, async () => {
      const folderDao = new FolderDao();
      const folderId = await folderDao.findOrCreate('', '微博');
      await folderDao.setKind(folderId, 'platform:weibo');
      const outcome = await FlowRepository.get().saveUrl(
        'https://weibo.com/1642591402/NabcdEfGh',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual(folderId);
      expect(outcome.folderName).assertEqual('微博');
    });

    it('doesNotRetagSameNamedWeiboManualFolder', 0, async () => {
      const folderDao = new FolderDao();
      const folderId = await folderDao.findOrCreate('', '微博');
      await FlowRepository.get().setPlatformFolderAutoCreate(true);
      const outcome = await FlowRepository.get().saveUrl(
        'https://m.weibo.cn/detail/5012345678901234',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual(folderId);
      const folder = await folderDao.findById(folderId);
      expect(folder !== undefined).assertTrue();
      if (folder !== undefined) {
        expect(folder.kind).assertEqual('');
      }
    });

    it('createsWeiboFolderWhenOptInIsOn', 0, async () => {
      await FlowRepository.get().setPlatformFolderAutoCreate(true);
      const outcome = await FlowRepository.get().saveUrl(
        'https://weibo.com/1642591402/NabcdEfGh',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.folderName).assertEqual('微博');
      const folders = await new FolderDao().listAll(false);
      expect(folders.length).assertEqual(1);
      expect(folders[0].kind).assertEqual('platform:weibo');
    });

    it('leavesWeiboUnfiledWhenOptInIsOff', 0, async () => {
      const outcome = await FlowRepository.get().saveUrl(
        'https://weibo.com/1642591402/NabcdEfGh',
        '',
        [],
        '',
        BookmarkSource.SHARE
      );
      expect(outcome.bookmark.folderId).assertEqual('');
      expect(outcome.folderName).assertEqual('');
      expect((await new FolderDao().listAll(false)).length).assertEqual(0);
    });
  });
}