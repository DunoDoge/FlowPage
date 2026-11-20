import { rcp } from '@kit.RemoteCommunicationKit';
import { BROWSER_UA } from '../../common/HttpHeaders';
import { resolveHttpUrl } from '../../common/UrlUtil';
import { isShortLink } from '../../common/PlatformLink';

const EXPAND_TIMEOUT_MS: number = 2000;

// @ohos.net.http cannot observe a 3xx: maxRedirects 0 makes that stack throw
// 2300047 instead of returning the redirect response, so the Location header
// is unreadable there. rcp follows the redirects and reports the final
// address as effectiveUrl, which is the only reliable expansion source.
export class PlatformLinkResolver {
  static async expand(rawUrl: string): Promise<string> {
    if (!isShortLink(rawUrl)) {
      return rawUrl;
    }
    let session: rcp.Session | undefined = undefined;
    try {
      session = rcp.createSession({
        requestConfiguration: {
          transfer: {
            autoRedirect: true,
            timeout: { connectMs: EXPAND_TIMEOUT_MS, transferMs: EXPAND_TIMEOUT_MS }
          }
        }
      });
      // HEAD keeps the landing page body off the wire; a landing edge that
      // rejects HEAD still answers with a location-bearing effectiveUrl.
      const request = new rcp.Request(rawUrl, 'HEAD', { 'User-Agent': BROWSER_UA });
      const response = await session.fetch(request);
      const effective = response.effectiveUrl;
      if (effective === undefined) {
        return rawUrl;
      }
      const resolved = resolveHttpUrl(rawUrl, effective.href);
      return resolved.length > 0 ? resolved : rawUrl;
    } catch (error) {
      return rawUrl;
    } finally {
      if (session !== undefined) {
        session.close();
      }
    }
  }
}
