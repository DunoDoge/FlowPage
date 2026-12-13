// Escapes a raw substring for use with `LIKE ? ESCAPE '\'`. Shared so metadata
// and body search keep identical wildcard semantics.
export function escapeLike(value: string): string {
  let text = value.split('\\').join('\\\\');
  text = text.split('%').join('\\%');
  text = text.split('_').join('\\_');
  return text;
}
