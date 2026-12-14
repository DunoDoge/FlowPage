// Port of entry/src/main/ets/core/sync/WebDavRetryPlanner.ets. Transient
// failures retry with backoff; everything else fails fast so LWW and If-Match
// keep their semantics. Kept IO-free and injectable for tests.

export const MAX_ATTEMPTS = 3;
const BACKOFF_MS = [500, 1000, 2000];
const RETRY_AFTER_CAP_MS = 5000;

export function isRetryableStatus(status) {
  return status === 429 || status === 502 || status === 503 || status === 504;
}

export function retryAfterMillis(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) {
    return 0;
  }
  return Math.round(seconds * 1000);
}

function plan(attemptsMade, retryAfterMs) {
  if (attemptsMade >= MAX_ATTEMPTS) {
    return { retry: false, delayMs: 0 };
  }
  const index = attemptsMade < 1 ? 0 : attemptsMade - 1;
  let delay = BACKOFF_MS[index];
  if (retryAfterMs > 0) {
    if (retryAfterMs > RETRY_AFTER_CAP_MS) {
      // The server asks for more than the cap: fail this request now instead
      // of stalling the whole round.
      return { retry: false, delayMs: 0 };
    }
    delay = retryAfterMs;
  }
  return { retry: true, delayMs: delay };
}

export function planForStatus(attemptsMade, status, retryAfterMs) {
  if (!isRetryableStatus(status)) {
    return { retry: false, delayMs: 0 };
  }
  return plan(attemptsMade, retryAfterMs);
}

export function planForNetworkError(attemptsMade) {
  return plan(attemptsMade, 0);
}
