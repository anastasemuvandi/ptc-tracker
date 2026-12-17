import { useTranslation } from 'react-i18next';
import { Badge } from '@/components/ui/badge';
import { todayKigali } from '@/lib/time';

/** Upcoming while an active committee's period has not started; otherwise Active, Ended or Dissolved. */
export function CommitteeStatusBadge({ c }: { c: { status: string; currentPeriod?: { startsOn: string | null } | null } }) {
  const { t } = useTranslation();
  const upcoming = c.status === 'ACTIVE' && !!c.currentPeriod?.startsOn && c.currentPeriod.startsOn > todayKigali();
  const key = upcoming ? 'UPCOMING' : c.status;
  const variant = key === 'ACTIVE' ? 'success' : key === 'UPCOMING' ? 'outline' : 'secondary';
  return <Badge variant={variant}>{t(`committee.status.${key}`, { defaultValue: key })}</Badge>;
}
