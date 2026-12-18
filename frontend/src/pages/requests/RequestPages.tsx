import * as React from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Download, FilePlus2, Paperclip, Search, Trash2, Upload, X } from 'lucide-react';
import { committees, contracts, identity, requests } from '@/api/endpoints';
import type { ItemType, RequestDecision, RequestDetail, SignedMinutesRow, RequestDocumentRow, RequestInput, RequestMessageKind, RequestRow } from '@/api/types';
import { useSession } from '@/hooks/useSession';
import { useMutate } from '@/hooks/useMutate';
import { useErrorText } from '@/hooks/useErrorText';
import { configList, useConfig } from '@/lib/config';
import { formatDate, formatInstant, nextDay, todayKigali } from '@/lib/time';
import { ItemTypeBadge, PageHeader, QueryState, StatusBadge } from '@/components/app/common';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { SimpleSelect } from '@/components/ui/select';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { toast } from '@/components/ui/toast';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { REQUEST_STANDINGS, filterRequests } from '@/lib/requestFilter';
import { committeeLabels, fromSummary } from '@/lib/committeeLabel';
import { TargetDateField } from '@/components/domain/TargetDateField';

const EDITABLE = ['DRAFT', 'RETURNED'];
/** What a requester follows once the request is a file: the committee answers the requester, not the CBM. */
const PROGRESS = ['RECEIVED', 'SCHEDULED', 'UNDER_REVIEW', 'RECOMMENDATION_ISSUED', 'SENT_TO_REQUESTER', 'CLOSED'];
/** Stages outside the requester's path, shown at the step they belong to. */
const STEP_OF: Record<string, string> = { AWAITING_REQUESTER: 'UNDER_REVIEW', SUBMITTED_TO_CBM: 'RECOMMENDATION_ISSUED' };
/** One colour per step, shared by the dashboard bars, their legend and the progress card. */
const STEP_COLOR: Record<string, string> = {
  SUBMITTED: 'bg-slate-500',
  RECEIVED: 'bg-sky-600',
  SCHEDULED: 'bg-indigo-500',
  UNDER_REVIEW: 'bg-amber-500',
  RECOMMENDATION_ISSUED: 'bg-violet-600',
  SENT_TO_REQUESTER: 'bg-teal-600',
  CLOSED: 'bg-emerald-600',
};
/** The latest message leaves the requester something to do. */
const REQUESTER_TURN: RequestMessageKind[] = ['CLARIFICATION_NEEDED', 'DOCUMENTS_NEEDED', 'DECISION', 'APPROVED', 'NOT_APPROVED', 'ANSWER'];

function formatSize(bytes: number): string {
  return bytes >= 1024 * 1024 ? `${(bytes / (1024 * 1024)).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function RequestTable({ list, showRequester }: { list: RequestRow[]; showRequester: boolean }) {
  const { t, i18n } = useTranslation();
  return (
    <Card>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>{t('requests.number')}</TableHead>
            <TableHead>{t('requests.titleLabel')}</TableHead>
            {showRequester && <TableHead>{t('requests.requester')}</TableHead>}
            <TableHead>{t('requests.committee')}</TableHead>
            <TableHead>{t('requests.submitted')}</TableHead>
            <TableHead>{t('common.status')}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {list.map((r) => (
            <TableRow key={r.id}>
              <TableCell className="whitespace-nowrap"><Link className="font-medium text-primary underline-offset-4 hover:underline" to={`/requests/${r.id}`}>{r.requestNumber}</Link></TableCell>
              <TableCell><ItemTypeBadge type={r.itemType} /> {r.title}</TableCell>
              {showRequester && <TableCell>{r.requesterName}</TableCell>}
              <TableCell>{r.committeeName ?? '—'}</TableCell>
              <TableCell className="whitespace-nowrap">{r.submittedAt ? formatInstant(r.submittedAt, i18n.language) : '—'}</TableCell>
              <TableCell>
                <StatusBadge ns="requests.status" value={r.status} />
                {r.fileNumber && <span className="ml-2 text-xs text-muted-foreground">{r.fileNumber} · {t(`stage.${r.fileStage}`)}</span>}
                {r.nextSessionAt && r.fileStage !== 'CLOSED' && (
                  <span className="mt-1 flex flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
                    {t('sessions.session')} {r.nextSessionNumber}
                    <CountdownChip scheduledAt={r.nextSessionAt} />
                  </span>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Card>
  );
}

export function MyRequestsPage() {
  const { t } = useTranslation();
  const q = useQuery({ queryKey: ['requests', 'mine'], queryFn: requests.mine });
  return (
    <div>
      <PageHeader title={t('requests.mineTitle')} subtitle={t('requests.mineSubtitle')}
        actions={<Button asChild><Link to="/requests/new"><FilePlus2 className="h-4 w-4" aria-hidden />{t('requests.new')}</Link></Button>} />
      <QueryState query={q} empty={(d) => d.length === 0}>{(list) => <FilteredRequests list={list} />}</QueryState>
    </div>
  );
}

/** Search box, standing and type filters over the requester's own requests (standing and type kept in the URL). */
function FilteredRequests({ list }: { list: RequestRow[] }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const [search, setSearch] = React.useState('');
  const standing = params.get('standing') ?? '';
  const type = params.get('type') ?? '';
  const setParam = (key: string, value: string) => setParams((p) => {
    const next = new URLSearchParams(p);
    if (value) next.set(key, value); else next.delete(key);
    return next;
  }, { replace: true });
  const types = [...new Set(list.map((r) => r.itemType))].sort();
  const shown = filterRequests(list, { search, standing, type });
  const filtered = !!(search.trim() || standing || type);
  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap items-end gap-3">
        <div className="relative min-w-[14rem] flex-1">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
          <Input type="search" className="pl-9" aria-label={t('requests.filter.search')} placeholder={t('requests.filter.search')}
            value={search} onChange={(e) => setSearch(e.target.value)} />
        </div>
        <div className="w-48">
          <label htmlFor="rq-standing" className="sr-only">{t('common.status')}</label>
          <SimpleSelect id="rq-standing" value={standing} onChange={(v) => setParam('standing', v)}
            allowEmpty emptyLabel={t('requests.allStatuses')}
            options={REQUEST_STANDINGS.map((x) => ({ value: x, label: t(`requests.filter.standing.${x}`) }))} />
        </div>
        <div className="w-56">
          <label htmlFor="rq-type" className="sr-only">{t('requests.filter.type')}</label>
          <SimpleSelect id="rq-type" value={type} onChange={(v) => setParam('type', v)}
            allowEmpty emptyLabel={t('requests.filter.allTypes')}
            options={types.map((x) => ({ value: x, label: `${x} · ${t(`itemType.${x}`)}` }))} />
        </div>
        {filtered && (
          <Button variant="ghost" size="sm" onClick={() => { setSearch(''); setParams({}, { replace: true }); }}>
            <X className="h-4 w-4" aria-hidden />{t('requests.filter.clear')}
          </Button>
        )}
      </div>
      {filtered && <p className="text-sm text-muted-foreground" aria-live="polite">{t('requests.filter.count', { shown: shown.length, total: list.length })}</p>}
      {shown.length === 0
        ? <p className="rounded-lg border p-6 text-center text-sm text-muted-foreground">{t('requests.filter.none')}</p>
        : <RequestTable list={shown} showRequester={false} />}
    </div>
  );
}

/** The officers' Requests page: the requests addressed to their committee. */
export function RequestInboxPage() {
  const { t } = useTranslation();
  return (
    <div>
      <PageHeader title={t('requests.inboxTitle')} />
      <RequestInbox />
    </div>
  );
}

/** Requests addressed to the committee: those waiting first, any status on demand. */
export function RequestInbox() {
  const { t } = useTranslation();
  const [status, setStatus] = React.useState('SUBMITTED');
  const q = useQuery({ queryKey: ['requests', 'inbox', status], queryFn: () => requests.inbox(status || undefined) });
  return (
    <div className="grid gap-3">
      <div className="flex flex-wrap items-center gap-3">
        <p className="flex-1 text-sm text-muted-foreground">{t('requests.inboxSubtitle')}</p>
        <div className="w-56">
          <SimpleSelect id="rq-status" value={status} onChange={setStatus} allowEmpty emptyLabel={t('requests.allStatuses')}
            options={['SUBMITTED', 'ACCEPTED', 'RETURNED', 'WITHDRAWN'].map((s) => ({ value: s, label: t(`requests.status.${s}`) }))} />
        </div>
      </div>
      <QueryState query={q} empty={(d) => d.length === 0}>{(list) => <RequestTable list={list} showRequester />}</QueryState>
    </div>
  );
}

function RequestForm({ initial, onSave, saving, submitLabel }: {
  initial: RequestInput; onSave: (v: RequestInput) => void; saving: boolean; submitLabel: string;
}) {
  const { t, i18n } = useTranslation();
  const cfg = useConfig();
  const types = (configList(cfg.data?.values, 'request.types') as ItemType[]);
  const [f, setF] = React.useState<RequestInput>(initial);
  const set = <K extends keyof RequestInput>(k: K, v: RequestInput[K]) => setF((s) => ({ ...s, [k]: v }));
  // Always the current list: a committee created a moment ago must be offered at once.
  const cs = useQuery({ queryKey: ['requests', 'committees'], queryFn: requests.committees, staleTime: 0, refetchOnMount: 'always' });
  const choices = cs.data ?? [];
  const needsContract = f.itemType === 'C' || f.itemType === 'D';
  const cl = useQuery({ queryKey: ['contracts'], queryFn: contracts.list, enabled: needsContract });
  const isExtension = f.itemType === 'D';
  const grounds = useQuery({ queryKey: ['requests', 'extension-grounds'], queryFn: requests.extensionGrounds, enabled: isExtension });
  const currentEnd = (cl.data ?? []).find((c) => c.id === f.contractId)?.currentCompletionDate ?? null;
  // The new date must come after the contract's current completion date, never on it.
  const otherGround = isExtension && f.extensionGround === 'OTHER';
  const dateTooEarly = isExtension && !!currentEnd && !!f.requestedCompletionDate && f.requestedCompletionDate <= currentEnd;
  // With a single tender committee there is nothing to choose.
  React.useEffect(() => {
    if (!f.committeeId && choices.length === 1) setF((s) => ({ ...s, committeeId: choices[0].id }));
  }, [choices, f.committeeId]);
  return (
    <form className="grid gap-4 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); onSave(f); }}>
      <div className="grid gap-2 sm:col-span-2">
        <p id="rq-committee-label" className="text-sm font-medium">
          {t('requests.committee')}<span className="ml-0.5 text-destructive" aria-hidden>*</span>
        </p>
        <p id="rq-committee-hint" className="text-xs text-muted-foreground">{t('requests.committeeHint')}</p>
        {cs.isLoading ? null : choices.length === 0 ? (
          <Alert variant="warning"><AlertDescription>{t('requests.noCommittee')}</AlertDescription></Alert>
        ) : (
          <div className="grid gap-2 sm:grid-cols-2" role="radiogroup" aria-labelledby="rq-committee-label"
            aria-describedby="rq-committee-hint" aria-required>
            {choices.map((c) => {
              const on = f.committeeId === c.id;
              return (
                <label key={c.id} htmlFor={`rq-committee-${c.id}`}
                  className={`flex cursor-pointer items-start gap-3 rounded-md border p-3 text-sm transition-colors hover:bg-muted/50 ${on ? 'border-primary bg-primary/5 ring-1 ring-primary' : ''}`}>
                  <input id={`rq-committee-${c.id}`} type="radio" name="rq-committee" className="mt-1 accent-[hsl(var(--primary))]"
                    checked={on} onChange={() => set('committeeId', c.id)} />
                  <span className="grid gap-0.5">
                    <span className="font-medium">{c.name}</span>
                    {c.chairpersonName && <span className="text-xs text-muted-foreground">{t('requests.chairedBy', { name: c.chairpersonName })}</span>}
                  </span>
                </label>
              );
            })}
          </div>
        )}
      </div>
      <Field id="rq-type" label={t('requests.type')} hint={t(`requests.typeHelp.${f.itemType}`, { defaultValue: '' })} required className="sm:col-span-2">
        <SimpleSelect id="rq-type" value={f.itemType}
          onChange={(v) => setF((s) => ({ ...s, itemType: v as ItemType, contractId: v === 'C' || v === 'D' ? s.contractId : null }))}
          options={(types.length ? types : ['B', 'C', 'D', 'H'] as ItemType[]).map((x) => ({ value: x, label: t(`requests.types.${x}`, { defaultValue: t(`itemType.${x}`) }) }))} />
      </Field>
      {/* An amendment or extension is named after its contract, by the server. */}
      {!needsContract && (
        <Field id="rq-title" label={t('requests.titleLabel')} required className="sm:col-span-2">
          <Input id="rq-title" value={f.title} onChange={(e) => set('title', e.target.value)} />
        </Field>
      )}
      <Field id="rq-desc" label={t('requests.description')} hint={isExtension ? t('requests.extensionDetailsHint') : t('requests.descriptionHint')} required className="sm:col-span-2">
        <Textarea id="rq-desc" rows={5} value={f.description} onChange={(e) => set('description', e.target.value)} />
      </Field>
      {/* Only an amendment or extension names a contract: one of the consultant's financing agency's contracts. */}
      {needsContract && (
      <Field id="rq-contract" label={t('requests.contractRef')} required hint={t('requests.contractRequiredHint')}>
        {cl.isSuccess && cl.data.length === 0 ? (
          <p className="text-sm text-muted-foreground">
            {t('requests.noContractsYet')} <Link to="/contracts" className="text-primary underline">{t('requests.registerContract')}</Link>
          </p>
        ) : (
          <SimpleSelect id="rq-contract" value={f.contractId ?? ''} onChange={(v) => set('contractId', v || null)}
            placeholder={t('common.choose')}
            options={(cl.data ?? []).filter((c) => c.status === 'ACTIVE' || c.id === f.contractId)
              .map((c) => ({ value: c.id, label: `${c.contractRef} — ${c.title}` }))} />
        )}
      </Field>
      )}
      {isExtension && (
        <>
          <Field id="rq-new-date" label={t('extension.requestedDate')} required
            hint={currentEnd ? t('requests.currentCompletion', { date: formatDate(currentEnd, i18n.language) }) : undefined}
            error={dateTooEarly && currentEnd ? t('errors.request.extension_date_not_later', { completionDate: formatDate(currentEnd, i18n.language) }) : undefined}>
            <Input id="rq-new-date" type="date" min={currentEnd ? nextDay(currentEnd) : undefined} value={f.requestedCompletionDate ?? ''}
              onChange={(e) => set('requestedCompletionDate', e.target.value || null)} />
          </Field>
          <Field id="rq-ground" label={t('extension.ground')} required>
            <SimpleSelect id="rq-ground" value={f.extensionGround ?? ''} onChange={(v) => set('extensionGround', v || null)}
              placeholder={t('common.choose')}
              options={(grounds.data ?? []).map((g) => ({ value: g, label: t(`extension.grounds.${g}`, { defaultValue: g }) }))} />
          </Field>
          {otherGround && (
            <Field id="rq-ground-other" label={t('requests.groundOther')} hint={t('requests.groundOtherHint', { max: 200 })} required className="sm:col-span-2">
              <Textarea id="rq-ground-other" rows={2} maxLength={200} value={f.extensionGroundOther ?? ''}
                onChange={(e) => set('extensionGroundOther', e.target.value)} />
            </Field>
          )}
        </>
      )}
      <Field id="rq-tender" label={t('files.tenderRef')}>
        <Input id="rq-tender" value={f.tenderRef ?? ''} onChange={(e) => set('tenderRef', e.target.value)} />
      </Field>
      <div className="sm:col-span-2">
        <Button type="submit" disabled={saving || dateTooEarly || (otherGround && !f.extensionGroundOther?.trim()) || !f.committeeId || (!needsContract && !f.title.trim()) || !f.description.trim()}>{submitLabel}</Button>
      </div>
    </form>
  );
}

export function NewRequestPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const create = useMutate((v: RequestInput) => requests.create(v), {
    invalidate: [['requests']], onSuccess: (r) => navigate(`/requests/${r.id}`), success: t('requests.draftSaved'),
  });
  return (
    <div className="max-w-3xl">
      <PageHeader title={t('requests.new')} subtitle={t('requests.newHelp')} />
      <Alert variant="info" className="mb-4"><AlertDescription>{t('requests.scopeNotice')}</AlertDescription></Alert>
      <Card><CardContent className="pt-5 sm:pt-5">
        <RequestForm initial={{ itemType: 'C', title: '', description: '' }} saving={create.isPending}
          submitLabel={t('requests.saveDraft')} onSave={(v) => create.mutate(v)} />
      </CardContent></Card>
    </div>
  );
}

export function RequestPage() {
  const { id = '' } = useParams();
  const q = useQuery({ queryKey: ['request', id], queryFn: () => requests.get(id) });
  return <QueryState query={q}>{(r) => <RequestView r={r} />}</QueryState>;
}

function RequestView({ r }: { r: RequestDetail }) {
  const { t, i18n } = useTranslation();
  const { me, actsAsChair, secretarial } = useSession();
  // The committee the request is addressed to decides on it: its Chairperson, or their delegate. The Secretary keeps
  // the minutes, and so attaches the signed minutes.
  const decides = (me?.committees ?? []).some((c) => (!r.committeeId || c.committeeId === r.committeeId) && actsAsChair(c.committeeId));
  const records = !!r.committeeId && secretarial(r.committeeId);
  const editable = r.mine && EDITABLE.includes(r.status);
  const inv = [['request', r.id], ['requests']];
  const update = useMutate((v: RequestInput) => requests.update(r.id, { ...v, version: r.version }), { invalidate: inv, success: t('common.saved') });
  const withdraw = useMutate(() => requests.withdraw(r.id), { invalidate: inv, success: t('requests.withdrawn') });
  const [acceptOpen, setAcceptOpen] = React.useState(false);
  const [returnOpen, setReturnOpen] = React.useState(false);
  return (
    <div className="mx-auto grid max-w-3xl gap-4">
      <PageHeader title={<span className="flex flex-wrap items-center gap-2"><ItemTypeBadge type={r.itemType} />{r.requestNumber} — {r.title}</span>}
        subtitle={r.mine ? t(`requests.types.${r.itemType}`, { defaultValue: t(`itemType.${r.itemType}`) })
          : t('requests.fromRequester', { name: r.requesterName, job: r.requesterJobTitle ?? '' })}
        actions={<StatusBadge ns="requests.status" value={r.status} />} />

      {r.status === 'RETURNED' && r.decisionNote && (
        <Alert variant="warning">
          <AlertTitle>{t('requests.returnedBy', { name: r.decidedByName ?? '' })}</AlertTitle>
          <AlertDescription>{r.decisionNote}</AlertDescription>
        </Alert>
      )}

      {r.file && <ProgressCard r={r} />}

      <Card>
        <CardHeader><CardTitle>{t('requests.details')}</CardTitle></CardHeader>
        <CardContent>
          {editable ? (
            <RequestForm initial={{ itemType: r.itemType, title: r.title, description: r.description, contractId: r.contractId, tenderRef: r.tenderRef ?? '', committeeId: r.committeeId ?? undefined,
              requestedCompletionDate: r.requestedCompletionDate, extensionGround: r.extensionGround, extensionGroundOther: r.extensionGroundOther }}
              saving={update.isPending} submitLabel={t('common.save')} onSave={(v) => update.mutate(v)} />
          ) : (
            <dl className="grid gap-3 text-sm sm:grid-cols-2">
              <div className="sm:col-span-2"><dt className="text-muted-foreground">{t('requests.committee')}</dt><dd>{r.committeeName ?? '—'}</dd></div>
              <div className="sm:col-span-2"><dt className="text-muted-foreground">{t('requests.description')}</dt><dd className="whitespace-pre-wrap">{r.description}</dd></div>
              {(r.itemType === 'C' || r.itemType === 'D') && <div><dt className="text-muted-foreground">{t('requests.contractRef')}</dt><dd>{r.contractRef ?? '—'}</dd></div>}
              {r.itemType === 'D' && (
                <>
                  <div><dt className="text-muted-foreground">{t('extension.originalCompletion')}</dt><dd>{formatDate(r.contractCompletionDate, i18n.language)}</dd></div>
                  <div><dt className="text-muted-foreground">{t('extension.requestedDate')}</dt><dd>{formatDate(r.requestedCompletionDate, i18n.language)}</dd></div>
                  <div><dt className="text-muted-foreground">{t('extension.ground')}</dt><dd>{r.extensionGround ? t(`extension.grounds.${r.extensionGround}`, { defaultValue: r.extensionGround }) : '—'}
                    {r.extensionGroundOther && <span className="block whitespace-pre-wrap text-muted-foreground">{r.extensionGroundOther}</span>}</dd></div>
                </>
              )}
              <div><dt className="text-muted-foreground">{t('files.tenderRef')}</dt><dd>{r.tenderRef ?? '—'}</dd></div>
              <div><dt className="text-muted-foreground">{t('requests.submitted')}</dt><dd>{r.submittedAt ? formatInstant(r.submittedAt, i18n.language) : '—'}</dd></div>
              {!r.mine && <div><dt className="text-muted-foreground">{t('requests.requester')}</dt><dd>{r.requesterName} · {r.requesterEmail}</dd></div>}
            </dl>
          )}
        </CardContent>
      </Card>

      {r.exchange && (r.messages.length > 0 || ((decides || records || r.mine) && r.exchange.state !== 'DONE')) && (
        <ExchangeCard r={r} decides={decides && !r.mine} records={records && !r.mine} />
      )}

      <DocumentsCard requestId={r.id} documents={r.documents} editable={editable} />

      {editable && <SubmitCard r={r} />}

      {r.mine && ['DRAFT', 'SUBMITTED', 'RETURNED'].includes(r.status) && (
        <div><Button variant="outline" onClick={() => window.confirm(t('requests.withdrawConfirm')) && withdraw.mutate(undefined)}>{t('requests.withdraw')}</Button></div>
      )}

      {!r.mine && r.status === 'SUBMITTED' && decides && (
        <Card>
          <CardHeader><CardTitle>{t('requests.decide')}</CardTitle><p className="text-sm text-muted-foreground">{t('requests.decideHelp')}</p></CardHeader>
          <CardContent className="flex flex-wrap gap-2">
            <Button onClick={() => setAcceptOpen(true)}>{t('requests.accept')}</Button>
            <Button variant="outline" onClick={() => setReturnOpen(true)}>{t('requests.return')}</Button>
          </CardContent>
        </Card>
      )}
      {!r.mine && r.file && (
        <div><Button variant="outline" asChild><Link to={`/files/${r.file.id}`}>{t('requests.openFile', { file: r.file.fileNumber })}</Link></Button></div>
      )}
      <AcceptDialog r={r} open={acceptOpen} onClose={() => setAcceptOpen(false)} />
      <ReturnDialog r={r} open={returnOpen} onClose={() => setReturnOpen(false)} />
    </div>
  );
}

function ProgressCard({ r }: { r: RequestDetail }) {
  const { t, i18n } = useTranslation();
  const file = r.file!;
  const returned = file.stage === 'RETURNED_FOR_CORRECTION';
  const at = PROGRESS.indexOf(STEP_OF[file.stage] ?? file.stage);
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t('requests.progress')}</CardTitle>
        <p className="text-sm text-muted-foreground">{t('requests.registeredAs', { file: file.fileNumber, committee: file.committeeName })}</p>
      </CardHeader>
      <CardContent className="grid gap-3">
        <ol className="grid gap-2 sm:grid-cols-3">
          {PROGRESS.map((s, i) => (
            <li key={s} className={`flex items-center gap-2 rounded-md border px-3 py-2 text-sm ${i <= at ? 'border-primary bg-primary/5 font-medium' : 'text-muted-foreground'}`}
              aria-current={i === at ? 'step' : undefined}>
              <span className={`h-2.5 w-2.5 shrink-0 rounded-full ${i <= at ? STEP_COLOR[s] : 'bg-muted'}`} aria-hidden />
              {i + 1}. {t(`stage.${s}`)}
            </li>
          ))}
        </ol>
        {returned && <Alert variant="warning"><AlertDescription>{t('stage.RETURNED_FOR_CORRECTION')}</AlertDescription></Alert>}
        {file.stage === 'AWAITING_REQUESTER' && <Alert variant="warning"><AlertDescription>{t('stage.AWAITING_REQUESTER')}</AlertDescription></Alert>}
        {file.nextSession && (
          <div className="flex flex-wrap items-center gap-2">
            <p className="text-sm">{t('requests.nextSession', { session: file.nextSession.sessionNumber, date: formatInstant(file.nextSession.scheduledAt, i18n.language) })}</p>
            {file.stage !== 'CLOSED' && <CountdownChip scheduledAt={file.nextSession.scheduledAt} />}
          </div>
        )}
      </CardContent>
    </Card>
  );
}

function DocumentsCard({ requestId, documents, editable, title }: {
  requestId: string; documents: RequestDocumentRow[]; editable: boolean; title?: string;
}) {
  const { t, i18n } = useTranslation();
  const errorText = useErrorText();
  const inputRef = React.useRef<HTMLInputElement>(null);
  const inv = [['request', requestId]];
  const upload = useMutate((file: File) => requests.upload(requestId, file), { invalidate: inv, success: t('requests.documentAdded') });
  const remove = useMutate((docId: string) => requests.deleteDocument(requestId, docId), { invalidate: inv });
  const download = (d: RequestDocumentRow) =>
    void requests.downloadDocument(requestId, d).catch((e) => toast({ title: errorText(e), tone: 'destructive' }));
  return (
    <Card>
      <CardHeader className="flex-row items-center justify-between space-y-0">
        <CardTitle>{title ?? t('requests.documents')}</CardTitle>
        {editable && (
          <>
            <input ref={inputRef} type="file" className="sr-only" aria-label={t('requests.addDocument')}
              accept=".pdf,.doc,.docx,.xlsx,.jpg,.jpeg,.png"
              onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ''; }} />
            <Button size="sm" disabled={upload.isPending} onClick={() => inputRef.current?.click()}><Upload className="h-4 w-4" aria-hidden />{t('requests.addDocument')}</Button>
          </>
        )}
      </CardHeader>
      <CardContent>
        {editable && <p className="mb-3 text-xs text-muted-foreground">{t('requests.documentsHint')}</p>}
        {documents.length === 0 ? <p className="text-sm text-muted-foreground">{t('requests.noDocuments')}</p> : (
          <ul className="grid gap-2">
            {documents.map((d) => (
              <li key={d.id} className="flex flex-wrap items-center gap-2 rounded-md border p-2 text-sm">
                <Paperclip className="h-4 w-4 text-muted-foreground" aria-hidden />
                <span className="min-w-0 flex-1 truncate">{d.fileName}</span>
                <span className="text-xs text-muted-foreground">{formatSize(d.sizeBytes)} · {formatInstant(d.uploadedAt, i18n.language)}</span>
                <Button size="sm" variant="ghost" aria-label={`${t('requests.download')}: ${d.fileName}`} onClick={() => download(d)}><Download className="h-4 w-4" aria-hidden /></Button>
                {editable && (
                  <Button size="sm" variant="ghost" aria-label={`${t('requests.removeDocument')}: ${d.fileName}`} onClick={() => remove.mutate(d.id)}>
                    <Trash2 className="h-4 w-4" aria-hidden />
                  </Button>
                )}
              </li>
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}

function SubmitCard({ r }: { r: RequestDetail }) {
  const { t } = useTranslation();
  const [declared, setDeclared] = React.useState(false);
  const submit = useMutate(() => requests.submit(r.id), { invalidate: [['request', r.id], ['requests']], success: t('requests.submittedToast') });
  return (
    <Card className="border-primary">
      <CardHeader><CardTitle>{r.status === 'RETURNED' ? t('requests.resubmit') : t('requests.submit')}</CardTitle></CardHeader>
      <CardContent className="grid gap-3">
        {/* The declaration covers attached documents; a ToR review may be sent without any. */}
        {r.documents.length > 0 && (
          <div className="flex items-start gap-2">
            <Checkbox id="rq-declare" checked={declared} onCheckedChange={(v) => setDeclared(v === true)} />
            <Label htmlFor="rq-declare" className="font-normal leading-snug">{t('requests.declaration')}</Label>
          </div>
        )}
        {r.documents.length === 0 && !r.documentsRequired && <p className="text-sm text-muted-foreground">{t('requests.documentsOptional')}</p>}
        <div>
          <Button disabled={(r.documents.length > 0 && !declared) || submit.isPending || (r.documentsRequired && r.documents.length === 0)}
            onClick={() => submit.mutate(undefined)}>
            {r.status === 'RETURNED' ? t('requests.resubmit') : t('requests.submit')}
          </Button>
          {r.documentsRequired && r.documents.length === 0 && <p className="mt-1 text-xs text-muted-foreground">{t('requests.attachFirst')}</p>}
        </div>
      </CardContent>
    </Card>
  );
}

function AcceptDialog({ r, open, onClose }: { r: RequestDetail; open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const cs = useQuery({ queryKey: ['committees'], queryFn: committees.list, enabled: open });
  const users = useQuery({ queryKey: ['users'], queryFn: identity.users, enabled: open });
  const { actsAsChair } = useSession();
  const mine = (cs.data ?? []).filter((c) => c.status === 'ACTIVE' && actsAsChair(c.id)
    && (!r.committeeId || c.id === r.committeeId));
  // The requester chose the committee; only older requests without one let the officer choose.
  const [committeeId, setCommitteeId] = React.useState(r.committeeId ?? '');
  const [officerId, setOfficerId] = React.useState('');
  const [targetDate, setTargetDate] = React.useState('');
  React.useEffect(() => {
    if (!committeeId && mine.length === 1) setCommitteeId(mine[0].id);
  }, [mine, committeeId]);
  const accept = useMutate(() => requests.accept(r.id, {
    committeeId, procurementOfficerId: officerId || undefined, targetDate: targetDate || undefined,
  }), { invalidate: [['request', r.id], ['requests'], ['files']], onSuccess: (res) => { onClose(); navigate(`/files/${res.fileId}`); }, success: t('requests.acceptedToast') });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('requests.accept')}</DialogTitle>
          <DialogDescription>{t('requests.acceptHelp')}</DialogDescription>
        </DialogHeader>
        <div className="grid gap-3">
          {r.committeeId ? (
            <p className="text-sm"><span className="text-muted-foreground">{t('common.committee')}:</span> {r.committeeName}</p>
          ) : (
            <Field id="ac-committee" label={t('common.committee')} required>
              <SimpleSelect id="ac-committee" value={committeeId} onChange={setCommitteeId} placeholder={t('common.choose')}
                options={committeeLabels(mine.map(fromSummary))} />
            </Field>
          )}
          <p className="text-sm"><span className="text-muted-foreground">{t('requests.contractRef')}:</span>{' '}
            {r.contractId ? r.contractRef : r.contractRef ? t('requests.contractGiven', { ref: r.contractRef }) : t('requests.noContract')}</p>
          <Field id="ac-officer" label={t('files.officer')}>
            <SimpleSelect id="ac-officer" value={officerId} onChange={setOfficerId} allowEmpty emptyLabel={t('requests.noOfficer')}
              options={(users.data ?? []).filter((u) => u.isProcurementOfficer).map((u) => ({ value: u.id, label: u.fullName }))} />
          </Field>
          <TargetDateField id="ac-target" itemType={r.itemType} contractId={r.contractId}
            dateReceived={r.submittedAt ? todayKigali(new Date(r.submittedAt)) : undefined}
            value={targetDate} onChange={setTargetDate} hint={t('requests.targetHint')} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.cancel')}</Button>
          <Button disabled={!committeeId || accept.isPending} onClick={() => accept.mutate(undefined)}>{t('requests.accept')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function ReturnDialog({ r, open, onClose }: { r: RequestDetail; open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const [reason, setReason] = React.useState('');
  const ret = useMutate(() => requests.returnToRequester(r.id, reason), {
    invalidate: [['request', r.id], ['requests']], onSuccess: onClose, success: t('requests.returnedToast'),
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('requests.return')}</DialogTitle>
          <DialogDescription>{t('requests.returnHelp')}</DialogDescription>
        </DialogHeader>
        <Field id="rt-reason" label={t('common.reason')} required>
          <Textarea id="rt-reason" value={reason} onChange={(e) => setReason(e.target.value)} />
        </Field>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.cancel')}</Button>
          <Button disabled={!reason.trim() || ret.isPending} onClick={() => ret.mutate(undefined)}>{t('requests.return')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * The exchange between the committee and the requester once the request is a file.
 * Officers ask for a clarification or documents, or send the outcome of the issued
 * recommendation; the requester answers, asks about the outcome, or accepts it.
 */
/** The committee's decision as voted and issued: recommendation, its text and the vote. */
function DecisionSummary({ d, className }: { d: RequestDecision; className?: string }) {
  const { t, i18n } = useTranslation();
  return (
    <div className={`rounded-md border-l-4 border-violet-600 bg-muted/40 p-3 text-sm ${className ?? ''}`}>
      <p className="font-semibold">{t(`recommendation.${d.recommendationCode}`, { defaultValue: d.recommendationCode })}</p>
      <p className="mt-1 whitespace-pre-wrap">{d.recommendationText}</p>
      <p className="mt-2 text-xs text-muted-foreground">
        {t('voting.tally', { for: d.votesFor, against: d.votesAgainst, abstained: d.votesAbstained })}
        {d.sessionNumber && <> · {t('requests.exchange.decidedIn', { session: d.sessionNumber })}</>}
        {d.issuedAt && <> · {t('requests.exchange.issuedOn', { date: formatInstant(d.issuedAt, i18n.language) })}</>}
      </p>
    </div>
  );
}

/** Download link for signed minutes. */
function MinutesLink({ requestId, m, className }: { requestId: string; m: SignedMinutesRow; className?: string }) {
  const { t } = useTranslation();
  const errorText = useErrorText();
  return (
    <p className={`flex flex-wrap items-center gap-2 text-sm ${className ?? ''}`}>
      <Paperclip className="h-4 w-4 text-muted-foreground" aria-hidden />
      <span className="text-muted-foreground">{t('requests.minutes.label')}:</span>
      <button type="button" className="font-medium text-primary underline-offset-2 hover:underline"
        onClick={() => void requests.downloadMinutes(requestId, m).catch((e) => toast({ title: errorText(e), tone: 'destructive' }))}>
        {m.fileName}
      </button>
      <span className="text-xs text-muted-foreground">{formatSize(m.sizeBytes)}</span>
    </p>
  );
}

/**
 * Officers: minutes must go with the decision. They choose: the system generates the minutes of recommendation
 * (for the kinds of item that have a layout, e.g. ToR review), or they upload their own signed copy.
 */
function SignedMinutesStep({ requestId, pending, canGenerate }: {
  requestId: string; pending: SignedMinutesRow | null; canGenerate: boolean;
}) {
  const { t, i18n } = useTranslation();
  const inv = [['request', requestId]];
  const inputRef = React.useRef<HTMLInputElement>(null);
  const [mode, setMode] = React.useState<'GENERATE' | 'UPLOAD'>(canGenerate ? 'GENERATE' : 'UPLOAD');
  const [declared, setDeclared] = React.useState(false);
  const upload = useMutate((file: File) => requests.uploadMinutes(requestId, file),
    { invalidate: inv, success: t('requests.minutes.attached'), onSuccess: () => setDeclared(false) });
  const generate = useMutate(() => requests.generateMinutes(requestId), { invalidate: inv, success: t('requests.minutes.generated') });
  const remove = useMutate((id: string) => requests.deleteMinutes(requestId, id), { invalidate: inv });
  if (pending) {
    const generated = pending.source === 'GENERATED';
    return (
      <div className="grid gap-1 rounded-md border p-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <MinutesLink requestId={requestId} m={pending} />
          <Button size="sm" variant="ghost" disabled={remove.isPending} aria-label={`${t('requests.minutes.remove')}: ${pending.fileName}`}
            onClick={() => remove.mutate(pending.id)}><Trash2 className="h-4 w-4" aria-hidden /></Button>
        </div>
        <p className="text-xs text-muted-foreground">
          {t(generated ? 'requests.minutes.generatedBy' : 'requests.minutes.attachedBy',
            { name: pending.uploadedByName ?? '', date: formatInstant(pending.uploadedAt, i18n.language) })}
        </p>
        {generated && <p className="text-xs text-muted-foreground">{t('requests.minutes.generatedHint')}</p>}
      </div>
    );
  }
  return (
    <div className="grid gap-3 rounded-md border border-dashed border-warning p-3">
      <p className="text-sm font-medium">{t('requests.minutes.required')}</p>
      {canGenerate ? (
        <div role="radiogroup" aria-label={t('requests.minutes.how')} className="grid gap-2 sm:grid-cols-2">
          {(['GENERATE', 'UPLOAD'] as const).map((m) => (
            <label key={m} className={`flex cursor-pointer items-start gap-2 rounded-md border p-2 text-sm ${mode === m ? 'border-primary bg-primary/5' : ''}`}>
              <input type="radio" name="mn-mode" className="mt-1" checked={mode === m} onChange={() => setMode(m)} />
              <span>
                <span className="font-medium">{t(`requests.minutes.mode.${m}`)}</span>
                <span className="block text-xs text-muted-foreground">{t(`requests.minutes.modeHelp.${m}`)}</span>
              </span>
            </label>
          ))}
        </div>
      ) : (
        <p className="text-xs text-muted-foreground">{t('requests.minutes.uploadOnly')}</p>
      )}
      {mode === 'GENERATE' && canGenerate ? (
        <div>
          <Button size="sm" variant="outline" disabled={generate.isPending} onClick={() => generate.mutate(undefined)}>
            <FilePlus2 className="h-4 w-4" aria-hidden />{t('requests.minutes.generate')}
          </Button>
        </div>
      ) : (
        <>
          <p className="text-xs text-muted-foreground">{t('requests.minutes.help')}</p>
          <div className="flex items-start gap-2">
            <Checkbox id="mn-declare" checked={declared} onCheckedChange={(v) => setDeclared(v === true)} />
            <Label htmlFor="mn-declare" className="font-normal leading-snug">{t('requests.minutes.declaration')}</Label>
          </div>
          <input ref={inputRef} type="file" className="sr-only" aria-label={t('requests.minutes.attach')}
            accept=".pdf,.doc,.docx,.jpg,.jpeg,.png"
            onChange={(e) => { const f = e.target.files?.[0]; if (f) upload.mutate(f); e.target.value = ''; }} />
          <div>
            <Button size="sm" variant="outline" disabled={!declared || upload.isPending} onClick={() => inputRef.current?.click()}>
              <Upload className="h-4 w-4" aria-hidden />{t('requests.minutes.attach')}
            </Button>
          </div>
        </>
      )}
    </div>
  );
}

function ExchangeCard({ r, decides, records }: { r: RequestDetail; decides: boolean; records: boolean }) {
  const { t, i18n } = useTranslation();
  const ex = r.exchange!;
  const inv = [['request', r.id], ['requests']];
  const [text, setText] = React.useState('');
  const [declared, setDeclared] = React.useState(false);
  const [kind, setKind] = React.useState<RequestMessageKind>('CLARIFICATION_NEEDED');
  const send = useMutate((v: { kind: RequestMessageKind; message?: string; declarationConfirmed?: boolean }) => requests.send(r.id, v), {
    invalidate: inv, success: t('requests.exchange.sent'), onSuccess: () => { setText(''); setDeclared(false); },
  });
  const added = r.documents.filter((d) => ex.openAskId && d.messageId === ex.openAskId);
  const lastAsk = [...r.messages].reverse().find((m) => m.kind === 'CLARIFICATION_NEEDED' || m.kind === 'DOCUMENTS_NEEDED');
  // Before the decision the committee may only ask; once it is issued, it sends that decision.
  const officerKinds: RequestMessageKind[] = ['CLARIFICATION_NEEDED', 'DOCUMENTS_NEEDED'];
  const needsText = kind === 'CLARIFICATION_NEEDED';
  const decisionReady = (decides || records) && ex.state === 'COMMITTEE' && !!ex.issuedDecision;
  return (
    <Card className={(r.mine && ['REQUESTER_REPLY', 'REQUESTER_DECISION'].includes(ex.state))
      || (decides && ['COMMITTEE', 'OFFICER_ANSWER'].includes(ex.state)) ? 'border-primary' : undefined}>
      <CardHeader>
        <CardTitle>{t('requests.exchange.title')}</CardTitle>
        <p className="text-sm text-muted-foreground">{decisionReady ? t('requests.exchange.decisionReady') : t(`requests.exchange.state.${ex.state}`)}</p>
      </CardHeader>
      <CardContent className="grid gap-4">
        {r.messages.length > 0 && (
          <ol className="grid gap-2">
            {r.messages.map((m) => (
              <li key={m.id} className={`rounded-md border p-3 text-sm ${m.fromRequester ? 'ml-6 bg-muted/40' : 'mr-6'}`}>
                <p className="flex flex-wrap items-center gap-2">
                  <span className="font-medium">{t(`requests.exchange.kind.${m.kind}`)}</span>
                  <span className="text-xs text-muted-foreground">{m.authorName} · {formatInstant(m.createdAt, i18n.language)}</span>
                </p>
                {m.decision && <DecisionSummary d={m.decision} className="mt-2" />}
                {m.minutes && <MinutesLink requestId={r.id} m={m.minutes} className="mt-2" />}
                {m.message && <p className="mt-1 whitespace-pre-wrap">{m.message}</p>}
              </li>
            ))}
          </ol>
        )}

        {/* Requester: answer the committee's ask, with text and/or documents. */}
        {r.mine && ex.state === 'REQUESTER_REPLY' && (
          <div className="grid gap-3">
            <Field id="ex-reply" label={t('requests.exchange.yourAnswer')} required={lastAsk?.kind === 'CLARIFICATION_NEEDED' && added.length === 0}>
              <Textarea id="ex-reply" value={text} onChange={(e) => setText(e.target.value)} />
            </Field>
            <DocumentsCard requestId={r.id} documents={added} editable title={t('requests.exchange.addedDocuments')} />
            {added.length > 0 && (
              <div className="flex items-start gap-2">
                <Checkbox id="ex-declare" checked={declared} onCheckedChange={(v) => setDeclared(v === true)} />
                <Label htmlFor="ex-declare" className="font-normal leading-snug">{t('requests.declaration')}</Label>
              </div>
            )}
            <div>
              <Button disabled={send.isPending || (added.length > 0 && !declared)
                || (lastAsk?.kind === 'DOCUMENTS_NEEDED' && added.length === 0)
                || (lastAsk?.kind === 'CLARIFICATION_NEEDED' && added.length === 0 && !text.trim())}
                onClick={() => send.mutate({ kind: 'REPLY', message: text.trim() || undefined, declarationConfirmed: declared })}>
                {t('requests.exchange.sendReply')}
              </Button>
            </div>
          </div>
        )}

        {/* Requester: accept the outcome, or ask about it first. */}
        {r.mine && ex.state === 'REQUESTER_DECISION' && (
          <div className="grid gap-3">
            <div className="flex flex-wrap gap-2">
              <Button disabled={send.isPending} onClick={() => window.confirm(t('requests.exchange.acceptConfirm')) && send.mutate({ kind: 'ACCEPTED' })}>
                {t('requests.exchange.accept')}
              </Button>
            </div>
            <Field id="ex-question" label={t('requests.exchange.question')} hint={t('requests.exchange.questionHint')}>
              <Textarea id="ex-question" value={text} onChange={(e) => setText(e.target.value)} />
            </Field>
            <div>
              <Button variant="outline" disabled={send.isPending || !text.trim()} onClick={() => send.mutate({ kind: 'QUESTION', message: text.trim() })}>
                {t('requests.exchange.askClarification')}
              </Button>
            </div>
          </div>
        )}

        {/* Officers: once the decision is issued, send it to the requester as it was voted. */}
        {decisionReady && (
          <div className="grid gap-3">
            <DecisionSummary d={ex.issuedDecision!} />
            {records && <SignedMinutesStep requestId={r.id} pending={ex.pendingMinutes} canGenerate={ex.canGenerateMinutes} />}
            {decides ? (
              <>
                <Field id="ex-note" label={t('requests.exchange.coveringNote')} hint={t('requests.exchange.coveringNoteHint')}>
                  <Textarea id="ex-note" value={text} onChange={(e) => setText(e.target.value)} />
                </Field>
                <div>
                  <Button disabled={send.isPending || !ex.pendingMinutes}
                    onClick={() => window.confirm(t('requests.exchange.sendDecisionConfirm')) && send.mutate({ kind: 'DECISION', message: text.trim() || undefined })}>
                    {t('requests.exchange.sendDecision')}
                  </Button>
                </div>
              </>
            ) : <p className="text-sm text-muted-foreground">{t('delegation.chairSends')}</p>}
          </div>
        )}

        {/* Officers, before the decision: ask the requester, without a vote. */}
        {decides && ex.state === 'COMMITTEE' && !ex.issuedDecision && (
          <div className="grid gap-3">
            <p className="text-sm text-muted-foreground">{t('requests.exchange.outcomeAfterVote')}</p>
            <Field id="ex-kind" label={t('requests.exchange.send')}>
              <SimpleSelect id="ex-kind" value={kind} onChange={(v) => setKind(v as RequestMessageKind)}
                options={officerKinds.map((k) => ({ value: k, label: t(`requests.exchange.kind.${k}`) }))} />
            </Field>
            <Field id="ex-message" label={t(`requests.exchange.messageLabel.${kind}`)} required={needsText}>
              <Textarea id="ex-message" value={text} onChange={(e) => setText(e.target.value)} />
            </Field>
            <div>
              <Button disabled={send.isPending || (needsText && !text.trim())}
                onClick={() => send.mutate({ kind, message: text.trim() || undefined })}>
                {t('requests.exchange.sendToRequester')}
              </Button>
            </div>
          </div>
        )}

        {/* Officers: answer the requester's question about the outcome. */}
        {decides && ex.state === 'OFFICER_ANSWER' && (
          <div className="grid gap-3">
            <Field id="ex-answer" label={t('requests.exchange.answer')} required>
              <Textarea id="ex-answer" value={text} onChange={(e) => setText(e.target.value)} />
            </Field>
            <div>
              <Button disabled={send.isPending || !text.trim()} onClick={() => send.mutate({ kind: 'ANSWER', message: text.trim() })}>
                {t('requests.exchange.sendAnswer')}
              </Button>
            </div>
          </div>
        )}
      </CardContent>
    </Card>
  );
}

/** On a file registered from a request: who asked, and the supporting documents. */
export function FileRequestCard({ fileId }: { fileId: string }) {
  const { t, i18n } = useTranslation();
  const errorText = useErrorText();
  const q = useQuery({ queryKey: ['file-request', fileId], queryFn: () => requests.forFile(fileId) });
  const r = q.data;
  if (!r) return null;
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t('requests.fromRequest', { number: r.requestNumber })}</CardTitle>
        <p className="text-sm text-muted-foreground">
          {t('requests.submittedBy', { name: r.requesterName, date: formatInstant(r.submittedAt, i18n.language) })} · <Link className="text-primary underline" to={`/requests/${r.id}`}>{t('requests.openRequest')}</Link>
        </p>
      </CardHeader>
      <CardContent>
        <ul className="grid gap-1 text-sm">
          {r.documents.map((d) => (
            <li key={d.id}>
              <button type="button" className="inline-flex items-center gap-1 text-primary underline-offset-4 hover:underline"
                onClick={() => void requests.downloadDocument(r.id, d).catch((e) => toast({ title: errorText(e), tone: 'destructive' }))}>
                <Paperclip className="h-4 w-4" aria-hidden />{d.fileName}
              </button>
              <span className="ml-2 text-xs text-muted-foreground">{formatSize(d.sizeBytes)}</span>
            </li>
          ))}
        </ul>
        {r.signedMinutes.length > 0 && (
          <div className="mt-4 grid gap-1">
            <p className="text-sm font-medium">{t('requests.minutes.label')}</p>
            <ul className="grid gap-1 text-sm">
              {r.signedMinutes.map((m) => (
                <li key={m.id} className="flex flex-wrap items-center gap-x-2">
                  <button type="button" className="inline-flex items-center gap-1 text-primary underline-offset-4 hover:underline"
                    onClick={() => void requests.downloadFileMinutes(fileId, m).catch((e) => toast({ title: errorText(e), tone: 'destructive' }))}>
                    <Paperclip className="h-4 w-4" aria-hidden />{m.fileName}
                  </button>
                  <span className="text-xs text-muted-foreground">
                    {formatSize(m.sizeBytes)}
                    {m.sessionNumber && <> · {t('requests.minutes.ofSession', { session: m.sessionNumber })}</>}
                    {' · '}{m.sentAt
                      ? t('requests.minutes.sentOn', { date: formatInstant(m.sentAt, i18n.language) })
                      : t('requests.minutes.notSent', { name: m.uploadedByName ?? '' })}
                  </span>
                </li>
              ))}
            </ul>
          </div>
        )}
      </CardContent>
    </Card>
  );
}

/** Where a request stands, from submission to the file's closure. */
const JOURNEY = ['SUBMITTED', 'RECEIVED', 'SCHEDULED', 'UNDER_REVIEW', 'RECOMMENDATION_ISSUED', 'SENT_TO_REQUESTER', 'CLOSED'];

const stepLabel = (t: (k: string) => string, s: string) => (s === 'SUBMITTED' ? t('requests.status.SUBMITTED') : t(`stage.${s}`));

function journeyStep(r: RequestRow): number {
  if (r.status === 'SUBMITTED') return 0;
  if (r.status !== 'ACCEPTED' || !r.fileStage) return -1;
  const i = JOURNEY.indexOf(STEP_OF[r.fileStage] ?? r.fileStage);
  return i < 0 ? JOURNEY.indexOf('UNDER_REVIEW') : i;
}

/** The requester's home: what needs their action and how far each request has gone. */
export function RequesterDashboard() {
  const { t, i18n } = useTranslation();
  const q = useQuery({ queryKey: ['requests', 'mine'], queryFn: requests.mine, refetchInterval: 60_000 });
  return (
    <QueryState query={q}>
      {(list) => {
        const answerDue = (r: RequestRow) => r.status === 'ACCEPTED' && r.fileStage !== 'CLOSED'
          && !!r.lastMessageKind && REQUESTER_TURN.includes(r.lastMessageKind);
        const action = list.filter((r) => r.status === 'DRAFT' || r.status === 'RETURNED' || answerDue(r));
        const withCommittee = list.filter((r) => r.status === 'SUBMITTED');
        const inProgress = list.filter((r) => r.status === 'ACCEPTED' && r.fileStage !== 'CLOSED' && !answerDue(r));
        const closed = list.filter((r) => r.status === 'ACCEPTED' && r.fileStage === 'CLOSED');
        const active = [...action, ...withCommittee, ...inProgress];
        const tiles: [string, number][] = [
          [t('requests.dash.needsAction'), action.length], [t('requests.dash.withCommittee'), withCommittee.length],
          [t('requests.dash.inProgress'), inProgress.length], [t('requests.dash.closed'), closed.length],
        ];
        return (
          <section className="grid min-w-0 grid-cols-1 gap-3" aria-labelledby="my-requests-heading">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 id="my-requests-heading" className="text-lg font-semibold">{t('requests.mineTitle')}</h2>
              <div className="flex gap-2">
                <Button size="sm" variant="outline" asChild><Link to="/requests">{t('requests.dash.all')}</Link></Button>
                <Button size="sm" asChild><Link to="/requests/new"><FilePlus2 className="h-4 w-4" aria-hidden />{t('requests.new')}</Link></Button>
              </div>
            </div>
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              {tiles.map(([label, n]) => (
                <Card key={label}><CardContent className="pt-4"><p className="text-2xl font-semibold">{n}</p><p className="text-sm text-muted-foreground">{label}</p></CardContent></Card>
              ))}
            </div>
            {active.length === 0 && <p className="text-sm text-muted-foreground">{t('requests.dash.none')}</p>}
            {active.some((r) => journeyStep(r) >= 0) && (
              <ul className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground" aria-label={t('requests.dash.legend')}>
                {JOURNEY.map((s) => (
                  <li key={s} className="flex items-center gap-1.5">
                    <span className={`h-2.5 w-2.5 rounded-full ${STEP_COLOR[s]}`} aria-hidden />{stepLabel(t, s)}
                  </li>
                ))}
              </ul>
            )}
            {active.map((r) => {
              const step = journeyStep(r);
              return (
                <Card key={r.id} className={r.status === 'RETURNED' || answerDue(r) ? 'border-2 border-warning' : undefined}>
                  <CardContent className="grid gap-2 pt-4">
                    <div className="flex flex-wrap items-center gap-2">
                      <Link className="font-medium text-primary underline-offset-4 hover:underline" to={`/requests/${r.id}`}>{r.requestNumber}</Link>
                      <span className="min-w-0 flex-1 truncate">{r.title}</span>
                      <StatusBadge ns="requests.status" value={r.status} />
                    </div>
                    {r.status === 'RETURNED' && <p className="text-sm text-warning-foreground">{t('requests.dash.returnedHint')}</p>}
                    {r.status === 'DRAFT' && <p className="text-sm text-muted-foreground">{t('requests.dash.draftHint')}</p>}
                    {answerDue(r) && <p className="text-sm text-warning-foreground">{t(`requests.dash.answerHint.${r.lastMessageKind}`)}</p>}
                    {step >= 0 && (
                      <ol className="flex gap-1" aria-label={t('requests.progress')}>
                        {JOURNEY.map((s, i) => (
                          <li key={s} className={`h-2 flex-1 rounded-full ${i <= step ? STEP_COLOR[s] : 'bg-muted'}`}
                            title={stepLabel(t, s)} aria-current={i === step ? 'step' : undefined}>
                            <span className="sr-only">{stepLabel(t, s)}</span>
                          </li>
                        ))}
                      </ol>
                    )}
                    <p className="text-sm text-muted-foreground">
                      {step >= 0 && (r.status === 'SUBMITTED' ? t('requests.dash.awaitingCommittee') : `${r.fileNumber} · ${t(`stage.${r.fileStage}`)}`)}
                      {r.nextSessionNumber && r.nextSessionAt && ` · ${t('requests.nextSession', { session: r.nextSessionNumber, date: formatInstant(r.nextSessionAt, i18n.language) })}`}
                    </p>
                  </CardContent>
                </Card>
              );
            })}
          </section>
        );
      }}
    </QueryState>
  );
}
