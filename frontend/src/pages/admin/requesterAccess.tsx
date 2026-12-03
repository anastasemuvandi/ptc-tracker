import { useTranslation } from 'react-i18next';
import type { RequesterAccessInput, RequesterCategory, UserRow } from '@/api/types';
import { Badge } from '@/components/ui/badge';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { daysUntil, formatDate, todayKigali } from '@/lib/time';

/** A requester's access as edited in a form: category and period. */
export interface AccessDraft { category: RequesterCategory | ''; accessFrom: string; accessUntil: string }

export function draftOf(user?: UserRow): AccessDraft {
  return {
    category: user?.requesterCategory ?? '',
    accessFrom: user?.accessFrom ?? todayKigali(),
    accessUntil: user?.accessUntil ?? '',
  };
}

/** Complete: a category and a start; short term also needs an end on or after the start. */
export function draftComplete(d: AccessDraft): boolean {
  if (!d.category || !d.accessFrom) return false;
  if (d.category === 'LONG_TERM') return true;
  return !!d.accessUntil && d.accessUntil >= d.accessFrom;
}

export function draftToInput(d: AccessDraft): RequesterAccessInput {
  return {
    category: d.category as RequesterCategory,
    accessFrom: d.accessFrom || undefined,
    accessUntil: d.category === 'SHORT_TERM' ? d.accessUntil : undefined,
  };
}

/** Where a requester's access stands: not started, active (ending soon) or ended. */
export function accessState(user: UserRow): 'NOT_STARTED' | 'ACTIVE' | 'ENDED' | null {
  if (!user.requesterCategory) return null;
  if (!user.roles.includes('REQUESTER') || user.status === 'DISABLED') return 'ENDED';
  if (user.accessUntil && daysUntil(user.accessUntil) < 0) return 'ENDED';
  if (user.accessFrom && daysUntil(user.accessFrom) > 0) return 'NOT_STARTED';
  return 'ACTIVE';
}

/** "3 Dec 2026 – 30 Dec 2026" or "From 3 Dec 2026 (long term)". */
export function AccessPeriod({ user }: { user: UserRow }) {
  const { t, i18n } = useTranslation();
  if (!user.requesterCategory) return null;
  const from = user.accessFrom ? formatDate(user.accessFrom, i18n.language) : null;
  if (user.requesterCategory === 'SHORT_TERM') {
    const until = formatDate(user.accessUntil, i18n.language);
    return <>{from ? t('users.period', { from, until }) : t('users.shortTermUntil', { date: until })}</>;
  }
  return <>{from ? t('users.longTermFrom', { date: from }) : t('users.category.LONG_TERM')}</>;
}

/** The access period as a badge, flagged when it ends soon, has not started or has ended. */
export function RequesterAccessBadge({ user }: { user: UserRow }) {
  const state = accessState(user);
  if (!state) return null;
  const left = user.accessUntil ? daysUntil(user.accessUntil) : null;
  const variant = state === 'ENDED' ? 'destructive' : state === 'NOT_STARTED' ? 'secondary'
    : left !== null && left <= 14 ? 'warning' : 'outline';
  return (
    <span className="mt-1 block text-xs">
      <Badge variant={variant}><AccessPeriod user={user} /></Badge>
    </span>
  );
}

/** Category and period of a requester's access: from a start date, and to an end date for short term. */
export function RequesterAccessFields({ idPrefix, value, onChange, help = true }: {
  idPrefix: string; value: AccessDraft; onChange: (v: AccessDraft) => void; help?: boolean;
}) {
  const { t } = useTranslation();
  const endBeforeStart = value.category === 'SHORT_TERM' && !!value.accessUntil && !!value.accessFrom && value.accessUntil < value.accessFrom;
  return (
    <div className="grid gap-3 rounded-md border p-3 sm:grid-cols-2">
      <Field id={`${idPrefix}-cat`} label={t('users.requesterCategory')} required className="sm:col-span-2">
        <SimpleSelect id={`${idPrefix}-cat`} value={value.category} placeholder={t('common.choose')}
          onChange={(v) => onChange({ ...value, category: v as RequesterCategory })}
          options={(['SHORT_TERM', 'LONG_TERM'] as const).map((c) => ({ value: c, label: t(`users.category.${c}`) }))} />
      </Field>
      <Field id={`${idPrefix}-from`} label={t('users.accessFrom')} hint={t('users.accessFromHint')} required>
        <Input id={`${idPrefix}-from`} type="date" value={value.accessFrom}
          onChange={(e) => onChange({ ...value, accessFrom: e.target.value })} />
      </Field>
      {value.category === 'SHORT_TERM' && (
        <Field id={`${idPrefix}-until`} label={t('users.accessUntil')} hint={t('users.accessUntilHint')} required
          error={endBeforeStart ? t('errors.user.access_until_before_from') : undefined}>
          <Input id={`${idPrefix}-until`} type="date" min={value.accessFrom > todayKigali() ? value.accessFrom : todayKigali()}
            value={value.accessUntil} onChange={(e) => onChange({ ...value, accessUntil: e.target.value })} />
        </Field>
      )}
      {help && <p className="text-xs text-muted-foreground sm:col-span-2">{t('users.requesterHelp')}</p>}
    </div>
  );
}
