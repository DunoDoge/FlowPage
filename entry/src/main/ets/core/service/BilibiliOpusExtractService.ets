import { taskpool } from '@kit.ArkTS';
import { BilibiliOpusExtraction, parseBilibiliOpus } from '../../common/BilibiliOpus';
import { ArticleCodec } from './ArticleCodec';
import { TaskRunner } from './TaskRunner';
import { extractBilibiliOpusTask } from '../parser/BilibiliOpusExtractTask';

const TASK_TIMEOUT_MS: number = 4000;
const TITLE_SEPARATOR: string = '\u001F';

export class BilibiliOpusExtractService {
  static async extractAsync(raw: string): Promise<BilibiliOpusExtraction | undefined> {
    try {
      const task = new taskpool.Task(extractBilibiliOpusTask, raw);
      const encoded = await TaskRunner.runString(task, TASK_TIMEOUT_MS);
      return BilibiliOpusExtractService.decode(encoded);
    } catch (error) {
      // A cancelled task may still be running; the synchronous fallback keeps
      // the extraction usable without blocking the normal path.
    }
    return BilibiliOpusExtractService.extractSync(raw);
  }

  static extractSync(raw: string): BilibiliOpusExtraction | undefined {
    return parseBilibiliOpus(raw);
  }

  private static decode(raw: string): BilibiliOpusExtraction | undefined {
    if (raw.length === 0) {
      return undefined;
    }
    const separator = raw.indexOf(TITLE_SEPARATOR);
    if (separator < 0) {
      return undefined;
    }
    const article = ArticleCodec.decode(raw.substring(separator + 1));
    if (article.blocks.length === 0) {
      return undefined;
    }
    const extraction = new BilibiliOpusExtraction();
    extraction.title = raw.substring(0, separator);
    extraction.article = article;
    return extraction;
  }
}
