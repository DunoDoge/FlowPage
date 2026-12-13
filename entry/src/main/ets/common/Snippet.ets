const DEFAULT_RADIUS: number = 30;
const WHITESPACE_RUN: RegExp = new RegExp('[\\s\\u3000]+', 'g');

function isLowSurrogate(code: number): boolean {
  return code >= 0xDC00 && code <= 0xDFFF;
}

// Body text is stored lowercased, so the snippet is lowercased too. Slice on
// code-point boundaries so a cut never produces a lone surrogate.
export function extractSnippet(body: string, keyword: string, radius: number = DEFAULT_RADIUS): string {
  const needle = keyword.trim().toLowerCase();
  if (body.length === 0 || needle.length === 0) {
    return '';
  }
  // Body text is indexed in lowercase; derive the snippet from the same
  // lowercase form so highlighting stays aligned and output is case-stable.
  const lower = body.toLowerCase();
  const found = lower.indexOf(needle);
  if (found < 0) {
    return '';
  }
  const safeRadius = radius > 0 ? radius : DEFAULT_RADIUS;
  let start = found - safeRadius;
  if (start < 0) {
    start = 0;
  }
  let end = found + needle.length + safeRadius;
  if (end > lower.length) {
    end = lower.length;
  }
  if (start > 0 && isLowSurrogate(lower.charCodeAt(start))) {
    start = start - 1;
  }
  if (end < lower.length && isLowSurrogate(lower.charCodeAt(end))) {
    end = end - 1;
  }
  let text = lower.substring(start, end).replace(WHITESPACE_RUN, ' ').trim();
  if (text.length === 0) {
    return '';
  }
  if (start > 0) {
    text = `…${text}`;
  }
  if (end < lower.length) {
    text = `${text}…`;
  }
  return text;
}
