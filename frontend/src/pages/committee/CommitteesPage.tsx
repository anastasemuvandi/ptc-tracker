import * as React from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Plus } from 'lucide-react';
import { committeeNames, committees } from '@/api/endpoints';
import type { CommitteeSummary } from '@/api/types';
import { useSession } from '@/hooks/useSession';
import { useMutate } from '@/hooks/useMutate';
import { useConfig } from '@/lib/config';
import { PageHeader, QueryState } from '@/components/app/common';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { formatDate, nextDay, periodEnd } from '@/lib/time';
import { PeriodLabel } from './PeriodLabel';
import { CommitteeStatusBadge } from './CommitteeStatusBadge';
import { CommitteeCountdown } from './CommitteeCountdown';
import { SimpleSelect } from '@/components/ui/select';
import { Alert, AlertDescription } from '@/components/ui/alert';

export function CommitteesPage() {
  const { t } = useTranslation();
  const { hasRole } = useSession();
  const q = useQuery({ queryKey: ['committees'], queryFn: committees.list });
  const [open, setOpen] = React.useState(false);
  return (
    <div>
      <PageHeader title={t('committee.title')} subtitle={t('committee.subtitle')}
        actions={hasRole('CBM') && <Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden />{t('committee.create')}</Button>} />
      <QueryState query={q} empty={(d) => d.length === 0}>
        {(list) => (
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {sortCommittees(list).map((c) => (
              <Card key={c.id} className={c.status === 'ACTIVE' ? 'hover:border-primary' : 'opacity-80 hover:border-primary'}>
                <Link to={`/committees/${c.id}`} className="block">
                  <CardHeader>
                    <div className="flex items-center justify-between gap-2">
                      <CardTitle>{c.name}</CardTitle>
                      <CommitteeStatusBadge c={c} />
                    </div>
                    <p className="text-sm">{t('committee.period')}: <PeriodLabel period={c.currentPeriod} /></p>
                    <CommitteeCountdown c={c} className="self-start" />
                  </CardHeader>
                  <CardContent className="grid gap-1 text-sm">
                    <p>{t('committee.membersOfSize', { members: c.activeMembers, size: c.size })}</p>
                    <p>{t('committee.quorumRequired', { count: c.quorumRequired })}</p>
                    {c.myRole && <p className="font-medium text-primary">{t('committee.yourRole', { role: t(`committee.role.${c.myRole}`) })}</p>}
                    {c.regulatorAuthRef && <p className="text-muted-foreground">{t('committee.authorisation', { ref: c.regulatorAuthRef })}</p>}
                  </CardContent>
                </Link>
              </Card>
            ))}
          </div>
        )}
      </QueryState>
      <CreateCommitteeDialog open={open} onClose={() => setOpen(false)} />
    </div>
  );
}

/** Active and upcoming committees first (by name, then period), ended ones after. */
function sortCommittees(list: CommitteeSummary[]): CommitteeSummary[] {
  const rank = (c: CommitteeSummary) => (c.status === 'ACTIVE' ? 0 : 1);
  return [...list].sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name)
    || (a.currentPeriod?.startsOn ?? '').localeCompare(b.currentPeriod?.startsOn ?? ''));
}

/**
 * The CBM picks one of the committee names kept in Settings and schedules the start;
 * the end follows from the period length. A name already used by a committee can be
 * used again for the next period, starting after the previous one ends.
 */
function CreateCommitteeDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { t, i18n } = useTranslation();
  const cfg = useConfig();
  const names = useQuery({ queryKey: ['committee-names'], queryFn: committeeNames.list, enabled: open });
  const [nameId, setNameId] = React.useState('');
  const [periodStart, setPeriodStart] = React.useState('');
  const months = Number(cfg.data?.values['committee.periodMonths'] ?? 36);
  const chosen = names.data?.find((n) => n.id === nameId);
  // The next committee of a name starts after the latest one ends.
  const lastEnd = (chosen?.committees ?? []).map((c) => c.endsOn ?? '').sort().pop() || null;
  const earliest = lastEnd ? nextDay(lastEnd) : undefined;
  const tooEarly = !!earliest && !!periodStart && periodStart < earliest;
  const choose = (id: string) => {
    setNameId(id);
    const n = names.data?.find((x) => x.id === id);
    const end = (n?.committees ?? []).map((c) => c.endsOn ?? '').sort().pop();
    setPeriodStart(end ? nextDay(end) : '');
  };
  const create = useMutate(() => committees.create({ nameId, periodStart }),
    { invalidate: [['committees'], ['committee-names']], onSuccess: () => { setNameId(''); setPeriodStart(''); onClose(); }, success: t('committee.created') });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('committee.create')}</DialogTitle>
          <DialogDescription>{t('committee.createHelp', { months })}</DialogDescription>
        </DialogHeader>
        {names.data && names.data.length === 0 ? (
          <Alert variant="warning">
            <AlertDescription>
              {t('committee.noNames')} <Link className="font-medium underline" to="/settings#committee-names" onClick={onClose}>{t('committee.goToNames')}</Link>
            </AlertDescription>
          </Alert>
        ) : (
          <div className="grid gap-3">
            <Field id="cm-name" label={t('common.name')} required
              hint={chosen && lastEnd ? t('committee.nameUsedUntil', { date: formatDate(lastEnd, i18n.language) }) : t('committee.namesFromSettings')}>
              <SimpleSelect id="cm-name" value={nameId} onChange={choose} placeholder={t('common.choose')}
                options={(names.data ?? []).map((n) => ({ value: n.id, label: n.name }))} />
            </Field>
            <Field id="cm-start" label={t('committee.periodStart')} required
              error={tooEarly && earliest ? t('committee.startAfterPrevious', { date: formatDate(earliest, i18n.language) }) : undefined}
              hint={periodStart ? t('committee.periodEndsOn', { date: formatDate(periodEnd(periodStart, months), i18n.language), months }) : t('committee.periodStartHint', { months })}>
              <Input id="cm-start" type="date" min={earliest} value={periodStart} onChange={(e) => setPeriodStart(e.target.value)} />
            </Field>
          </div>
        )}
        <DialogFooter>
          <Button variant="outline" asChild><Link to="/settings#committee-names" onClick={onClose}>{t('committee.manageNames')}</Link></Button>
          <Button disabled={create.isPending || !nameId || !periodStart || tooEarly} onClick={() => create.mutate(undefined)}>{t('committee.create')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
