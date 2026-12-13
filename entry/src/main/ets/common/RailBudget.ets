// Docked rail vertical budget: when the window gets short, the tag section
// yields before the folder tree. Constants are derived from the current rail
// blocks — revisit them whenever the referenced rows change.

// Tag scroll viewport cap on tall rails (TagSection's historical maxHeight).
export const TAG_CAP_MAX: number = 200;

// Tag section chrome: header row 40 + divider 1 (TagSection).
export const TAG_CHROME: number = 41;

// One tag row; below this cap the section cannot show a single row and the
// host unmounts it entirely, header included.
export const TAG_MIN_ROW: number = 40;

// Folder tree target floor: section header 40 + divider 1 + 3 rows of 42
// (FolderPanel). Spec floor is header + at least one row; three rows is the
// implementation target.
export const TREE_FLOOR: number = 170;

// Sync summary row height (SyncSection).
export const SYNC_H: number = 44;

// Divider above the sync section: strokeWidth 1 + margin top 4.
export const RAIL_MISC: number = 5;

// Scroll viewport height for the rail tag section. The folder tree keeps its
// floor first; tags absorb the leftover, clamped to [0, TAG_CAP_MAX]. An
// unmeasured rail (railHeight <= 0, before the first onAreaChange callback)
// optimistically renders at full cap so tall rails never flash the section
// away on the first frame.
export function railTagScrollCap(railHeight: number, navHeight: number,
  smartHeight: number): number {
  if (railHeight <= 0) {
    return TAG_CAP_MAX;
  }
  const leftover = railHeight - navHeight - smartHeight - SYNC_H - RAIL_MISC
    - TAG_CHROME - TREE_FLOOR;
  return Math.min(Math.max(leftover, 0), TAG_CAP_MAX);
}
