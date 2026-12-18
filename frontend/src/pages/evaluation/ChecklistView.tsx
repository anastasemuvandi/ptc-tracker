import * as React from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { evaluation } from '@/api/endpoints';
import type { ChecklistItem, ItemType } from '@/api/types';
import { useSession } from '@/hooks/useSession';
import { useMutate } from '@/hooks/useMutate';
import { QueryState } from '@/components/app/common';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { cn } from '@/lib/utils';
import { formatInstant } from '@/lib/time';

const ANSWERS = ['YES', 'NO', 'NOT_APPLICABLE'] as const;

/**
 * The committee's review checklist of a B, E, F or G file. It is answered in session, while the file is on the agenda
 * of a session in progress; elsewhere it is read-only. {@code inSession}: shown on the agenda item itself.
 */
export function ChecklistView({ fileId, itemType, committeeId, inSession = false }: {
  fileId: string; itemType: ItemType; committeeId: string; inSession?: boolean;
}) {
  const { t, i18n } = useTranslation();
  const q = useQuery({ queryKey: ['checklist', fileId], queryFn: () => evaluation.checklist(fileId) });
  const { actsAsChair } = useSession();
  const officer = actsAsChair(committeeId);
  const canEdit = officer && !!q.data?.editable;
  const agenda = q.data?.agenda;
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t(`checklist.title.${itemType}`, { defaultValue: t('checklist.tab') })}</CardTitle>
        <CardDescription>{t(`checklist.intro.${itemType}`, { defaultValue: '' })}</CardDescription>
      </CardHeader>
      <CardContent className="grid gap-3">
        {q.data && !q.data.editable && (
          <Alert variant="info"><AlertDescription>
            {agenda
              ? <>{t('checklist.planned', { session: agenda.sessionNumber, at: formatInstant(agenda.scheduledAt, i18n.language) })}{' '}
                  <Link className="text-primary underline" to={`/sessions/${agenda.sessionId}`}>{t('checklist.openSession')}</Link></>
              : t('checklist.notOnAgenda')}
          </AlertDescription></Alert>
        )}
        {q.data?.editable && !inSession && agenda && (
          <Alert variant="info"><AlertDescription>
            {t('checklist.inSession', { session: agenda.sessionNumber })}{' '}
            <Link className="text-primary underline" to={`/sessions/${agenda.sessionId}/items/${agenda.agendaItemId}`}>{t('checklist.openAgendaItem')}</Link>
          </AlertDescription></Alert>
        )}
        <QueryState query={q} empty={(d) => d.items.length === 0}>
          {(v) => (
            <div className="grid gap-3">
              <ul className="grid gap-3">
                {v.items.map((it) => <ChecklistRow key={it.code} fileId={fileId} itemType={itemType} item={it} canEdit={canEdit} />)}
              </ul>
              <p className="text-sm text-muted-foreground">{t('checklist.progress', { done: v.summary.answered, total: v.summary.total })}</p>
              {v.summary.findings > 0 && <Alert variant="warning"><AlertDescription>{t('checklist.findings', { count: v.summary.findings })}</AlertDescription></Alert>}
              {v.summary.suggestedOutcome && (
                <Alert variant="info"><AlertDescription>{t('checklist.suggested', { outcome: t(`checklist.outcome.${v.summary.suggestedOutcome}`, { defaultValue: v.summary.suggestedOutcome }) })}</AlertDescription></Alert>
              )}
            </div>
          )}
        </QueryState>
      </CardContent>
    </Card>
  );
}

function ChecklistRow({ fileId, itemType, item, canEdit }: { fileId: string; itemType: string; item: ChecklistItem; canEdit: boolean }) {
  const { t } = useTranslation();
  const [note, setNote] = React.useState(item.note ?? '');
  const save = useMutate((answer: string) => evaluation.answer(fileId, item.code, answer, note || undefined, item.version), { invalidate: [['checklist', fileId]] });
  const label = t(`checklist.items.${item.code}`, { defaultValue: t(item.labelKey, { defaultValue: `${itemType}.${item.code}` }) });
  return (
    <li className={cn('grid gap-2 rounded-md border p-3', item.answer === 'NO' && 'border-destructive')}>
      <p className="font-medium">{label}</p>
      <div className="flex flex-wrap items-center gap-2" role="radiogroup" aria-label={label}>
        {ANSWERS.map((a) => (
          <button key={a} type="button" role="radio" aria-checked={item.answer === a} disabled={!canEdit || save.isPending}
            onClick={() => save.mutate(a)}
            className={cn('min-h-[40px] rounded-md border px-3 text-sm font-medium',
              item.answer === a ? (a === 'NO' ? 'border-destructive bg-destructive text-destructive-foreground' : 'border-primary bg-primary text-primary-foreground') : 'hover:bg-muted')}>
            {t(`checklist.answer.${a}`)}
          </button>
        ))}
        <Input aria-label={t('common.note')} placeholder={t('common.note')} className="max-w-md flex-1" value={note} disabled={!canEdit}
          onChange={(e) => setNote(e.target.value)} onBlur={() => item.answer && note !== (item.note ?? '') && save.mutate(item.answer)} />
      </div>
    </li>
  );
}
