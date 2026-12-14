// Short-link expansion shared by sync intake. FlowRepository.saveUrl expands
// b23.tv / xhslink / douyin / t.cn short links before canonicalizing; the
// extension must do the same or the same link produces two url_keys (design
// D5). A HEAD request that follows redirects is enough — the browser grants us
// the host permission, and a failure falls back to the raw link.

import { isShortLink } from './urlkey.js';

const EXPAND_TIMEOUT_MS = 2000;

export async function expandShortLink(url, options = {}) {
  if (!isShortLink(url)) {
    return url;
  }
  const fetchImpl = options.fetchImpl || globalThis.fetch.bind(globalThis);
  const timeoutMs = options.timeoutMs || EXPAND_TIMEOUT_MS;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetchImpl(url, {
      method: 'HEAD',
      redirect: 'follow',
      credentials: 'omit',
      signal: controller.signal
    });
    const effective = response.url;
    if (typeof effective === 'string' && /^https?:\/\//i.test(effective)) {
      return effective;
    }
    return url;
  } catch (error) {
    return url;
  } finally {
    clearTimeout(timer);
  }
}
