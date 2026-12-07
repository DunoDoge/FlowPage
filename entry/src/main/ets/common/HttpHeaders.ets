// Platform type boundary: @ohos.net.http types response headers as Object, and
// ArkTS forbids dynamic property access. This is the single place that narrows
// them to a record, mirroring WebDavTransport's existing boundary.
export function asHeaders(raw: Object): Record<string, string> {
  return raw as Record<string, string>;
}

export function headerValue(headers: Record<string, string>, name: string): string {
  const keys = Object.keys(headers);
  const lower = name.toLowerCase();
  for (let i = 0; i < keys.length; i++) {
    if (keys[i].toLowerCase() === lower) {
      return headers[keys[i]];
    }
  }
  return '';
}

// Real mobile Chrome UA shared by every outbound page fetch. Content gates
// are UA-sensitive in the wild: XHS answers a self-declared client with a
// login wall, and the note's og metadata only ships to a browser-looking
// UA. One constant, all fetchers, no per-service strings.
export const BROWSER_UA: string =
  'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) ' +
  'Chrome/131.0.0.0 Mobile Safari/537.36';

// Honest self-declared client UA. Zhihu's edge 403s a bare mobile Chrome UA
// (no client hints, no cookies) while serving this one a full 200 page —
// real-device A/B across the two UA rounds. Do not point zhihu fetches at
// BROWSER_UA; keep the exact proven string.
export const CLIENT_UA: string = 'Mozilla/5.0 (Phone; HarmonyOS) FlowPage/1.0';

// Desktop Chrome UA for the in-app player overlay: player.bilibili.com
// redirects UA carrying mobile identifiers to the mobile web shell, and the
// embed player has no mobile layout worth taking. No Mobile/Android tokens.
export const DESKTOP_UA: string =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) ' +
  'Chrome/131.0.0.0 Safari/537.36';