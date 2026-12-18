import { useTranslation } from 'react-i18next';
import { sessions } from '@/api/endpoints';
import type { AgendaItem, SessionRow } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { toast } from '@/components/ui/toast';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { DestinationPicker, useDestination } from './AgendaDestination';

/** Moves one agenda item, with its planned activities and draft decision, to another session of the committee. */
export function MoveAgendaItemDialog({ session, item, onClose }: { session: SessionRow; item: AgendaItem; onClose: () => void }) {
  const { t } = useTranslation();
  const d = useDestination(session, true);
  const name = item.itemType === 'I' ? t(`agenda.adminKind.${item.adminKind}`) : `${item.fileNumber} — ${item.title ?? ''}`;
  const move = useMutate(() => sessions.moveAgendaItem(session.id, item.id, d.body()), {
    invalidate: [['session', session.id], ['session'], ['sessions']],
    onSuccess: (r) => {
      toast({ title: t('sessions.moveItem.done', { number: r.movedTo.sessionNumber }), tone: 'success' });
      onClose();
    },
  });
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('sessions.moveItem.title')}</DialogTitle>
          <DialogDescription>{t('sessions.moveItem.help', { item: name })}</DialogDescription>
        </DialogHeader>
        <DestinationPicker d={d} idPrefix="mi" rescheduleHelp={t('sessions.moveItem.rescheduleHelp')} />
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.close')}</Button>
          <Button disabled={!d.ready || move.isPending} onClick={() => move.mutate(undefined)}>{t('sessions.moveItem.submit')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
