import { i18n } from '@kit.LocalizationKit';
import { domainOf } from './UrlUtil';

const WHITESPACE = /\s+/g;

// Transliterator construction is not free; the list write path computes a key
// per row, so both converters are created once per process. A failed lookup is
// remembered too, which lets the fallback stay stable instead of retrying (and
// throwing) for every row.
let latinConverter: i18n.Transliterator | undefined = undefined;
let asciiConverter: i18n.Transliterator | undefined = undefined;
let convertersFailed: boolean = false;

function latinOf(): i18n.Transliterator | undefined {
  if (latinConverter === undefined && !convertersFailed) {
    try {
      latinConverter = i18n.Transliterator.getInstance('Any-Latn');
    } catch (error) {
      convertersFailed = true;
    }
  }
  return latinConverter;
}

function asciiOf(): i18n.Transliterator | undefined {
  if (asciiConverter === undefined && !convertersFailed) {
    try {
      asciiConverter = i18n.Transliterator.getInstance('Latin-ASCII');
    } catch (error) {
      convertersFailed = true;
    }
  }
  return asciiConverter;
}

function collapse(text: string): string {
  return text.trim().replace(WHITESPACE, ' ').toLowerCase();
}

export class SortKey {
  // Pinyin, tone-stripped, lowercase sorting key. Empty titles fall back to the
  // domain and then the raw URL so a key is always deterministic and non-empty.
  static keyOf(title: string, url: string): string {
    let source = title.trim();
    if (source.length === 0) {
      source = domainOf(url);
    }
    if (source.length === 0) {
      source = url.trim();
    }
    if (source.length === 0) {
      return '';
    }
    const latin = latinOf();
    const ascii = asciiOf();
    if (latin !== undefined && ascii !== undefined) {
      try {
        return collapse(ascii.transform(latin.transform(source)));
      } catch (error) {
        return collapse(source);
      }
    }
    return collapse(source);
  }

  // A-Z for a Latin leading letter; everything else (digits, symbols, emoji)
  // goes into the trailing '#' bucket.
  static initialOf(key: string): string {
    if (key.length === 0) {
      return '#';
    }
    const first = key.charAt(0);
    if (first >= 'a' && first <= 'z') {
      return first.toUpperCase();
    }
    if (first >= 'A' && first <= 'Z') {
      return first;
    }
    return '#';
  }
}
