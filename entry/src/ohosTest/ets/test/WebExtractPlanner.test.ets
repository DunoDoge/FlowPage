import { describe, it, expect } from '@ohos/hypium';
import { WebExtractPlanner } from '../../../main/ets/common/WebExtractPlanner';

export default function webExtractPlannerTest() {
  describe('WebExtractPlannerTest', () => {
    it('pollsWhileLengthBelowThreshold', 0, () => {
      const shell = WebExtractPlanner.verdictOnProbe(650, 0);
      expect(shell.extract).assertFalse();
      expect(shell.giveUp).assertFalse();
      const empty = WebExtractPlanner.verdictOnProbe(0, 2400);
      expect(empty.extract).assertFalse();
      expect(empty.giveUp).assertFalse();
      const probeError = WebExtractPlanner.verdictOnProbe(-1, 4800);
      expect(probeError.extract).assertFalse();
      expect(probeError.giveUp).assertFalse();
    });

    it('extractsOnceLengthReachesThreshold', 0, () => {
      const atBoundary = WebExtractPlanner.verdictOnProbe(2048, 1200);
      expect(atBoundary.extract).assertTrue();
      expect(atBoundary.giveUp).assertFalse();
      const fullPage = WebExtractPlanner.verdictOnProbe(180000, 6000);
      expect(fullPage.extract).assertTrue();
      expect(fullPage.giveUp).assertFalse();
    });

    it('thresholdBoundaryIsInclusive', 0, () => {
      expect(WebExtractPlanner.htmlReachedThreshold(2047)).assertFalse();
      expect(WebExtractPlanner.htmlReachedThreshold(2048)).assertTrue();
    });

    it('zeroBlocksFallsBackToPolling', 0, () => {
      const verdict = WebExtractPlanner.verdictOnExtract(50000, 0, true, 5000);
      expect(verdict.write).assertFalse();
      expect(verdict.giveUp).assertFalse();
    });

    it('urlDriftIsNotReady', 0, () => {
      const verdict = WebExtractPlanner.verdictOnExtract(50000, 6, false, 5000);
      expect(verdict.write).assertFalse();
      expect(verdict.giveUp).assertFalse();
    });

    it('givesUpAtDeadlineWithoutReadiness', 0, () => {
      const probe = WebExtractPlanner.verdictOnProbe(650, 40000);
      expect(probe.extract).assertFalse();
      expect(probe.giveUp).assertTrue();
      const overDeadline = WebExtractPlanner.verdictOnProbe(650, 46000);
      expect(overDeadline.giveUp).assertTrue();
      const extractNoBlocks = WebExtractPlanner.verdictOnExtract(50000, 0, true, 40000);
      expect(extractNoBlocks.write).assertFalse();
      expect(extractNoBlocks.giveUp).assertTrue();
      const extractDrift = WebExtractPlanner.verdictOnExtract(50000, 6, false, 41000);
      expect(extractDrift.write).assertFalse();
      expect(extractDrift.giveUp).assertTrue();
    });

    it('lateContentWinsOverDeadline', 0, () => {
      const probe = WebExtractPlanner.verdictOnProbe(120000, 45000);
      expect(probe.extract).assertTrue();
      expect(probe.giveUp).assertFalse();
      const extract = WebExtractPlanner.verdictOnExtract(50000, 6, true, 45000);
      expect(extract.write).assertTrue();
      expect(extract.giveUp).assertFalse();
    });

    it('writesWhenAllGatesPass', 0, () => {
      const verdict = WebExtractPlanner.verdictOnExtract(50000, 6, true, 5000);
      expect(verdict.write).assertTrue();
      expect(verdict.giveUp).assertFalse();
    });

    it('overCapHtmlIsNotUsable', 0, () => {
      expect(WebExtractPlanner.htmlUsable(0)).assertFalse();
      expect(WebExtractPlanner.htmlUsable(-5)).assertFalse();
      expect(WebExtractPlanner.htmlUsable(1500001)).assertFalse();
      expect(WebExtractPlanner.htmlUsable(1500000)).assertTrue();
      const verdict = WebExtractPlanner.verdictOnExtract(1500001, 6, true, 5000);
      expect(verdict.write).assertFalse();
      expect(verdict.giveUp).assertFalse();
    });


    it('exposesTuningConstants', 0, () => {
      expect(WebExtractPlanner.MIN_HTML).assertEqual(2048);
      expect(WebExtractPlanner.POLL_INTERVAL_MS).assertEqual(1200);
      expect(WebExtractPlanner.DEADLINE_MS).assertEqual(40000);
    });
  });
}
