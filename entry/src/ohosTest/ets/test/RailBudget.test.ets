import { describe, it, expect } from '@ohos/hypium';
import {
  railTagScrollCap,
  TAG_CAP_MAX,
  TAG_CHROME,
  TAG_MIN_ROW,
  TREE_FLOOR,
  SYNC_H,
  RAIL_MISC
} from '../../../main/ets/common/RailBudget';

export default function railBudgetTest() {
  describe('RailBudgetTest', () => {
    // Resident overhead reused by the boundary cases below: nav + smart
    // views (measured defaults for the current rail) plus the fixed blocks
    // the budget always reserves.
    const resident: number = 211 + 261 + SYNC_H + RAIL_MISC + TAG_CHROME + TREE_FLOOR;

    it('keepsFullCapOnTallRails', 0, () => {
      // Above the full-cap boundary the cap stays pinned at TAG_CAP_MAX.
      expect(railTagScrollCap(resident + TAG_CAP_MAX, 211, 261)).assertEqual(TAG_CAP_MAX);
      expect(railTagScrollCap(resident + TAG_CAP_MAX + 400, 211, 261)).assertEqual(TAG_CAP_MAX);
    });

    it('shrinksLinearlyWithRailHeight', 0, () => {
      // Inside the shrink band the cap follows rail height one to one. The
      // hide threshold (host compares against TAG_MIN_ROW) sees the raw
      // leftover — the function itself never zeroes early.
      expect(railTagScrollCap(resident + 120, 211, 261)).assertEqual(120);
      expect(railTagScrollCap(resident + 80, 211, 261)).assertEqual(80);
      expect(railTagScrollCap(resident + TAG_MIN_ROW, 211, 261)).assertEqual(TAG_MIN_ROW);
      expect(railTagScrollCap(resident + TAG_MIN_ROW - 1, 211, 261)).assertEqual(TAG_MIN_ROW - 1);
    });

    it('clampsToZeroBelowTheShrinkBand', 0, () => {
      // At and under the resident overhead the cap is zero, never negative.
      expect(railTagScrollCap(resident, 211, 261)).assertEqual(0);
      expect(railTagScrollCap(resident - 1, 211, 261)).assertEqual(0);
      expect(railTagScrollCap(100, 211, 261)).assertEqual(0);
    });

    it('staysContinuousAcrossClampBoundaries', 0, () => {
      // One-vertex steps around both clamp boundaries: no jump.
      const fullAt: number = resident + TAG_CAP_MAX;
      expect(railTagScrollCap(fullAt, 211, 261)).assertEqual(TAG_CAP_MAX);
      expect(railTagScrollCap(fullAt + 1, 211, 261)).assertEqual(TAG_CAP_MAX);
      expect(railTagScrollCap(fullAt - 1, 211, 261)).assertEqual(TAG_CAP_MAX - 1);
      expect(railTagScrollCap(resident, 211, 261)).assertEqual(0);
      expect(railTagScrollCap(resident + 1, 211, 261)).assertEqual(1);
    });

    it('defaultsToFullCapBeforeFirstMeasurement', 0, () => {
      // Unmeasured rail (no onAreaChange yet) renders optimistically.
      expect(railTagScrollCap(0, 211, 261)).assertEqual(TAG_CAP_MAX);
      expect(railTagScrollCap(-1, 211, 261)).assertEqual(TAG_CAP_MAX);
      expect(railTagScrollCap(0, 0, 0)).assertEqual(TAG_CAP_MAX);
    });
  });
}
