// ArkWeb's runJavaScriptExt hands a JavaScript string back JSON-escaped: real
// newlines arrive as the two literal chars "\n", quotes as \" and control
// separators as literal "\u001F". Decoding one level is the shared bridge step;
// it must not be confused with the JSON escapes inside the payload itself.
const ESCAPED_SEPARATOR_LOWER: string = '\\u001f';
const ESCAPED_SEPARATOR_UPPER: string = '\\u001F';
const ESCAPED_UNIT_SEPARATOR_LOWER: string = '\\u001e';
const ESCAPED_UNIT_SEPARATOR_UPPER: string = '\\u001E';

function isBridgeEscaped(raw: string): boolean {
  return raw.indexOf(ESCAPED_SEPARATOR_LOWER) >= 0 || raw.indexOf(ESCAPED_SEPARATOR_UPPER) >= 0 ||
    raw.indexOf(ESCAPED_UNIT_SEPARATOR_LOWER) >= 0 || raw.indexOf(ESCAPED_UNIT_SEPARATOR_UPPER) >= 0;
}

function bridgeHexAt(input: string, start: number): number {
  if (start + 4 > input.length) {
    return -1;
  }
  for (let i = 0; i < 4; i++) {
    const ch = input.charAt(start + i);
    const isDigit = ch >= '0' && ch <= '9';
    const isLower = ch >= 'a' && ch <= 'f';
    const isUpper = ch >= 'A' && ch <= 'F';
    if (!isDigit && !isLower && !isUpper) {
      return -1;
    }
  }
  const code = parseInt(input.substring(start, start + 4), 16);
  return isNaN(code) ? -1 : code;
}

export function decodeBridgeString(input: string): string {
  let plain = '';
  let index = 0;
  while (index < input.length) {
    const ch = input.charAt(index);
    if (ch !== '\\' || index + 1 >= input.length) {
      plain = `${plain}${ch}`;
      index = index + 1;
      continue;
    }
    const next = input.charAt(index + 1);
    if (next === 'u') {
      const code = bridgeHexAt(input, index + 2);
      if (code >= 0) {
        plain = `${plain}${String.fromCharCode(code)}`;
        index = index + 6;
        continue;
      }
    }
    if (next === 'n') {
      plain = `${plain}\n`;
      index = index + 2;
      continue;
    }
    if (next === 'r') {
      plain = `${plain}\r`;
      index = index + 2;
      continue;
    }
    if (next === 't') {
      plain = `${plain}\t`;
      index = index + 2;
      continue;
    }
    if (next === '"' || next === '\\' || next === '/' || next === '\'') {
      plain = `${plain}${next}`;
      index = index + 2;
      continue;
    }
    plain = `${plain}${ch}`;
    index = index + 1;
  }
  return plain;
}

// Plain page text containing backslashes must be left untouched, so decode
// only when our separator markers show up.
export function decodeBridgeIfEscaped(raw: string): string {
  return isBridgeEscaped(raw) ? decodeBridgeString(raw) : raw;
}
