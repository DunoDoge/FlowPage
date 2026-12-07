import { taskpool } from '@kit.ArkTS';
import { XhsExtraction, parseXhsNote, xhsNoteDocument } from '../../common/XhsNote';
import { ArticleCodec } from './ArticleCodec';
import { TaskRunner } from './TaskRunner';
import { extractXhsTask } from '../parser/XhsExtractTask';

const TASK_TIMEOUT_MS: number = 4000;
const TITLE_SEPARATOR: string = '\u001F';

export class XhsExtractService {
  static async extractAsync(html: string, noteId: string, pageUrl: string = ''):
    Promise<XhsExtraction | undefined> {
    try {
      const task = new taskpool.Task(extractXhsTask, html, noteId, pageUrl);
      const encoded = await TaskRunner.runString(task, TASK_TIMEOUT_MS);
      return XhsExtractService.decode(encoded);
    } catch (error) {
      // A cancelled task may still be running; the synchronous fallback keeps
      // the extraction usable without blocking the normal path.
    }
    return XhsExtractService.extractSync(html, noteId, pageUrl);
  }

  private static extractSync(html: string, noteId: string, pageUrl: string):
    XhsExtraction | undefined {
    const note = parseXhsNote(html, noteId);
    if (note === undefined) {
      return undefined;
    }
    const article = xhsNoteDocument(note, pageUrl);
    if (article.blocks.length === 0) {
      return undefined;
    }
    const extraction = new XhsExtraction();
    extraction.title = note.title;
    extraction.article = article;
    return extraction;
  }

  private static decode(raw: string): XhsExtraction | undefined {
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
    const extraction = new XhsExtraction();
    extraction.title = raw.substring(0, separator);
    extraction.article = article;
    return extraction;
  }
}
