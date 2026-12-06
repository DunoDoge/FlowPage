import { ArticleCodec } from '../service/ArticleCodec';
import { parseBilibiliOpus } from '../../common/BilibiliOpus';

@Concurrent
export function extractBilibiliOpusTask(raw: string): string {
  const extraction = parseBilibiliOpus(raw);
  if (extraction === undefined || extraction.article.blocks.length === 0) {
    return '';
  }
  const separator: string = '\u001F';
  return `${extraction.title}${separator}${ArticleCodec.encode(extraction.article)}`;
}
