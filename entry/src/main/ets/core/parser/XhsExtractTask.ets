import { ArticleCodec } from '../service/ArticleCodec';
import { parseXhsNote, xhsNoteDocument } from '../../common/XhsNote';

@Concurrent
export function extractXhsTask(html: string, noteId: string, pageUrl: string): string {
  const separator: string = '\u001F';
  const note = parseXhsNote(html, noteId);
  if (note === undefined) {
    return '';
  }
  const document = xhsNoteDocument(note, pageUrl);
  if (document.blocks.length === 0) {
    return '';
  }
  return `${note.title}${separator}${ArticleCodec.encode(document)}`;
}
