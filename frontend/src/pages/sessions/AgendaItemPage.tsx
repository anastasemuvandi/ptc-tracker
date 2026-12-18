import * as React from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { useSession } from '@/hooks/useSession';
import { ArrowLeft } from 'lucide-react';
import { sessions, decisions, files, contractChanges } from '@/api/endpoints';
import { newIdempotencyKey } from '@/api/client';
import type { DecisionState, ItemType, SessionDetail } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { useOnline } from '@/hooks/useOnline';
import { ItemTypeBadge, QueryState, StatusBadge } from '@/components/app/common';
import { DeclarationPanel } from '@/components/domain/DeclarationPanel';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { useNow } from '@/hooks/useNow';
import { ChecklistView } from '@/pages/evaluation/ChecklistView';
import { ThresholdBox, VotingPanel } from '@/components/domain/VotingPanel';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { AmountInput } from '@/components/ui/amount-input';
import { Textarea } from '@/components/ui/textarea';
import { SimpleSelect } from '@/components/ui/select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { formatDate, formatInstant, formatMoney } from '@/lib/time';

export function AgendaItemPage() {
  const { id = '', itemId = '' } = useParams();
  const session = useQuery({ queryKey: ['session', id], queryFn: () => sessions.get(id) });
  return <QueryState query={session}>{(s) => <ItemView detail={s} itemId={itemId} />}</QueryState>;
}

function ItemView({ detail, itemId }: { detail: SessionDetail; itemId: string }) {
  const { t } = useTranslation();
  const item = detail.agenda.find((a) => a.id === itemId);
  const qc = useQueryClient();
  // Recommendations are officer acts: the Chairperson's, or their delegate's.
  const { actsAsChair } = useSession();
  const state = useQuery({
    queryKey: ['decision', itemId],
    queryFn: () => decisions.forItem(itemId),
    enabled: !!item,
    refetchInterval: (q) => (q.state.data?.decision?.status === 'VOTING' ? 5_000 : false),
  });
  if (!item) return <Alert variant="destructive"><AlertDescription>{t('errors.not_found')}</AlertDescription></Alert>;
  const isOfficer = actsAsChair(detail.session.committeeId);
  const isChair = isOfficer;
  const refresh = () => {
    void qc.invalidateQueries({ queryKey: ['decision', itemId] });
    void qc.invalidateQueries({ queryKey: ['session', detail.session.id] });
  };

  return (
    <div className="mx-auto grid max-w-3xl gap-4">
      <Link to={`/sessions/${detail.session.id}`} className="flex items-center gap-1 text-sm text-primary">
        <ArrowLeft className="h-4 w-4" aria-hidden />{t('sessions.session')} {detail.session.sessionNumber}
      </Link>
      <div className="flex flex-wrap items-center gap-2">
        <ItemTypeBadge type={item.itemType} long />
        <h1 className="text-xl font-bold">{item.fileNumber}</h1>
      </div>
      <p className="text-muted-foreground">{item.title}</p>
      {item.fileId && <Link to={`/files/${item.fileId}`} className="text-sm text-primary underline">{t('agenda.openFileRecord')}</Link>}

      {/* 1. Conflict of interest before the file is opened */}
      <DeclarationPanel agendaItemId={item.id} />

      {/* 2. The committee's review checklist, answered in session */}
      {item.fileId && ['B', 'E', 'F', 'G'].includes(item.itemType) && (
        <ChecklistView fileId={item.fileId} itemType={item.itemType} committeeId={detail.session.committeeId} inSession />
      )}

      {/* 3. Decision and vote */}
      <QueryState query={state}>
        {(s) => (
          <Card>
            <CardHeader className="flex-row items-center justify-between space-y-0">
              <CardTitle>{t('decision.title')}</CardTitle>
              {s.decision && <StatusBadge ns="decision.status" value={s.decision.status} />}
            </CardHeader>
            <CardContent className="grid gap-4">
              {!s.decision && isOfficer && <DecisionDraftForm itemId={item.id} itemType={item.itemType} fileId={item.fileId ?? null} onSaved={refresh} />}
              {!s.decision && !isOfficer && <p className="text-sm text-muted-foreground">{t('decision.noneYet')}</p>}
              {s.decision && <DecisionBody state={s} isOfficer={isOfficer} isChair={isChair} itemType={item.itemType} quorumMet={detail.quorum.met} onChange={refresh} />}
            </CardContent>
          </Card>
        )}
      </QueryState>
    </div>
  );
}

function DecisionBody({ state, isOfficer, isChair, itemType, quorumMet, onChange }: {
  state: DecisionState; isOfficer: boolean; isChair: boolean; itemType: ItemType; quorumMet: boolean; onChange: () => void;
}) {
  const { t, i18n } = useTranslation();
  const online = useOnline();
  const d = state.decision!;
  const open = useMutate(() => decisions.openVoting(d.id), { onSuccess: onChange });
  const close = useMutate(() => decisions.closeVoting(d.id), { onSuccess: onChange });
  const issueKey = React.useRef(newIdempotencyKey());
  const issue = useMutate(() => decisions.issue(d.id, { idempotencyKey: issueKey.current }), {
    onSuccess: onChange, success: t('decision.issued'),
  });
  const submit = useMutate(() => decisions.submitToCbm(d.id), { onSuccess: onChange, success: t('decision.submittedToCbm') });
  const dissents = state.votes.filter((v) => v.choice !== 'FOR');
  const now = useNow();
  // The vote closes by itself at the end of its period; the button is a fallback once that time has passed.
  const periodOver = !d.votingClosesAt || new Date(d.votingClosesAt).getTime() <= now;
  return (
    <>
      <div className="rounded-md bg-muted p-3">
        <p className="text-xs uppercase text-muted-foreground">{t('decision.recommendation')}</p>
        <p className="font-semibold">{t(`recommendation.${d.recommendationCode}`, { defaultValue: d.recommendationCode })}</p>
        <p className="mt-1 whitespace-pre-wrap text-sm">{d.recommendationText}</p>
        {d.recommendedBidderRef && <p className="mt-1 text-sm">{t('decision.bidderRef')}: <strong>{d.recommendedBidderRef}</strong></p>}
        {d.contractValue && <p className="text-sm">{t('decision.contractValue')}: <strong>{formatMoney(d.contractValue, d.currency, i18n.language)}</strong></p>}
        {typeof d.structuredOutcome?.approvedCompletionDate === 'string' && (
          <p className="text-sm">{t('decision.newCompletionDate')}: <strong>{formatDate(d.structuredOutcome.approvedCompletionDate, i18n.language)}</strong></p>
        )}
      </div>
      <ThresholdBox state={state} />
      {d.status === 'DRAFT' && isOfficer && (
        <>
          {/* The recommendation may be prepared at any time; the vote needs quorum. */}
          {quorumMet
            ? <Alert variant="info"><AlertDescription>{t('decision.openVotingHelp')}</AlertDescription></Alert>
            : <Alert variant="destructive"><AlertDescription>{t('decision.noQuorumToVote')}</AlertDescription></Alert>}
          <Button size="lg" disabled={!online || !quorumMet || open.isPending} onClick={() => open.mutate(undefined)}>{t('decision.openVoting')}</Button>
        </>
      )}
      {d.status === 'VOTING' && d.votingClosesAt && (
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <CountdownChip scheduledAt={d.votingClosesAt} inKey="voting.closesIn" pastKey="voting.closing" />
          <span className="text-muted-foreground">{t('voting.periodHelp')}</span>
        </div>
      )}
      {d.status === 'VOTING' && <VotingPanel state={state} onVoted={onChange} />}
      {d.status === 'VOTING' && isOfficer && periodOver && (
        <Button variant="outline" disabled={!online || close.isPending} onClick={() => window.confirm(t('decision.closeConfirm')) && close.mutate(undefined)}>
          {t('decision.closeVoting')}
        </Button>
      )}
      {d.status === 'ADOPTED' && isChair && (
        <>
          <Alert variant="info"><AlertDescription>{t('decision.issueHelp')}</AlertDescription></Alert>
          <Button size="lg" disabled={!online || issue.isPending} onClick={() => issue.mutate(undefined)}>{t('decision.issue')}</Button>
          {!online && <p className="text-sm text-destructive">{t('errors.offline.blocked')}</p>}
        </>
      )}
      {d.status === 'NOT_ADOPTED' && <Alert variant="destructive"><AlertDescription>{t('decision.notAdoptedHelp')}</AlertDescription></Alert>}
      {d.status === 'ISSUED' && (
        <>
          <Alert variant="success"><AlertDescription>{t('decision.issuedAt', { at: formatInstant(d.issuedAt ?? null, i18n.language) })}</AlertDescription></Alert>
          {/* A file from a request is answered to the requester; other files go to the CBM. */}
          {isOfficer && state.requestId && (
            <Button variant="outline" className="justify-self-start" asChild>
              <Link to={`/requests/${state.requestId}`}>{t('decision.answerRequester')}</Link>
            </Button>
          )}
          {isOfficer && !state.requestId && <Button variant="outline" className="justify-self-start" disabled={submit.isPending} onClick={() => submit.mutate(undefined)}>{t('decision.submitToCbm')}</Button>}
        </>
      )}
      {state.view !== 'FULL' && d.status !== 'VOTING' && state.myVote && (
        <Alert variant="info">
          <AlertDescription>
            {t('voting.recorded', { choice: t(`voting.choice.${state.myVote.choice}`) })}
            {state.myVote.dissentReason && <> · {t('voting.yourDissent')}: “{state.myVote.dissentReason}”</>}
          </AlertDescription>
        </Alert>
      )}
      {itemType && state.votes.length > 0 && (
        <div>
          <h3 className="mb-2 font-semibold">{t('voting.votes')}</h3>
          <ul className="grid gap-1 text-sm">
            {state.votes.map((v) => (
              <li key={v.userId}>
                <strong>{v.fullName}</strong>: {t(`voting.choice.${v.choice}`)}
              </li>
            ))}
          </ul>
        </div>
      )}
      {dissents.length > 0 && (
        <div className="rounded-md border-2 border-warning p-3">
          <h3 className="mb-2 font-semibold">{t('voting.dissentsRecorded')}</h3>
          <ul className="grid gap-2 text-sm">
            {dissents.map((v) => (
              <li key={v.userId}><strong>{v.fullName}</strong> ({t(`voting.choice.${v.choice}`)}){v.dissentReason && <>: “{v.dissentReason}”</>}</li>
            ))}
          </ul>
        </div>
      )}
    </>
  );
}

function DecisionDraftForm({ itemId, itemType, fileId, onSaved }: { itemId: string; itemType: ItemType; fileId: string | null; onSaved: () => void }) {
  const { t, i18n } = useTranslation();
  const wf = useQuery({ queryKey: ['workflow', itemType], queryFn: () => files.workflow(itemType) });
  // An extension the committee grants ends on a date it sets, never beyond the one requested.
  const ext = useQuery({ queryKey: ['extension', fileId], queryFn: () => contractChanges.extension(fileId!), enabled: itemType === 'D' && !!fileId });
  const asked = ext.data?.request;
  // Accepting sets the new completion date: the requested one unless the committee chooses an earlier one.
  const [newEnd, setNewEnd] = React.useState('');
  React.useEffect(() => { if (asked?.requestedCompletionDate) setNewEnd((v) => v || asked.requestedCompletionDate!); }, [asked?.requestedCompletionDate]);
  const [code, setCode] = React.useState('');
  const [text, setText] = React.useState('');
  const [bidder, setBidder] = React.useState('');
  const [value, setValue] = React.useState('');
  const [currency, setCurrency] = React.useState('RWF');
  const accepting = itemType === 'D' && code === 'GRANT_EXTENSION';
  const save = useMutate(() => decisions.draft(itemId, {
    recommendationCode: code,
    recommendationText: text,
    recommendedBidderRef: bidder || undefined,
    contractValue: value || undefined,
    currency: value ? currency : undefined,
    structuredOutcome: accepting && newEnd ? { approvedCompletionDate: newEnd } : undefined,
  }), { onSuccess: onSaved, success: t('decision.draftSaved') });
  const dayAfter = (iso?: string | null) => {
    if (!iso) return undefined;
    const d = new Date(`${iso}T00:00:00Z`);
    d.setUTCDate(d.getUTCDate() + 1);
    return d.toISOString().slice(0, 10);
  };

  return (
    <form className="grid gap-3" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined); }}>
      <Field id="rec-code" label={t('decision.recommendation')} required>
        <SimpleSelect id="rec-code" value={code} onChange={setCode} placeholder={t('common.choose')}
          options={(wf.data?.recommendationCodes ?? []).map((c) => ({ value: c, label: t(`recommendation.${c}`, { defaultValue: c }) }))} />
      </Field>
      <Field id="rec-text" label={itemType === 'D' ? t('decision.comment') : t('decision.grounds')}
        hint={itemType === 'D' ? t('decision.extensionCommentHint') : t('decision.groundsHint')} required>
        <Textarea id="rec-text" rows={5} value={text} onChange={(e) => setText(e.target.value)} required />
      </Field>
      {itemType === 'A' && (
        <div className="grid gap-3 sm:grid-cols-3">
          <Field id="bidder" label={t('decision.bidderRef')}><Input id="bidder" value={bidder} onChange={(e) => setBidder(e.target.value)} /></Field>
          <Field id="value" label={t('decision.contractValue')}><AmountInput id="value" value={value} onChange={setValue} /></Field>
          <Field id="currency" label={t('common.currency')}><Input id="currency" maxLength={3} value={currency} onChange={(e) => setCurrency(e.target.value.toUpperCase())} /></Field>
        </div>
      )}
      {itemType === 'D' && ext.isSuccess && !asked && (
        <Alert variant="warning"><AlertDescription>{t('errors.decision.extension_not_recorded')}</AlertDescription></Alert>
      )}
      {accepting && asked && (
        <Field id="new-end" label={t('decision.newCompletionDate')} required
          hint={t('decision.newCompletionHint', { from: formatDate(asked.completionDateBefore, i18n.language), to: formatDate(asked.requestedCompletionDate, i18n.language) })}>
          <Input id="new-end" type="date" value={newEnd} min={dayAfter(asked.completionDateBefore)} max={asked.requestedCompletionDate ?? undefined}
            onChange={(e) => setNewEnd(e.target.value)} required />
        </Field>
      )}
      {(itemType === 'C' || itemType === 'D') && <Alert variant="info"><AlertDescription>{t('decision.structuredFromFile')}</AlertDescription></Alert>}
      <Button type="submit" disabled={!code || !text.trim() || save.isPending || (accepting && !newEnd)}>{t('decision.saveDraft')}</Button>
    </form>
  );
}
