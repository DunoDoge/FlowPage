import { taskpool } from '@kit.ArkTS';
import { bodyTextTask } from '../parser/BodyTextTask';
import { ArticleCodec } from './ArticleCodec';
import { TaskRunner } from './TaskRunner';

const TASK_TIMEOUT_MS: number = 4000;

export class BodyTextService {
  static async extractAsync(content: string): Promise<string> {
    try {
      const task = new taskpool.Task(bodyTextTask, content);
      return await TaskRunner.runString(task, TASK_TIMEOUT_MS);
    } catch (error) {
      // A cancelled task may still be running; the synchronous decode keeps the
      // index usable instead of leaving the snapshot unindexed.
    }
    return BodyTextService.extractSync(content);
  }

  static extractSync(content: string): string {
    return ArticleCodec.decode(content).plainText().toLowerCase();
  }
}
