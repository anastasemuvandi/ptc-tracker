import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { dashboards } from '@/api/endpoints';
import { useSession } from '@/hooks/useSession';
import { PageHeader, QueryState } from '@/components/app/common';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { SimpleSelect } from '@/components/ui/select';
import { DataTable, cols } from '@/components/domain/DataTable';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { committeeLabels } from '@/lib/committeeLabel';

type Row = Record<string, unknown>;

/** Request counts shown as tiles and as by-type columns, in the order a request moves. */
const REQUEST_TILES = ['awaiting', 'returned', 'inProgress', 'closed', 'total'];

/** The CBM's only dashboard (also their home page): the institution's committees, sessions, recommendations and contracts. */
export function CbmDashboardPage() {
  const { t } = useTranslation();
  const { me } = useSession();
  const [params, setParams] = useSearchParams();
  const committee = params.get('committee') ?? '';
  const q = useQuery({ queryKey: ['dashboard', 'cbm', committee], queryFn: () => dashboards.cbm(committee || undefined),
    placeholderData: keepPreviousData });
  const options = (q.data?.committeeOptions as { id: string; code: string; name: string; periodStart?: string; periodEnd?: string }[] | undefined) ?? [];
  const chosen = options.find((c) => c.id === committee);
  return (
    <div className="grid gap-4">
      <PageHeader title={t('dashboard.cbmTitle')}
        subtitle={`${t('dashboard.welcome', { name: me?.fullName ?? '' })} · ${me?.institution?.name ?? ''}${chosen ? ` · ${chosen.name}` : ''}`}
        actions={options.length > 1 ? (
          <div className="w-64">
            <label htmlFor="cbm-committee" className="sr-only">{t('dashboard.committeeFilter')}</label>
            <SimpleSelect id="cbm-committee" value={committee} allowEmpty emptyLabel={t('common.allCommittees')}
              onChange={(v) => setParams(v ? { committee: v } : {}, { replace: true })}
              options={committeeLabels(options.map((c) => ({ ...c, start: c.periodStart, end: c.periodEnd })), true)} />
          </div>
        ) : undefined} />
      <QueryState query={q}>
        {(d) => (
          <div className="grid gap-4 lg:grid-cols-2">
            <Card className="lg:col-span-2">
              <CardHeader><CardTitle>{t('dashboard.committees')}</CardTitle></CardHeader>
              <CardContent>
                <DataTable rows={d.committees as Row[]} columns={cols(
                  { key: 'code', link: (r: Row) => `/committees/${String(r.id)}` }, 'name', 'size', 'activeMembers', 'procurementOfficers', 'openFiles', 'overdueFiles',
                  { key: 'compliant', wide: true, render: (r: Row) => r.compliant
                    ? <Badge variant="success">{t('composition.compliant')}</Badge>
                    : <span className="text-sm text-destructive">{((r.complianceIssues as string[]) ?? []).map((c) => t(`errors.${c}`, { defaultValue: c })).join('; ')}</span> },
                )} />
              </CardContent>
            </Card>
            <Card className="lg:col-span-2">
              <CardHeader><CardTitle>{t(chosen ? 'dashboard.upcomingSessionsOne' : 'dashboard.upcomingSessions')}</CardTitle></CardHeader>
              <CardContent><DataTable rows={d.upcomingSessions as Row[]} empty={t('dashboard.noUpcoming')} columns={cols(
                { key: 'sessionNumber', link: (r: Row) => `/sessions/${String(r.id)}` }, 'committeeName', 'kind', 'scheduledAt', 'location', 'agendaCount', 'status',
                { key: 'startsIn', render: (r: Row) => r.status === 'PLANNED' ? <CountdownChip scheduledAt={String(r.scheduledAt)} /> : null })} /></CardContent>
            </Card>
            <Card className="lg:col-span-2">
              <CardHeader><CardTitle>{t('dashboard.pendingRecommendations')}</CardTitle></CardHeader>
              <CardContent><DataTable rows={d.pendingRecommendations as Row[]} columns={cols(
                { key: 'fileNumber', link: (r: Row) => `/n/recommendation/${String(r.decisionId)}` }, 'itemType', 'title', 'committeeName', 'sessionNumber', 'issuedAt', 'daysWaiting')} /></CardContent>
            </Card>
            <Card className="lg:col-span-2">
              <CardHeader><CardTitle>{t('dashboard.requests')}</CardTitle></CardHeader>
              <CardContent className="grid gap-4">
                <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
                  {REQUEST_TILES.map((k) => (
                    <div key={k} className="rounded-md border px-3 py-2">
                      <p className="text-2xl font-semibold">{Number((d.requestCounts as Row | undefined)?.[k] ?? 0)}</p>
                      <p className="text-sm text-muted-foreground">{t(`dashboard.cols.${k}`)}</p>
                    </div>
                  ))}
                </div>
                <div>
                  <h3 className="mb-1 text-sm font-medium">{t('dashboard.requestsByType')}</h3>
                  <DataTable rows={d.requestsByType as Row[]} columns={cols('itemType', ...REQUEST_TILES)} />
                </div>
                <div>
                  <h3 className="mb-1 text-sm font-medium">{t('dashboard.requestsAwaiting')}</h3>
                  <DataTable rows={d.requestsAwaiting as Row[]} columns={cols(
                    { key: 'requestNumber', link: (r: Row) => `/requests/${String(r.id)}` }, 'itemType', 'title', 'requesterName', 'committeeName', 'submittedAt', 'daysWaiting')} />
                </div>
              </CardContent>
            </Card>
            <Card>
              <CardHeader><CardTitle>{t('dashboard.termExpiries')}</CardTitle></CardHeader>
              <CardContent><DataTable rows={d.termExpiries as Row[]} columns={cols({ key: 'fullName', link: (r: Row) => `/n/term/${String(r.membershipId)}` }, 'committeeName', 'role', 'termEnd', 'daysLeft', 'consecutiveTerm')} /></CardContent>
            </Card>
            <Card>
              <CardHeader><CardTitle>{t('dashboard.workloadByCommittee')}</CardTitle></CardHeader>
              <CardContent><DataTable rows={d.workloadByCommittee as Row[]} columns={cols('committeeName', 'itemType', 'openFiles')} /></CardContent>
            </Card>
            <Card>
              <CardHeader><CardTitle>{t('dashboard.nearCeiling')}</CardTitle></CardHeader>
              <CardContent><DataTable rows={d.contractsNearCeiling as Row[]} columns={cols({ key: 'contractRef', link: (r: Row) => `/contracts/${String(r.id)}` }, 'withPendingPct', 'ceilingPct', 'level')} /></CardContent>
            </Card>
          </div>
        )}
      </QueryState>
    </div>
  );
}
