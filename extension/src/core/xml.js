// Port of entry/src/main/ets/core/sync/WebDavXml.ets: just enough PROPFIND
// parsing for the FlowPage/v1 directory listing.

const ETAG_RE = /<[^>]*getetag[^>]*>([^<]*)</i;
const RESPONSE_RE = /<[^>]*response[^>]*>[\s\S]*?<\/[^>]*response>/gi;
const HREF_RE = /<[^>]*href[^>]*>([^<]*)</i;

export function decodeEntities(value) {
  return value
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"');
}

export function parseEtag(xml) {
  const match = ETAG_RE.exec(xml);
  if (match === null) {
    return '';
  }
  return decodeEntities(match[1].trim());
}

export function parseItems(xml, suffix = '.json') {
  const items = [];
  const blocks = xml.match(RESPONSE_RE);
  if (blocks === null) {
    return items;
  }
  for (const block of blocks) {
    const hrefMatch = HREF_RE.exec(block);
    if (hrefMatch === null) {
      continue;
    }
    const href = decodeEntities(hrefMatch[1].trim());
    if (href.endsWith('/')) {
      continue;
    }
    const noQuery = href.split('?')[0];
    const segments = noQuery.split('/');
    let name = segments[segments.length - 1].replace(/%20/g, ' ');
    try {
      name = decodeURIComponent(name);
    } catch (error) {
      continue;
    }
    if (!name.endsWith(suffix)) {
      continue;
    }
    items.push({
      name: name.substring(0, name.length - suffix.length),
      etag: parseEtag(block)
    });
  }
  return items;
}

export function escapeXml(text) {
  return String(text)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}
