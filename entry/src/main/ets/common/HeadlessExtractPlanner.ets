// Pure readiness/timeout/generation verdicts for the headless Zhihu extractor
// (design.md D16.2). Kept IO-free so device tests can cover the two-stage
// probe ladder without loading a real page. Content-first ordering: content
// that already passed a gate wins over the deadline — the deadline stops
// waiting, it never discards produced content.

import { MAX_WEB_HTML } from './WebDocument';

export class ProbeVerdict {
  // True → fetch full-page HTML and run the extractor.
  extract: boolean = false;
  // True → deadline exceeded without readiness, run failed.
  giveUp: boolean = false;
  // Both false → keep polling.
}

export class ExtractVerdict {
  // True → backfill the bookmark snapshot via applyWebExtract.
  write: boolean = false;
  // True → deadline exceeded without usable content, run failed.
  giveUp: boolean = false;
  // Both false → back to polling (page may still be mid-challenge).
}

export class HeadlessExtractPlanner {
  // Challenge shells sit around ~650B; real pages are well over 100KB.
  static readonly MIN_HTML: number = 2048;
  static readonly POLL_INTERVAL_MS: number = 1200;
  static readonly DEADLINE_MS: number = 20000;

  // A callback captured by an older run must self-drop: a newer extraction
  // request bumped the generation, so the old run's results are stale.
  static isStaleGeneration(runGeneration: number, liveGeneration: number): boolean {
    return runGeneration !== liveGeneration;
  }

  static htmlReachedThreshold(len: number): boolean {
    return len >= HeadlessExtractPlanner.MIN_HTML;
  }

  // Full-page HTML is usable only when non-empty and under the memory cap.
  static htmlUsable(len: number): boolean {
    return len > 0 && len <= MAX_WEB_HTML;
  }

  static verdictOnProbe(htmlLen: number, elapsedMs: number): ProbeVerdict {
    const verdict = new ProbeVerdict();
    if (HeadlessExtractPlanner.htmlReachedThreshold(htmlLen)) {
      verdict.extract = true;
      return verdict;
    }
    if (elapsedMs >= HeadlessExtractPlanner.DEADLINE_MS) {
      verdict.giveUp = true;
    }
    return verdict;
  }

  // write requires every D16.2 gate: usable decoded HTML, extracted blocks,
  // and a live URL still matching the bookmark (login walls and risk-control
  // redirects are not "ready"). Any failure falls back to polling until the
  // deadline turns it into giveUp.
  static verdictOnExtract(htmlLen: number, blocks: number, urlMatches: boolean, elapsedMs: number): ExtractVerdict {
    const verdict = new ExtractVerdict();
    if (HeadlessExtractPlanner.htmlUsable(htmlLen) && blocks > 0 && urlMatches) {
      verdict.write = true;
      return verdict;
    }
    if (elapsedMs >= HeadlessExtractPlanner.DEADLINE_MS) {
      verdict.giveUp = true;
    }
    return verdict;
  }
}
