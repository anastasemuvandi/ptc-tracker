import * as React from 'react';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { sessions } from '@/api/endpoints';
import type { SessionDetail } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Textarea } from '@/components/ui/textarea';
import { DestinationPicker, useDestination } from './AgendaDestination';

/**
 * Cancelling a planned session: its agenda is never dropped. The officer moves it to the committee's next
 * session, to a session they choose, or to a new session scheduled here.
 */
export function CancelSessionDialog({ detail, open, onClose }: { detail: SessionDetail; open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { session, agenda } = detail;
  const hasAgenda = agenda.length > 0;
  const d = useDestination(session, open && hasAgenda);
  const [reason, setReason] = React.useState('');

  const cancel = useMutate(() => sessions.cancel(session.id, {
    reason: reason.trim() || undefined,
    ...(hasAgenda ? d.body() : {}),
  }), {
    invalidate: [['session', session.id], ['sessions']],
    success: t('sessions.cancelDialog.done'),
    onSuccess: (r) => {
      onClose();
      if (r.movedTo) navigate(`/sessions/${r.movedTo.id}`);
    },
  });

  const ready = !hasAgenda || d.ready;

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
          {hasAgenda && <DestinationPicker d={d} idPrefix="cs" rescheduleHelp={t('sessions.cancelDialog.rescheduleHelp')} />}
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
