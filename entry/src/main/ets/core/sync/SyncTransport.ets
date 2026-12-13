import { RemoteItem, WebDavResponse } from './WebDavTypes';

export interface SyncTransport {
  test(): Promise<number>;
  ensureBase(): Promise<void>;
  listItems(): Promise<RemoteItem[]>;
  listTombstones(): Promise<string[]>;
  putTombstone(id: string): Promise<void>;
  get(name: string): Promise<WebDavResponse>;
  put(name: string, json: string, etag: string): Promise<string>;
  remove(name: string): Promise<void>;
  listFolders(): Promise<RemoteItem[]>;
  getFolder(name: string): Promise<WebDavResponse>;
  putFolder(name: string, json: string, etag: string): Promise<string>;
  removeFolder(name: string): Promise<void>;
  ensureSnapshotsDir(): Promise<void>;
  putSnapshot(id: string, content: string): Promise<void>;
  getSnapshot(id: string): Promise<WebDavResponse>;
  deleteSnapshot(id: string): Promise<void>;
  propfindSnapshots(): Promise<RemoteItem[]>;
}
