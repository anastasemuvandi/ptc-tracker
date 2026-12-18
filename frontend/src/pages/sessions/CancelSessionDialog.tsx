import * as React from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { sessions } from '@/api/endpoints';
import type { SessionDetail } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { formatInstant, kigaliLocalToIso } from '@/lib/time';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';

type Destination = 'NEXT' | 'SESSION' | 'NEW_SESSION';

/**
 * Cancelling a planned session: its agenda is never dropped. The officer moves it to the committee's next
 * session, to a session they choose, or to a new session scheduled here.
 */
export function CancelSessionDialog({ detail, open, onClose }: { detail: SessionDetail; open: boolean; onClose: () => void }) {
  const { t, i18n } = useTranslation();
  const navigate = useNavigate();
  const { session, agenda } = detail;
  const hasAgenda = agenda.length > 0;
  const list = useQuery({
    queryKey: ['sessions', session.committeeId], queryFn: () => sessions.list({ committeeId: session.committeeId }),
    enabled: open && hasAgenda,
  });
  // Sessions that can take the agenda: planned or open, of this committee, not this one.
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
  const [reason, setReason] = React.useState('');
  React.useEffect(() => {
    if (list.isSuccess && !next && dest === 'NEXT') setDest(candidates.length > 0 ? 'SESSION' : 'NEW_SESSION');
  }, [list.isSuccess, next, dest, candidates.length]);

  const cancel = useMutate(() => sessions.cancel(session.id, {
    reason: reason.trim() || undefined,
    ...(hasAgenda ? {
      agenda: dest,
      targetSessionId: dest === 'SESSION' ? target : undefined,
      newSession: dest === 'NEW_SESSION' ? {
        scheduledAt: kigaliLocalToIso(when), location: location.trim() || undefined, kind,
        shortNoticeReason: shortNoticeReason.trim() || undefined,
      } : undefined,
    } : {}),
  }), {
    invalidate: [['session', session.id], ['sessions']],
    success: t('sessions.cancelDialog.done'),
    onSuccess: (r) => {
      onClose();
      if (r.movedTo) navigate(`/sessions/${r.movedTo.id}`);
    },
  });

  const label = (s: { sessionNumber: string; scheduledAt: string; status: string }) =>
    `${s.sessionNumber} — ${formatInstant(s.scheduledAt, i18n.language)}${s.status === 'IN_PROGRESS' ? ` (${t('sessions.cancelDialog.open')})` : ''}`;
  const ready = !hasAgenda || (dest === 'NEXT' && !!next) || (dest === 'SESSION' && !!target) || (dest === 'NEW_SESSION' && !!when);

  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('sessions.cancelDialog.title', { number: session.sessionNumber })}</DialogTitle>
          <DialogDescription>
            {hasAgenda ? t('sessions.cancelDialog.help', { count: agenda.length }) : t('sessions.cancelDialog.noAgenda')}
          </DialogDescription>
        </DialogHeader>
        <div className="grid gap-4">
          {hasAgenda && (
            <div role="radiogroup" aria-label={t('sessions.cancelDialog.where')} className="grid gap-2">
              <Choice checked={dest === 'NEXT'} disabled={list.isSuccess && !next} onSelect={() => setDest('NEXT')}
                title={t('sessions.cancelDialog.next')}
                help={list.isLoading ? t('common.loading') : next ? label(next) : t('sessions.cancelDialog.noNext')} />
              <Choice checked={dest === 'SESSION'} disabled={list.isSuccess && candidates.length === 0} onSelect={() => setDest('SESSION')}
                title={t('sessions.cancelDialog.choose')} help={t('sessions.cancelDialog.chooseHelp')} />
              {dest === 'SESSION' && (
                <Field id="cs-target" label={t('sessions.cancelDialog.session')} required className="ml-6">
                  <SimpleSelect id="cs-target" value={target} onChange={setTarget} placeholder={t('common.choose')}
                    options={candidates.map((s) => ({ value: s.id, label: label(s) }))} />
                </Field>
              )}
              <Choice checked={dest === 'NEW_SESSION'} onSelect={() => setDest('NEW_SESSION')}
                title={t('sessions.cancelDialog.reschedule')} help={t('sessions.cancelDialog.rescheduleHelp')} />
              {dest === 'NEW_SESSION' && (
                <div className="ml-6 grid gap-3">
                  <Field id="cs-when" label={t('sessions.when')} hint={t('time.kigaliNote')} required>
                    <Input id="cs-when" type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} />
                  </Field>
                  <Field id="cs-kind" label={t('sessions.kindLabel')}>
                    <SimpleSelect id="cs-kind" value={kind} onChange={setKind}
                      options={['ORDINARY', 'EXTRAORDINARY'].map((k) => ({ value: k, label: t(`sessions.kind.${k}`) }))} />
                  </Field>
                  <Field id="cs-location" label={t('sessions.location')}>
                    <Input id="cs-location" value={location} onChange={(e) => setLocation(e.target.value)} />
                  </Field>
                  <Field id="cs-short" label={t('sessions.shortNoticeReason')} hint={t('sessions.cancelDialog.shortNoticeHint')}>
                    <Textarea id="cs-short" value={shortNoticeReason} onChange={(e) => setShortNoticeReason(e.target.value)} />
                  </Field>
                </div>
              )}
            </div>
          )}
          <Field id="cs-reason" label={t('sessions.cancelDialog.reason')}>
            <Textarea id="cs-reason" value={reason} onChange={(e) => setReason(e.target.value)} />
          </Field>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.close')}</Button>
          <Button variant="destructive" disabled={!ready || cancel.isPending} onClick={() => cancel.mutate(undefined)}>
            {hasAgenda ? t('sessions.cancelDialog.submitMove') : t('sessions.cancel')}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function Choice({ checked, disabled, onSelect, title, help }: {
  checked: boolean; disabled?: boolean; onSelect: () => void; title: string; help: string;
}) {
  return (
    <label className={`flex items-start gap-2 rounded-md border p-2 text-sm ${checked ? 'border-primary bg-primary/5' : ''} ${disabled ? 'opacity-60' : 'cursor-pointer'}`}>
      <input type="radio" name="cs-dest" className="mt-1" checked={checked} disabled={disabled} onChange={onSelect} />
      <span>
        <span className="font-medium">{title}</span>
        <span className="block text-xs text-muted-foreground">{help}</span>
      </span>
    </label>
  );
}
