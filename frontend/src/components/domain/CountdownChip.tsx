import { useTranslation } from 'react-i18next';
import { Clock } from 'lucide-react';
import { countdown } from '@/lib/time';
import { useNow } from '@/hooks/useNow';
import { cn } from '@/lib/utils';

/** Compact time left before a planned session starts (amber once the start has passed).
 *  Other deadlines pass their own wording (`inKey`, `pastKey`, given `{{time}}`) and `warnDays`. */
export function CountdownChip({ scheduledAt, className, inKey = 'sessions.countdown.in', pastKey = 'sessions.countdown.lateBy', warnDays }: {
  scheduledAt: string; className?: string; inKey?: string; pastKey?: string; warnDays?: number;
}) {
  const { t } = useTranslation();
  const c = countdown(scheduledAt, useNow());
  const warn = c.past || (warnDays !== undefined && c.days < warnDays);
  const pad = (n: number) => String(n).padStart(2, '0');
  const time = c.days > 0
    ? t('sessions.countdown.compactDays', { d: c.days, h: pad(c.hours), m: pad(c.minutes) })
    : t('sessions.countdown.compact', { h: pad(c.hours), m: pad(c.minutes), s: pad(c.seconds) });
  return (
    <span role="timer" aria-live="off" className={cn('inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-medium tabular-nums',
      warn ? 'bg-warning/15 text-warning-foreground' : 'bg-primary/10 text-primary', className)}>
      <Clock className="h-3.5 w-3.5" aria-hidden />
      {t(c.past ? pastKey : inKey, { time })}
    </span>
  );
}
