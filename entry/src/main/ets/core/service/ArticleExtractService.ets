import { taskpool } from '@kit.ArkTS';
import { ArticleDocument } from '../../model/Article';
import { ArticleCodec } from './ArticleCodec';
import { ArticleExtractor } from '../parser/ArticleExtractor';
import { extractArticleTask } from '../parser/ArticleExtractTask';
import { TaskRunner } from './TaskRunner';

const TASK_TIMEOUT_MS: number = 4000;

export class ArticleExtractService {
  static async extractAsync(html: string, title: string, baseUrl: string): Promise<ArticleDocument> {
    try {
      const task = new taskpool.Task(extractArticleTask, html, title, baseUrl);
      const encoded = await TaskRunner.runString(task, TASK_TIMEOUT_MS);
      return ArticleCodec.decode(encoded);
    } catch (error) {
      // A cancelled task may still be running; rebuilding synchronously keeps the reader usable.
    }
    return ArticleExtractor.extract(html, title, baseUrl);
  }
}
