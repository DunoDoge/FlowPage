import { ArticleCodec } from '../service/ArticleCodec';
import { parseXhsNote, xhsNoteDocument } from '../../common/XhsNote';

@Concurrent
export function extractXhsTask(html: string, noteId: string): string {
  const separator: string = '\u001F';
  const note = parseXhsNote(html, noteId);
  if (note === undefined) {
    return '';
  }
  const document = xhsNoteDocument(note);
  if (document.blocks.length === 0) {
    return '';
  }
  return `${note.title}${separator}${ArticleCodec.encode(document)}`;
}
