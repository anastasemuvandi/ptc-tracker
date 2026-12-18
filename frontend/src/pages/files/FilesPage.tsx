import { Link, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Plus } from 'lucide-react';
import { files, committees, identity, contracts, requests } from '@/api/endpoints';
import { RequestInbox } from '@/pages/requests/RequestPages';
import { cn } from '@/lib/utils';
import type { ItemType } from '@/api/types';
import { useSession } from '@/hooks/useSession';
import { ItemTypeBadge, PageHeader, QueryState } from '@/components/app/common';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Card, CardContent } from '@/components/ui/card';
import { SimpleSelect } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { formatDate } from '@/lib/time';
import { committeeLabels, fromSummary } from '@/lib/committeeLabel';
import { UrgentBadge } from '@/components/domain/UrgentBadge';

const TYPES: ItemType[] = ['A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I'];
const STAGES = ['RECEIVED', 'SCHEDULED', 'UNDER_REVIEW', 'AWAITING_REQUESTER', 'RECOMMENDATION_ISSUED', 'SUBMITTED_TO_CBM',
  'SENT_TO_REQUESTER', 'CLOSED', 'RETURNED_FOR_CORRECTION'];
const PROC = ['WORKS', 'GOODS', 'CONSULTANCY', 'NON_CONSULTANCY'];

export function FilesPage() {
  const { t, i18n } = useTranslation();
  const { isOfficerAnywhere, actsAsChairAnywhere, hasRole } = useSession();
  const [params, setParams] = useSearchParams();
  // Read-all roles see the requests addressed to the committees in their own tab;
  // officers, who receive them, have a Requests page in the sidebar instead.
  const seesRequests = !isOfficerAnywhere && hasRole('CBM', 'READ_ONLY');
  const view = seesRequests && params.get('view') === 'requests' ? 'requests' : 'files';
  const waiting = useQuery({ queryKey: ['requests', 'inbox', 'SUBMITTED'], queryFn: () => requests.inbox('SUBMITTED'), enabled: seesRequests });
  const f = {
    committeeId: params.get('committeeId') ?? '',
    type: params.get('type') ?? '',
    officerId: params.get('officerId') ?? '',
    stage: params.get('stage') ?? '',
    procurementType: params.get('procurementType') ?? '',
    contractId: params.get('contractId') ?? '',
    overdue: params.get('overdue') === 'true',
  };
  const set = (k: string, v: string | boolean) => {
    const next = new URLSearchParams(params);
    if (v === '' || v === false) next.delete(k);
    else next.set(k, String(v));
    setParams(next, { replace: true });
  };
  const q = useQuery({ queryKey: ['files', f], queryFn: () => files.list({ ...f, overdue: f.overdue || undefined }), enabled: view === 'files' });
  const cs = useQuery({ queryKey: ['committees'], queryFn: committees.list });
  const users = useQuery({ queryKey: ['users'], queryFn: identity.users });
  const cts = useQuery({ queryKey: ['contracts'], queryFn: contracts.list });
  const officers = (users.data ?? []).filter((u) => u.isProcurementOfficer);

  return (
    <div>
      <PageHeader
        title={t('files.title')}
        subtitle={t('files.subtitle')}
        actions={actsAsChairAnywhere && (
          <Button asChild><Link to="/files/new"><Plus className="h-4 w-4" aria-hidden />{t('files.new')}</Link></Button>
        )}
      />
      {seesRequests && (
        <div role="tablist" aria-label={t('files.title')} className="mb-4 inline-flex rounded-md border p-1">
          {(['files', 'requests'] as const).map((v) => (
            <button key={v} type="button" role="tab" aria-selected={view === v}
              className={cn('flex items-center gap-2 rounded px-3 py-1.5 text-sm font-medium', view === v ? 'bg-primary text-primary-foreground' : 'hover:bg-muted')}
              onClick={() => { const next = new URLSearchParams(params); if (v === 'files') next.delete('view'); else next.set('view', v); setParams(next); }}>
              {v === 'files' ? t('files.tabFiles') : t('files.tabRequests')}
              {v === 'requests' && (waiting.data?.length ?? 0) > 0 && (
                <Badge variant={view === v ? 'secondary' : 'warning'}>{waiting.data?.length}</Badge>
              )}
            </button>
          ))}
        </div>
      )}
      {view === 'requests' ? <RequestInbox /> : (<>
      <Card className="mb-4">
        <CardContent className="grid gap-3 pt-4 sm:grid-cols-2 lg:grid-cols-4">
          {/* A member sees only their own committee: no choice to make. */}
          {(cs.data?.length ?? 0) > 1 && (
            <SimpleSelect value={f.committeeId} onChange={(v) => set('committeeId', v)} allowEmpty emptyLabel={t('common.allCommittees')}
              options={committeeLabels((cs.data ?? []).map(fromSummary))} />
          )}
          <SimpleSelect value={f.type} onChange={(v) => set('type', v)} allowEmpty emptyLabel={t('files.allTypes')}
            options={TYPES.map((x) => ({ value: x, label: `${x} — ${t(`itemType.${x}`)}` }))} />
          <SimpleSelect value={f.stage} onChange={(v) => set('stage', v)} allowEmpty emptyLabel={t('files.allStages')}
            options={STAGES.map((s) => ({ value: s, label: t(`stage.${s}`) }))} />
          <SimpleSelect value={f.officerId} onChange={(v) => set('officerId', v)} allowEmpty emptyLabel={t('files.allOfficers')}
            options={officers.map((u) => ({ value: u.id, label: u.fullName }))} />
          <SimpleSelect value={f.procurementType} onChange={(v) => set('procurementType', v)} allowEmpty emptyLabel={t('files.allProcurementTypes')}
            options={PROC.map((p) => ({ value: p, label: t(`procurementType.${p}`) }))} />
          <SimpleSelect value={f.contractId} onChange={(v) => set('contractId', v)} allowEmpty emptyLabel={t('files.allContracts')}
            options={(cts.data ?? []).map((c) => ({ value: c.id, label: c.contractRef }))} />
          <div className="flex items-center gap-2">
            <Checkbox id="overdue" checked={f.overdue} onCheckedChange={(c) => set('overdue', c === true)} />
            <Label htmlFor="overdue">{t('files.overdueOnly')}</Label>
          </div>
        </CardContent>
      </Card>
      <QueryState query={q} empty={(d) => d.length === 0}>
        {(list) => (
          <Card>
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('files.number')}</TableHead>
                  <TableHead>{t('files.type')}</TableHead>
                  <TableHead>{t('files.titleCol')}</TableHead>
                  <TableHead>{t('files.reference')}</TableHead>
                  <TableHead>{t('files.officer')}</TableHead>
                  <TableHead>{t('files.stage')}</TableHead>
                  <TableHead>{t('files.received')}</TableHead>
                  <TableHead>{t('files.target')}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {list.map((r) => (
                  <TableRow key={r.id}>
                    <TableCell className="font-medium"><Link className="text-primary underline" to={`/files/${r.id}`}>{r.fileNumber}</Link></TableCell>
                    <TableCell><ItemTypeBadge type={r.itemType} /></TableCell>
                    <TableCell className="max-w-xs truncate">{r.title}</TableCell>
                    <TableCell>{r.contractRef ?? r.tenderRef ?? '—'}</TableCell>
                    <TableCell>{r.officerName ?? '—'}</TableCell>
                    <TableCell>
                      {t(`stage.${r.stage}`, { defaultValue: r.stage })}
                      {r.stage === 'SCHEDULED' && r.nextSessionAt && (
                        <span className="mt-1 block" title={`${t('sessions.session')} ${r.nextSessionNumber ?? ''}`}>
                          <CountdownChip scheduledAt={r.nextSessionAt} />
                        </span>
                      )}
                    </TableCell>
                    <TableCell>{formatDate(r.dateReceived, i18n.language)}</TableCell>
                    <TableCell>
                      {formatDate(r.targetDate, i18n.language)} {r.overdue && <Badge variant="destructive">{t('files.overdue')}</Badge>} {r.urgent && <UrgentBadge />}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Card>
        )}
      </QueryState>
      </>)}
    </div>
  );
}
