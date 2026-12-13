const MS_PER_DAY: number = 86400000;

function pad2(value: number): string {
  return value < 10 ? `0${value}` : `${value}`;
}

// Local-time calendar day key, matching the user's notion of "today" on the card.
export function dateKeyOf(now: number): string {
  const date = new Date(now);
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
}

// Whole days since the Unix epoch at local midnight; stable across DST because
// the components are rebuilt into UTC midnight before division.
export function dayOrdinalOf(now: number): number {
  const date = new Date(now);
  return Math.floor(Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()) / MS_PER_DAY);
}

// Deterministic pick shared by the app and card processes. Same day + still in
// pool keeps the previous pick; otherwise the day ordinal rotates the pool.
export function resolvePick(poolIds: string[], lastPickId: string, lastPickDate: string, now: number): string {
  if (poolIds.length === 0) {
    return '';
  }
  const today = dateKeyOf(now);
  if (lastPickDate === today && lastPickId.length > 0 && poolIds.indexOf(lastPickId) >= 0) {
    return lastPickId;
  }
  let index = dayOrdinalOf(now) % poolIds.length;
  if (index < 0) {
    index = index + poolIds.length;
  }
  return poolIds[index];
}
