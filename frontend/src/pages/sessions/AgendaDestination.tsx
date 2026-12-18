import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { sessions } from '@/api/endpoints';
import type { SessionRow } from '@/api/types';
import { formatInstant, kigaliLocalToIso } from '@/lib/time';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';

export type Destination = 'NEXT' | 'SESSION' | 'NEW_SESSION';

/** What the server needs to know about where agenda items go. */
export interface DestinationBody {
  agenda: Destination;
  targetSessionId?: string;
  newSession?: { scheduledAt: string; location?: string; kind?: string; shortNoticeReason?: string };
}

type Source = Pick<SessionRow, 'id' | 'committeeId' | 'location' | 'kind'>;

/**
 * Where agenda items go when they leave a session: the committee's next session, a planned or open session the
 * officer chooses, or a new session scheduled on the spot. Shared by cancelling a session and moving one item.
 */
export function useDestination(session: Source, enabled: boolean) {
  const list = useQuery({
    queryKey: ['sessions', session.committeeId], queryFn: () => sessions.list({ committeeId: session.committeeId }),
    enabled,
  });
  const recent = Date.now() - 12 * 3600_000;
  const candidates = (list.data ?? [])
    .filter((s) => s.id !== session.id && (s.status === 'PLANNED' || s.status === 'IN_PROGRESS'))
    .sort((a, b) => a.scheduledAt.localeCompare(b.scheduledAt));
  const next = candidates.find((s) => new Date(s.scheduledAt).getTime() >= recent);
  const [dest, setDest] = React.useState<Destination>('NEXT');
  const [target, setTarget] = React.useState('');
  const [when, setWhen] = React.useState('');
  const [location, setLocation] = React.useState(session.location ?? '');
  const [kind, setKind] = React.useState<string>(session.kind);
  const [shortNoticeReason, setShortNoticeReason] = React.useState('');
  React.useEffect(() => {
    if (list.isSuccess && !next && dest === 'NEXT') setDest(candidates.length > 0 ? 'SESSION' : 'NEW_SESSION');
  }, [list.isSuccess, next, dest, candidates.length]);

  const ready = (dest === 'NEXT' && !!next) || (dest === 'SESSION' && !!target) || (dest === 'NEW_SESSION' && !!when);
  const body = (): DestinationBody => ({
    agenda: dest,
    targetSessionId: dest === 'SESSION' ? target : undefined,
    newSession: dest === 'NEW_SESSION' ? {
      scheduledAt: kigaliLocalToIso(when), location: location.trim() || undefined, kind,
      shortNoticeReason: shortNoticeReason.trim() || undefined,
    } : undefined,
  });
  return {
    list, candidates, next, ready, body,
    state: { dest, setDest, target, setTarget, when, setWhen, location, setLocation, kind, setKind, shortNoticeReason, setShortNoticeReason },
  };
}

export function DestinationPicker({ d, idPrefix, rescheduleHelp }: {
  d: ReturnType<typeof useDestination>; idPrefix: string; rescheduleHelp: string;
}) {
  const { t, i18n } = useTranslation();
  const { list, candidates, next } = d;
  const s = d.state;
  const label = (x: { sessionNumber: string; scheduledAt: string; status: string }) =>
    `${x.sessionNumber} — ${formatInstant(x.scheduledAt, i18n.language)}${x.status === 'IN_PROGRESS' ? ` (${t('sessions.cancelDialog.open')})` : ''}`;
  return (
    <div role="radiogroup" aria-label={t('sessions.cancelDialog.where')} className="grid gap-2">
      <Choice name={idPrefix} checked={s.dest === 'NEXT'} disabled={list.isSuccess && !next} onSelect={() => s.setDest('NEXT')}
        title={t('sessions.cancelDialog.next')}
        help={list.isLoading ? t('common.loading') : next ? label(next) : t('sessions.cancelDialog.noNext')} />
      <Choice name={idPrefix} checked={s.dest === 'SESSION'} disabled={list.isSuccess && candidates.length === 0}
        onSelect={() => s.setDest('SESSION')} title={t('sessions.cancelDialog.choose')} help={t('sessions.cancelDialog.chooseHelp')} />
      {s.dest === 'SESSION' && (
        <Field id={`${idPrefix}-target`} label={t('sessions.cancelDialog.session')} required className="ml-6">
          <SimpleSelect id={`${idPrefix}-target`} value={s.target} onChange={s.setTarget} placeholder={t('common.choose')}
            options={candidates.map((c) => ({ value: c.id, label: label(c) }))} />
        </Field>
      )}
      <Choice name={idPrefix} checked={s.dest === 'NEW_SESSION'} onSelect={() => s.setDest('NEW_SESSION')}
        title={t('sessions.cancelDialog.reschedule')} help={rescheduleHelp} />
      {s.dest === 'NEW_SESSION' && (
        <div className="ml-6 grid gap-3">
          <Field id={`${idPrefix}-when`} label={t('sessions.when')} hint={t('time.kigaliNote')} required>
            <Input id={`${idPrefix}-when`} type="datetime-local" value={s.when} onChange={(e) => s.setWhen(e.target.value)} />
          </Field>
          <Field id={`${idPrefix}-kind`} label={t('sessions.kindLabel')}>
            <SimpleSelect id={`${idPrefix}-kind`} value={s.kind} onChange={s.setKind}
              options={['ORDINARY', 'EXTRAORDINARY'].map((k) => ({ value: k, label: t(`sessions.kind.${k}`) }))} />
          </Field>
          <Field id={`${idPrefix}-location`} label={t('sessions.location')}>
            <Input id={`${idPrefix}-location`} value={s.location} onChange={(e) => s.setLocation(e.target.value)} />
          </Field>
          <Field id={`${idPrefix}-short`} label={t('sessions.shortNoticeReason')} hint={t('sessions.cancelDialog.shortNoticeHint')}>
            <Textarea id={`${idPrefix}-short`} value={s.shortNoticeReason} onChange={(e) => s.setShortNoticeReason(e.target.value)} />
          </Field>
        </div>
      )}
    </div>
  );
}

function Choice({ name, checked, disabled, onSelect, title, help }: {
  name: string; checked: boolean; disabled?: boolean; onSelect: () => void; title: string; help: string;
}) {
  return (
    <label className={`flex items-start gap-2 rounded-md border p-2 text-sm ${checked ? 'border-primary bg-primary/5' : ''} ${disabled ? 'opacity-60' : 'cursor-pointer'}`}>
      <input type="radio" name={name} className="mt-1" checked={checked} disabled={disabled} onChange={onSelect} />
      <span>
        <span className="font-medium">{title}</span>
        <span className="block text-xs text-muted-foreground">{help}</span>
      </span>
    </label>
  );
}
