import type { CommitteeSummary } from '@/api/types';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { daysUntil, nextDay, todayKigali } from '@/lib/time';

/** The countdown shows only in the last days before the date. */
const SHOW_WITHIN_DAYS = 30;

/** Kigali midnight at the start of a date. */
const kigaliMidnight = (date: string) => `${date}T00:00:00+02:00`;

/** In the last 30 days: time until an upcoming committee starts, or until a running one's period ends (amber). */
export function CommitteeCountdown({ c, className }: { c: Pick<CommitteeSummary, 'status' | 'currentPeriod'>; className?: string }) {
  const p = c.currentPeriod;
  if (c.status !== 'ACTIVE' || !p || p.closedOn) return null;
  if (p.startsOn > todayKigali()) {
    if (daysUntil(p.startsOn) >= SHOW_WITHIN_DAYS) return null;
    return <CountdownChip className={className} scheduledAt={kigaliMidnight(p.startsOn)} inKey="committee.countdown.startsIn" pastKey="committee.countdown.started" />;
  }
  if (daysUntil(p.endsOn) >= SHOW_WITHIN_DAYS) return null;
  return <CountdownChip className={className} scheduledAt={kigaliMidnight(nextDay(p.endsOn))} warnDays={SHOW_WITHIN_DAYS}
    inKey="committee.countdown.endsIn" pastKey="committee.countdown.ended" />;
}
