import { relationalStore } from '@kit.ArkData';
import { escapeLike } from '../../common/SqlLike';
import { Database } from './Database';

const DELETE_CHUNK: number = 500;

export class BodySnapshotRow {
  id: string = '';
  snapshotPath: string = '';
  snapshotAt: number = 0;
}

export class BodyTextRow {
  id: string = '';
  body: string = '';
}

export class BodyIndexEntry {
  id: string = '';
  body: string = '';
  snapshotAt: number = 0;
}

export class BodyIndexDao {
  // Body text is always stored lowercased, matching search_text. The guard
  // makes the upsert safe while the startup backfill races a live snapshot
  // write: an older snapshot_at can never overwrite a newer body.
  async upsertGuardedBySnapshotAt(bookmarkId: string, body: string, snapshotAt: number): Promise<void> {
    const entry = new BodyIndexEntry();
    entry.id = bookmarkId;
    entry.body = body;
    entry.snapshotAt = snapshotAt;
    await this.upsertManyGuarded([entry]);
  }

  async upsertManyGuarded(entries: BodyIndexEntry[]): Promise<void> {
    if (entries.length === 0) {
      return;
    }
    const store = Database.getStore();
    store.beginTransaction();
    try {
      for (let i = 0; i < entries.length; i++) {
        const entry = entries[i];
        const body = entry.body.toLowerCase();
        // INSERT OR IGNORE + guarded UPDATE is atomic per statement and works
        // on every SQLite build the app targets (no UPSERT syntax dependency).
        await store.executeSql(
          'INSERT OR IGNORE INTO bookmark_body (bookmark_id, body, snapshot_at) VALUES (?, ?, ?)',
          [entry.id, body, entry.snapshotAt]
        );
        await store.executeSql(
          'UPDATE bookmark_body SET body = ?, snapshot_at = ? WHERE bookmark_id = ? AND snapshot_at <= ?',
          [body, entry.snapshotAt, entry.id, entry.snapshotAt]
        );
      }
      store.commit();
    } catch (error) {
      store.rollBack();
      throw new Error('DB_WRITE_FAILED');
    }
  }

  async deleteById(bookmarkId: string): Promise<void> {
    const store = Database.getStore();
    await store.executeSql('DELETE FROM bookmark_body WHERE bookmark_id = ?', [bookmarkId]);
  }

  // url_key collision merge: the surviving bookmark takes a new id and must
  // keep the body index of the row it replaces (same snapshot file).
  async copyTo(fromId: string, toId: string): Promise<void> {
    if (fromId === toId) {
      return;
    }
    const store = Database.getStore();
    await store.executeSql(
      'INSERT OR REPLACE INTO bookmark_body (bookmark_id, body, snapshot_at) ' +
        'SELECT ?, body, snapshot_at FROM bookmark_body WHERE bookmark_id = ?',
      [toId, fromId]
    );
  }

  async deleteMany(ids: string[]): Promise<void> {
    if (ids.length === 0) {
      return;
    }
    const store = Database.getStore();
    for (let start = 0; start < ids.length; start = start + DELETE_CHUNK) {
      const end = start + DELETE_CHUNK < ids.length ? start + DELETE_CHUNK : ids.length;
      const chunk = ids.slice(start, end);
      const placeholders: string[] = [];
      for (let i = 0; i < chunk.length; i++) {
        placeholders.push('?');
      }
      await store.executeSql(
        `DELETE FROM bookmark_body WHERE bookmark_id IN (${placeholders.join(',')})`,
        chunk
      );
    }
  }

  async clearAll(): Promise<void> {
    const store = Database.getStore();
    await store.executeSql('DELETE FROM bookmark_body');
  }

  // Backfill candidates: rows whose snapshot file should exist. snapshot_status
  // is deliberately not filtered, because a readable file is the only fact the
  // index cares about.
  async listSnapshottedRows(): Promise<BodySnapshotRow[]> {
    const store = Database.getStore();
    const rows: BodySnapshotRow[] = [];
    const resultSet = await store.querySql(
      'SELECT id, snapshot_path, snapshot_at FROM bookmark WHERE snapshot_path <> \'\'',
      []
    );
    while (resultSet.goToNextRow()) {
      const row = new BodySnapshotRow();
      row.id = resultSet.getString(resultSet.getColumnIndex('id'));
      row.snapshotPath = resultSet.getString(resultSet.getColumnIndex('snapshot_path'));
      row.snapshotAt = resultSet.getLong(resultSet.getColumnIndex('snapshot_at'));
      rows.push(row);
    }
    resultSet.close();
    return rows;
  }

  // id -> snapshot_at for every indexed row. Backfill compares against
  // bookmark.snapshot_at so a row left stale by a failed incremental write is
  // re-decoded instead of being skipped forever.
  async indexedSnapshotAtById(): Promise<Map<string, number>> {
    const store = Database.getStore();
    const result = new Map<string, number>();
    const resultSet = await store.querySql('SELECT bookmark_id, snapshot_at FROM bookmark_body', []);
    while (resultSet.goToNextRow()) {
      const id = resultSet.getString(resultSet.getColumnIndex('bookmark_id'));
      result.set(id, resultSet.getLong(resultSet.getColumnIndex('snapshot_at')));
    }
    resultSet.close();
    return result;
  }

  async searchBodies(ids: string[], keyword: string): Promise<BodyTextRow[]> {
    const rows: BodyTextRow[] = [];
    const needle = keyword.trim().toLowerCase();
    if (ids.length === 0 || needle.length === 0) {
      return rows;
    }
    const placeholders: string[] = [];
    const args: relationalStore.ValueType[] = [];
    for (let i = 0; i < ids.length; i++) {
      placeholders.push('?');
      args.push(ids[i]);
    }
    args.push(`%${escapeLike(needle)}%`);
    const store = Database.getStore();
    const resultSet = await store.querySql(
      `SELECT bookmark_id, body FROM bookmark_body WHERE bookmark_id IN (${placeholders.join(',')}) ` +
      'AND body LIKE ? ESCAPE \'\\\'',
      args
    );
    while (resultSet.goToNextRow()) {
      const row = new BodyTextRow();
      row.id = resultSet.getString(resultSet.getColumnIndex('bookmark_id'));
      row.body = resultSet.getString(resultSet.getColumnIndex('body'));
      rows.push(row);
    }
    resultSet.close();
    return rows;
  }

  async count(): Promise<number> {
    const store = Database.getStore();
    const resultSet = await store.querySql('SELECT COUNT(*) AS cnt FROM bookmark_body', []);
    let count = 0;
    if (resultSet.goToFirstRow()) {
      count = resultSet.getLong(resultSet.getColumnIndex('cnt'));
    }
    resultSet.close();
    return count;
  }
}
