import * as React from 'react';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { sessions } from '@/api/endpoints';
import type { AgendaItem, SessionDetail } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { toast } from '@/components/ui/toast';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Textarea } from '@/components/ui/textarea';
import { DestinationPicker, useDestination } from './AgendaDestination';

/** An item can leave the session until one of its activities is recorded or voting on it starts. */
export function movable(item: AgendaItem) {
  return item.status !== 'DEFERRED' && (!item.decisionStatus || item.decisionStatus === 'DRAFT')
    && item.activities.every((a) => a.status === 'PLANNED');
}

/**
 * Postponing the whole session (planned, or open with nothing recorded yet: it is called off and its agenda moves)
 * or only some of its items, to the next session, a chosen one or a new one.
 */
export function PostponeDialog({ detail, onClose }: { detail: SessionDetail; onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { session } = detail;
  const items = [...detail.agenda].filter((i) => i.status !== 'DEFERRED').sort((a, b) => a.position - b.position);
  const candidates = items.filter(movable);
  const wholeAllowed = items.length > 0 && candidates.length === items.length;
  const [scope, setScope] = React.useState<'SESSION' | 'ITEMS'>(wholeAllowed ? 'SESSION' : 'ITEMS');
  const [chosen, setChosen] = React.useState<string[]>([]);
  const [reason, setReason] = React.useState('');
  const d = useDestination(session, true);
  const name = (i: AgendaItem) => (i.itemType === 'I' ? t(`agenda.adminKind.${i.adminKind}`) : `${i.fileNumber} — ${i.title ?? ''}`);

  const postpone = useMutate((): Promise<{ movedTo: { id: string; sessionNumber: string } | null }> => (scope === 'SESSION'
    ? sessions.postpone(session.id, { ...d.body(), reason: reason.trim() })
    : sessions.moveAgendaItems(session.id, { ...d.body(), itemIds: chosen, reason: reason.trim() || undefined })), {
    invalidate: [['session'], ['sessions']],
    onSuccess: (r) => {
      toast({
        title: scope === 'SESSION' ? t('sessions.postpone.doneSession', { number: r.movedTo?.sessionNumber ?? '' })
          : t('sessions.postpone.doneItems', { count: chosen.length, number: r.movedTo?.sessionNumber ?? '' }),
        tone: 'success',
      });
      onClose();
      if (scope === 'SESSION' && r.movedTo) navigate(`/sessions/${r.movedTo.id}`);
    },
  });
  const ready = d.ready && (scope === 'SESSION' ? !!reason.trim() : chosen.length > 0);

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')} className="max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{t('sessions.postpone.title', { number: session.sessionNumber })}</DialogTitle>
          <DialogDescription>{t('sessions.postpone.help')}</DialogDescription>
        </DialogHeader>
        <div className="grid gap-4">
          <div role="radiogroup" aria-label={t('sessions.postpone.what')} className="grid gap-2">
            <Scope checked={scope === 'SESSION'} disabled={!wholeAllowed} onSelect={() => setScope('SESSION')}
              title={t('sessions.postpone.session')}
              help={wholeAllowed ? t('sessions.postpone.sessionHelp') : t('sessions.postpone.sessionStarted')} />
            <Scope checked={scope === 'ITEMS'} disabled={candidates.length === 0} onSelect={() => setScope('ITEMS')}
              title={t('sessions.postpone.items')} help={t('sessions.postpone.itemsHelp')} />
            {scope === 'ITEMS' && (
              <ul className="ml-6 grid gap-1">
                {items.map((i) => {
                  const ok = movable(i);
                  const id = `pp-${i.id}`;
                  return (
                    <li key={i.id} className={`flex items-start gap-2 text-sm ${ok ? '' : 'opacity-60'}`}>
                      <Checkbox id={id} disabled={!ok} checked={chosen.includes(i.id)} className="mt-0.5"
                        onCheckedChange={(c) => setChosen((x) => (c ? [...x, i.id] : x.filter((y) => y !== i.id)))} />
                      <label htmlFor={id} className="min-w-0">
                        <span className="block">{i.position}. {name(i)}</span>
                        {!ok && <span className="block text-xs text-muted-foreground">{t('sessions.postpone.started')}</span>}
                      </label>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
          <DestinationPicker d={d} idPrefix="pp" rescheduleHelp={t('sessions.postpone.rescheduleHelp')} />
          <Field id="pp-reason" label={scope === 'SESSION' ? t('sessions.postpone.reason') : t('sessions.postpone.reasonOptional')}
            required={scope === 'SESSION'}>
            <Textarea id="pp-reason" value={reason} onChange={(e) => setReason(e.target.value)} />
          </Field>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.close')}</Button>
          <Button disabled={!ready || postpone.isPending} onClick={() => postpone.mutate(undefined)}>
            {scope === 'SESSION' ? t('sessions.postpone.submitSession') : t('sessions.postpone.submitItems', { count: chosen.length })}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function Scope({ checked, disabled, onSelect, title, help }: {
  checked: boolean; disabled?: boolean; onSelect: () => void; title: string; help: string;
}) {
  return (
    <label className={`flex items-start gap-2 rounded-md border p-2 text-sm ${checked ? 'border-primary bg-primary/5' : ''} ${disabled ? 'opacity-60' : 'cursor-pointer'}`}>
      <input type="radio" name="pp-scope" className="mt-1" checked={checked} disabled={disabled} onChange={onSelect} />
      <span>
        <span className="font-medium">{title}</span>
        <span className="block text-xs text-muted-foreground">{help}</span>
      </span>
    </label>
  );
}
