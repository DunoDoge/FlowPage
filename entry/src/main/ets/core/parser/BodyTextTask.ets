import { ArticleCodec } from '../service/ArticleCodec';

// Snapshot decoding must stay off the UI thread during startup backfill; the
// task only accepts and returns plain strings (ArticleDocument is not Sendable).
@Concurrent
export function bodyTextTask(content: string): string {
  return ArticleCodec.decode(content).plainText().toLowerCase();
}
