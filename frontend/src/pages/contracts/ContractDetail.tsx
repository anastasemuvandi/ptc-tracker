import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { contracts } from '@/api/endpoints';
import { Countdown, KeyValue, QueryState, StatusBadge } from '@/components/app/common';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { daysUntil, formatDate, formatMoney, formatPct } from '@/lib/time';
import { useConfig } from '@/lib/config';
import type { Contract } from '@/api/types';
import { agencyName, useFinancingAgencies } from '@/pages/contracts/FinancingAgencies';
import { cn } from '@/lib/utils';
import { useSession } from '@/hooks/useSession';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { ContractSettings } from '@/pages/contracts/ContractSettings';

/** Details of one contract: end date and days left, summary, ceiling use and the timeline of changes. */
export function ContractDetail({ id }: { id: string }) {
  const { t, i18n } = useTranslation();
  const q = useQuery({ queryKey: ['contract-timeline', id], queryFn: () => contracts.timeline(id) });
  const { hasRole, me } = useSession();
  // Only the consultant of the contract's financing agency may change it.
  const consultant = hasRole('REQUESTER') && !hasRole('CBM', 'READ_ONLY', 'INSTITUTION_ADMIN') && !me?.committees.length;
  const cfg = useConfig();
  // Warn from the same lead time as the contract completion reminder.
  const warnAt = Number(cfg.data?.values['contract.completionAlertDays'] ?? 30);
  return (
    <QueryState query={q}>
      {(tl) => {
        const c = tl.contract;
        const pct = Number(tl.cumulativePct);
        const ceiling = Number(tl.ceilingPct);
        const width = Math.min(100, ceiling ? (pct / ceiling) * 100 : 0);
        const ps = tl.perfSecurity.state;
        const canEdit = consultant && !!c.financingAgency && c.financingAgency === me?.financingAgency;
        const overview = (
          <div className="grid gap-4">
            {/* The end date is the current completion date, after any approved extension. */}
            {tl.currentCompletionDate && (
              <Card>
                <CardContent className="flex flex-wrap items-center gap-4 pt-5">
                  <div className="grid gap-0.5">
                    <span className="text-sm text-muted-foreground">{t('contracts.endDate')}</span>
                    <span className="text-2xl font-extrabold">{formatDate(tl.currentCompletionDate, i18n.language)}</span>
                    {tl.currentCompletionDate !== c.originalCompletionDate && (
                      <span className="text-xs text-muted-foreground">
                        {t('contracts.extendedFrom', { date: formatDate(c.originalCompletionDate, i18n.language) })}
                      </span>
                    )}
                  </div>
                  <Countdown days={daysUntil(tl.currentCompletionDate)} label={t('contracts.remaining')} warnAt={warnAt} />
                </CardContent>
              </Card>
            )}
            <div className="grid gap-4 xl:grid-cols-3">
              <Card className="xl:col-span-2">
                <CardHeader><CardTitle>{t('contracts.summary')}</CardTitle></CardHeader>
                <CardContent>
                  <KeyValue items={[
                    [t('contracts.financingAgency'), <AgencyValue key="agency" contract={c} />],
                    [t('contracts.supplier'), c.supplierRef],
                    [t('files.tenderRef'), c.tenderRef],
                    [t('contracts.originalValue'), formatMoney(c.originalValue, c.currency, i18n.language)],
                    [t('contracts.cumulativeApproved'), formatMoney(tl.cumulativeApproved, c.currency, i18n.language)],
                    [t('contracts.originalCompletion'), formatDate(c.originalCompletionDate, i18n.language)],
                    [t('contracts.currentCompletion'), formatDate(tl.currentCompletionDate, i18n.language)],
                    [t('contracts.perfSecurityExpiry'), <span key="ps">{formatDate(tl.perfSecurity.expiry, i18n.language)} <Badge variant={ps === 'VALID' ? 'success' : ps === 'NONE' ? 'outline' : ps === 'EXPIRING' ? 'warning' : 'destructive'}>{t(`contracts.perfSecurityState.${ps}`)}</Badge></span>],
                  ]} />
                </CardContent>
              </Card>
              <Card>
                <CardHeader><CardTitle>{t('contracts.ceilingUse')}</CardTitle></CardHeader>
                <CardContent className="grid gap-2">
                  <p className="text-3xl font-extrabold">{formatPct(tl.cumulativePct)}</p>
                  <p className="text-sm text-muted-foreground">{t('contracts.ofCeiling', { ceiling: formatPct(tl.ceilingPct) })}</p>
                  <div className="h-3 w-full overflow-hidden rounded-full bg-muted" role="meter" aria-valuemin={0} aria-valuemax={ceiling} aria-valuenow={pct} aria-label={t('contracts.ceilingUse')}>
                    <div className={cn('h-full', width >= 100 ? 'bg-destructive' : width >= 75 ? 'bg-warning' : 'bg-success')} style={{ width: `${width}%` }} />
                  </div>
                  <p className="text-xs text-muted-foreground">{t('contracts.noConversion', { currency: c.currency })}</p>
                </CardContent>
              </Card>
            </div>
            <Card>
              <CardHeader><CardTitle>{t('contracts.timeline')}</CardTitle></CardHeader>
              <CardContent>
                {tl.events.length === 0 ? <p className="text-sm text-muted-foreground">{t('contracts.noChanges')}</p> : (
                  <Table>
                    <TableHeader>
                      <TableRow>
                        <TableHead>{t('common.date')}</TableHead>
                        <TableHead>{t('contracts.change')}</TableHead>
                        <TableHead>{t('files.number')}</TableHead>
                        <TableHead>{t('common.status')}</TableHead>
                        <TableHead>{t('contracts.value')}</TableHead>
                        <TableHead>{t('contracts.runningCumulative')}</TableHead>
                        <TableHead>{t('contracts.newCompletion')}</TableHead>
                      </TableRow>
                    </TableHeader>
                    <TableBody>
                      {tl.events.map((e) => (
                        <TableRow key={e.fileId}>
                          <TableCell>{formatDate(e.date, i18n.language)}</TableCell>
                          <TableCell>{t(`contracts.eventKind.${e.kind}`)}</TableCell>
                          <TableCell><Link to={`/files/${e.fileId}`} className="text-primary underline">{e.fileNumber}</Link></TableCell>
                          <TableCell><StatusBadge ns="contractChange.status" value={e.status} /></TableCell>
                          <TableCell>{e.value != null ? formatMoney(e.value, c.currency, i18n.language) : '—'}</TableCell>
                          <TableCell>
                            {e.runningCumulative != null ? `${formatMoney(e.runningCumulative, c.currency, i18n.language)} (${formatPct(e.runningPct)})`
                              : e.projectedCumulative != null ? <span className="text-muted-foreground">{t('contracts.projected', { value: formatMoney(e.projectedCumulative, c.currency, i18n.language), pct: formatPct(e.projectedPct) })}</span> : '—'}
                          </TableCell>
                          <TableCell>{formatDate(e.newCompletionDate ?? null, i18n.language)}</TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                )}
              </CardContent>
            </Card>
          </div>
        );
        return (
          <div className="grid gap-4">
            <div>
              <h2 className="text-xl font-bold">{c.contractRef} — {c.title}</h2>
              <p className="text-sm text-muted-foreground">{t('contracts.timelineSubtitle')}</p>
            </div>
            {canEdit ? (
              <Tabs defaultValue="overview">
                <TabsList>
                  <TabsTrigger value="overview">{t('contracts.overview')}</TabsTrigger>
                  <TabsTrigger value="settings">{t('contracts.settings')}</TabsTrigger>
                </TabsList>
                <TabsContent value="overview">{overview}</TabsContent>
                <TabsContent value="settings"><ContractSettings key={`${c.id}-${c.version}`} c={c} /></TabsContent>
              </Tabs>
            ) : overview}
          </div>
        );
      }}
    </QueryState>
  );
}

/** The financing agency: the one of the consultant who registered the contract. */
function AgencyValue({ contract }: { contract: Contract }) {
  const { t } = useTranslation();
  const fa = useFinancingAgencies();
  return contract.financingAgency ? <span>{agencyName(fa.data, contract.financingAgency)}</span>
    : <Badge variant="warning">{t('contracts.noFinancingAgency')}</Badge>;
}
