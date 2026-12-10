import { taskpool } from '@kit.ArkTS';
import { DouyinExtraction, douyinExtractionFromDetail } from '../../common/DouyinNote';
import { ArticleCodec } from './ArticleCodec';
import { TaskRunner } from './TaskRunner';
import { extractDouyinTask } from '../parser/DouyinExtractTask';

const TASK_TIMEOUT_MS: number = 4000;
const FIELD_SEPARATOR: string = '\u001F';
const TAG_SEPARATOR: string = '\u001E';

export class DouyinExtractService {
  static async extractAsync(payload: string, pageUrl: string = ''):
    Promise<DouyinExtraction | undefined> {
    try {
      const task = new taskpool.Task(extractDouyinTask, payload, pageUrl);
      const encoded = await TaskRunner.runString(task, TASK_TIMEOUT_MS);
      return DouyinExtractService.decode(encoded);
    } catch (error) {
      // A cancelled task may still be running; the synchronous fallback keeps
      // the extraction usable without blocking the normal path.
    }
    return douyinExtractionFromDetail(payload, pageUrl);
  }

  private static decode(raw: string): DouyinExtraction | undefined {
    if (raw.length === 0) {
      return undefined;
    }
    const first = raw.indexOf(FIELD_SEPARATOR);
    if (first < 0) {
      return undefined;
    }
    const second = raw.indexOf(FIELD_SEPARATOR, first + 1);
    if (second < 0) {
      return undefined;
    }
    const article = ArticleCodec.decode(raw.substring(second + 1));
    if (article.blocks.length === 0) {
      return undefined;
    }
    const extraction = new DouyinExtraction();
    extraction.title = raw.substring(0, first);
    const tagPart = raw.substring(first + 1, second);
    if (tagPart.length > 0) {
      extraction.tags = tagPart.split(TAG_SEPARATOR);
    }
    extraction.article = article;
    return extraction;
  }
}
