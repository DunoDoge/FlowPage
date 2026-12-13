import { RemoteItem } from './WebDavTypes';

// Module-level reuse: PROPFIND parsing runs every sync round.
const ETAG_RE: RegExp = new RegExp('<[^>]*getetag[^>]*>([^<]*)<', 'i');
const RESPONSE_RE: RegExp = new RegExp('<[^>]*response[^>]*>[\\s\\S]*?</[^>]*response>', 'gi');
const HREF_RE: RegExp = new RegExp('<[^>]*href[^>]*>([^<]*)<', 'i');
const SPACE_RE: RegExp = new RegExp('%20', 'g');
const AMP_RE: RegExp = new RegExp('&amp;', 'g');
const LT_RE: RegExp = new RegExp('&lt;', 'g');
const GT_RE: RegExp = new RegExp('&gt;', 'g');
const QUOT_RE: RegExp = new RegExp('&quot;', 'g');

export class WebDavXml {
  static decodeEntities(value: string): string {
    let text = value;
    text = text.replace(AMP_RE, '&');
    text = text.replace(LT_RE, '<');
    text = text.replace(GT_RE, '>');
    text = text.replace(QUOT_RE, '"');
    return text;
  }

  static parseEtag(xml: string): string {
    const match = ETAG_RE.exec(xml);
    if (match === null) {
      return '';
    }
    return WebDavXml.decodeEntities(match[1].trim());
  }

  static parseItems(xml: string): RemoteItem[] {
    return WebDavXml.parseItemsBySuffix(xml, '.json');
  }

  // Snapshots use one .txt file per bookmark instead of the record .json naming.
  static parseSnapshotItems(xml: string): RemoteItem[] {
    return WebDavXml.parseItemsBySuffix(xml, '.txt');
  }

  private static parseItemsBySuffix(xml: string, suffix: string): RemoteItem[] {
    const items: RemoteItem[] = [];
    const blocks = xml.match(RESPONSE_RE);
    if (blocks === null) {
      return items;
    }
    for (let i = 0; i < blocks.length; i++) {
      const block = blocks[i];
      const hrefMatch = HREF_RE.exec(block);
      if (hrefMatch === null) {
        continue;
      }
      let href = WebDavXml.decodeEntities(hrefMatch[1].trim());
      if (href.endsWith('/')) {
        continue;
      }
      const noQuery = href.split('?')[0];
      const segments = noQuery.split('/');
      let name = segments[segments.length - 1];
      name = name.replace(SPACE_RE, ' ');
      try {
        name = decodeURIComponent(name);
      } catch (error) {
        continue;
      }
      if (!name.endsWith(suffix)) {
        continue;
      }
      const item = new RemoteItem();
      item.name = name.substring(0, name.length - suffix.length);
      item.etag = WebDavXml.parseEtag(block);
      items.push(item);
    }
    return items;
  }
}
