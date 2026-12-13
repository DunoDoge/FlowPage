import { escapeLike } from '../../common/SqlLike';
import { Database } from './Database';

// The long-idle sync_state key/value table now hosts two namespaced families:
// snap_ledger:<id> (size:mtime of the last uploaded snapshot) and
// snap_remote:<id> (remote snapshot etag). Neither belongs in bookmark columns.
export class SyncStateDao {
  async get(key: string): Promise<string | undefined> {
    const store = Database.getStore();
    const resultSet = await store.querySql('SELECT value FROM sync_state WHERE key = ?', [key]);
    let value: string | undefined = undefined;
    if (resultSet.goToFirstRow()) {
      value = resultSet.getString(resultSet.getColumnIndex('value'));
    }
    resultSet.close();
    return value;
  }

  async set(key: string, value: string): Promise<void> {
    const store = Database.getStore();
    await store.executeSql('INSERT OR REPLACE INTO sync_state (key, value) VALUES (?, ?)', [key, value]);
  }

  async delete(key: string): Promise<void> {
    const store = Database.getStore();
    await store.executeSql('DELETE FROM sync_state WHERE key = ?', [key]);
  }

  async deleteByPrefix(prefix: string): Promise<void> {
    const store = Database.getStore();
    await store.executeSql('DELETE FROM sync_state WHERE key LIKE ? ESCAPE \'\\\'', [`${escapeLike(prefix)}%`]);
  }

  // Keys under a namespace, e.g. every remote snapshot id currently indexed.
  async keysByPrefix(prefix: string): Promise<string[]> {
    const store = Database.getStore();
    const keys: string[] = [];
    const resultSet = await store.querySql(
      'SELECT key FROM sync_state WHERE key LIKE ? ESCAPE \'\\\'',
      [`${escapeLike(prefix)}%`]
    );
    while (resultSet.goToNextRow()) {
      keys.push(resultSet.getString(resultSet.getColumnIndex('key')));
    }
    resultSet.close();
    return keys;
  }
}
