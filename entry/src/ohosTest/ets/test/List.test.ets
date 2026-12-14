import webDavXmlTest from './WebDavXml.test'
import webDavRetryTest from './WebDavRetry.test'
import syncPlannerTest from './SyncPlanner.test'
import syncEngineTest from './SyncEngine.test'
import syncStoreTest from './SyncStore.test'
import tagSyncTest from './TagSync.test'
import snapshotTest from './Snapshot.test'
import readerTest from './Reader.test'
import readerImageTest from './ReaderImage.test'
import readerSearchTest from './ReaderSearch.test'
import conflictTest from './Conflict.test'
import repositoryTest from './Repository.test'
import queryTest from './Query.test'
import importTest from './Import.test'
import folderTest from './Folder.test'
import folderDropTest from './FolderDrop.test'
import folderHomeTest from './FolderHome.test'
import windowChromeTest from './WindowChrome.test'
import railBudgetTest from './RailBudget.test'
import railSettingsTest from './RailSettings.test'
import shareOutTest from './ShareOut.test'
import toastTest from './Toast.test'
import platformLinkTest from './PlatformLink.test'
import platformIntakeTest from './PlatformIntake.test'
import douyinNoteTest from './DouyinNote.test'
import webExtractPlannerTest from './WebExtractPlanner.test'
import bodySearchTest from './BodySearch.test'
import snapshotSyncTest from './SnapshotSync.test'
import dailyPickTest from './DailyPick.test'
import sortKeyTest from './SortKey.test'
import streamSortSettingsTest from './StreamSortSettings.test'
import urlKeyVectorsTest from './UrlKeyVectors.test'
import urlKeyCollisionTest from './UrlKeyCollision.test'

export default function testsuite() {
  webDavXmlTest()
  webDavRetryTest()
  syncPlannerTest()
  syncEngineTest()
  syncStoreTest()
  tagSyncTest()
  snapshotTest()
  readerTest()
  readerImageTest()
  readerSearchTest()
  conflictTest()
  repositoryTest()
  queryTest()
  importTest()
  folderTest()
  folderDropTest()
  folderHomeTest()
  windowChromeTest()
  railBudgetTest()
  railSettingsTest()
  shareOutTest()
  toastTest()
  platformLinkTest()
  platformIntakeTest()
  douyinNoteTest()
  webExtractPlannerTest()
  bodySearchTest()
  snapshotSyncTest()
  dailyPickTest()
  sortKeyTest()
  streamSortSettingsTest()
  urlKeyVectorsTest()
  urlKeyCollisionTest()
}
