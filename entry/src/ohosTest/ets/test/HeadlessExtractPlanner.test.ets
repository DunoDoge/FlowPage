import { describe, it, expect } from '@ohos/hypium';
import { HeadlessExtractPlanner } from '../../../main/ets/common/HeadlessExtractPlanner';

export default function headlessExtractPlannerTest() {
  describe('HeadlessExtractPlannerTest', () => {
    it('pollsWhileLengthBelowThreshold', 0, () => {
      const shell = HeadlessExtractPlanner.verdictOnProbe(650, 0);
      expect(shell.extract).assertFalse();
      expect(shell.giveUp).assertFalse();
      const empty = HeadlessExtractPlanner.verdictOnProbe(0, 2400);
      expect(empty.extract).assertFalse();
      expect(empty.giveUp).assertFalse();
      const probeError = HeadlessExtractPlanner.verdictOnProbe(-1, 4800);
      expect(probeError.extract).assertFalse();
      expect(probeError.giveUp).assertFalse();
    });

    it('extractsOnceLengthReachesThreshold', 0, () => {
      const atBoundary = HeadlessExtractPlanner.verdictOnProbe(2048, 1200);
      expect(atBoundary.extract).assertTrue();
      expect(atBoundary.giveUp).assertFalse();
      const fullPage = HeadlessExtractPlanner.verdictOnProbe(180000, 6000);
      expect(fullPage.extract).assertTrue();
      expect(fullPage.giveUp).assertFalse();
    });

    it('thresholdBoundaryIsInclusive', 0, () => {
      expect(HeadlessExtractPlanner.htmlReachedThreshold(2047)).assertFalse();
      expect(HeadlessExtractPlanner.htmlReachedThreshold(2048)).assertTrue();
    });

    it('zeroBlocksFallsBackToPolling', 0, () => {
      const verdict = HeadlessExtractPlanner.verdictOnExtract(50000, 0, true, 5000);
      expect(verdict.write).assertFalse();
      expect(verdict.giveUp).assertFalse();
    });

    it('urlDriftIsNotReady', 0, () => {
      const verdict = HeadlessExtractPlanner.verdictOnExtract(50000, 6, false, 5000);
      expect(verdict.write).assertFalse();
      expect(verdict.giveUp).assertFalse();
    });

    it('givesUpAtDeadlineWithoutReadiness', 0, () => {
      const probe = HeadlessExtractPlanner.verdictOnProbe(650, 20000);
      expect(probe.extract).assertFalse();
      expect(probe.giveUp).assertTrue();
      const overDeadline = HeadlessExtractPlanner.verdictOnProbe(650, 26000);
      expect(overDeadline.giveUp).assertTrue();
      const extractNoBlocks = HeadlessExtractPlanner.verdictOnExtract(50000, 0, true, 20000);
      expect(extractNoBlocks.write).assertFalse();
      expect(extractNoBlocks.giveUp).assertTrue();
      const extractDrift = HeadlessExtractPlanner.verdictOnExtract(50000, 6, false, 21000);
      expect(extractDrift.write).assertFalse();
      expect(extractDrift.giveUp).assertTrue();
    });

    it('lateContentWinsOverDeadline', 0, () => {
      const probe = HeadlessExtractPlanner.verdictOnProbe(120000, 25000);
      expect(probe.extract).assertTrue();
      expect(probe.giveUp).assertFalse();
      const extract = HeadlessExtractPlanner.verdictOnExtract(50000, 6, true, 25000);
      expect(extract.write).assertTrue();
      expect(extract.giveUp).assertFalse();
    });

    it('writesWhenAllGatesPass', 0, () => {
      const verdict = HeadlessExtractPlanner.verdictOnExtract(50000, 6, true, 5000);
      expect(verdict.write).assertTrue();
      expect(verdict.giveUp).assertFalse();
    });

    it('overCapHtmlIsNotUsable', 0, () => {
      expect(HeadlessExtractPlanner.htmlUsable(0)).assertFalse();
      expect(HeadlessExtractPlanner.htmlUsable(-5)).assertFalse();
      expect(HeadlessExtractPlanner.htmlUsable(1500001)).assertFalse();
      expect(HeadlessExtractPlanner.htmlUsable(1500000)).assertTrue();
      const verdict = HeadlessExtractPlanner.verdictOnExtract(1500001, 6, true, 5000);
      expect(verdict.write).assertFalse();
      expect(verdict.giveUp).assertFalse();
    });

    it('staleGenerationSelfDrops', 0, () => {
      expect(HeadlessExtractPlanner.isStaleGeneration(1, 2)).assertTrue();
      expect(HeadlessExtractPlanner.isStaleGeneration(3, 7)).assertTrue();
      expect(HeadlessExtractPlanner.isStaleGeneration(2, 2)).assertFalse();
      expect(HeadlessExtractPlanner.isStaleGeneration(0, 0)).assertFalse();
    });

    it('exposesTuningConstants', 0, () => {
      expect(HeadlessExtractPlanner.MIN_HTML).assertEqual(2048);
      expect(HeadlessExtractPlanner.POLL_INTERVAL_MS).assertEqual(1200);
      expect(HeadlessExtractPlanner.DEADLINE_MS).assertEqual(20000);
    });
  });
}
