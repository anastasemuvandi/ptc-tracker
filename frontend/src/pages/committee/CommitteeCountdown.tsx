import type { CommitteeSummary } from '@/api/types';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { nextDay, todayKigali } from '@/lib/time';

/** Kigali midnight at the start of a date. */
const kigaliMidnight = (date: string) => `${date}T00:00:00+02:00`;

/** Time until an upcoming committee starts, or until a running one's period ends (amber in its last 60 days). */
export function CommitteeCountdown({ c, className }: { c: Pick<CommitteeSummary, 'status' | 'currentPeriod'>; className?: string }) {
  const p = c.currentPeriod;
  if (c.status !== 'ACTIVE' || !p || p.closedOn) return null;
  if (p.startsOn > todayKigali()) {
    return <CountdownChip className={className} scheduledAt={kigaliMidnight(p.startsOn)} inKey="committee.countdown.startsIn" pastKey="committee.countdown.started" />;
  }
  return <CountdownChip className={className} scheduledAt={kigaliMidnight(nextDay(p.endsOn))} warnDays={60}
    inKey="committee.countdown.endsIn" pastKey="committee.countdown.ended" />;
}
