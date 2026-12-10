import { ArticleCodec } from '../service/ArticleCodec';
import { douyinExtractionFromDetail } from '../../common/DouyinNote';

// Transport across the taskpool boundary: title, tag list and encoded article
// are joined with control separators; the article itself never crosses as an
// object (ArticleDocument is not Sendable).
@Concurrent
export function extractDouyinTask(payload: string, pageUrl: string): string {
  const fieldSeparator: string = '\u001F';
  const tagSeparator: string = '\u001E';
  const extraction = douyinExtractionFromDetail(payload, pageUrl);
  if (extraction === undefined) {
    return '';
  }
  return `${extraction.title}${fieldSeparator}${extraction.tags.join(tagSeparator)}` +
    `${fieldSeparator}${ArticleCodec.encode(extraction.article)}`;
}
