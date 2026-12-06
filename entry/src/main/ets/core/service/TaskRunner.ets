import { taskpool } from '@kit.ArkTS';

// Shared taskpool runner for extractors that must stay off the UI thread.
// A cancelled task may still be running; callers keep a synchronous fallback.
export class TaskRunner {
  static runString(task: taskpool.Task, timeoutMs: number): Promise<string> {
    return new Promise<string>((resolve: (value: string) => void, reject: (reason: Object) => void) => {
      let settled = false;
      const timer = setTimeout(() => {
        if (settled) {
          return;
        }
        settled = true;
        try {
          taskpool.cancel(task);
        } catch (error) {
          // the task may already be gone
        }
        reject(new Error('task-timeout'));
      }, timeoutMs);
      taskpool.execute(task).then((result: Object) => {
        if (settled) {
          return;
        }
        settled = true;
        clearTimeout(timer);
        if (typeof result === 'string') {
          resolve(result);
        } else {
          reject(new Error('task-bad-result'));
        }
      }).catch((error: Object) => {
        if (settled) {
          return;
        }
        settled = true;
        clearTimeout(timer);
        reject(new Error('task-failed'));
      });
    });
  }
}
