import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { UserPlus } from 'lucide-react';
import { committees } from '@/api/endpoints';
import type { Appointment, CommitteeDetail, CommitteeRole, CompositionResult } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { QueryState } from '@/components/app/common';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { Checkbox } from '@/components/ui/checkbox';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatDate, todayKigali } from '@/lib/time';
import { CompositionIssues } from './CompositionIssues';

const ROLES: CommitteeRole[] = ['CHAIRPERSON', 'VICE_CHAIRPERSON', 'SECRETARY', 'MEMBER'];

type Pick = { role: CommitteeRole; appointmentRef: string };

/**
 * Everyone who may sit on this committee (not the CBM, no excluded office, no
 * seat on another active committee), to appoint several at once: one common
 * term start, a role and an appointment reference for each.
 */
export function EligibleStaff({ c, from, to }: { c: CommitteeDetail; from: string; to?: string }) {
  const { t, i18n } = useTranslation();
  const candidates = useQuery({ queryKey: ['candidates', c.id], queryFn: () => committees.candidates(c.id) });
  const eligible = React.useMemo(() => (candidates.data ?? []).filter((u) => u.eligible), [candidates.data]);
  const today = todayKigali();
  const [termStart, setTermStart] = React.useState(from > today ? from : today);
  const [picks, setPicks] = React.useState<Record<string, Pick>>({});
  const [check, setCheck] = React.useState<CompositionResult | null>(null);

  // People who stopped being eligible (appointed elsewhere meanwhile) drop out of the selection.
  const chosen = eligible.filter((u) => picks[u.userId]);
  const appointments: Appointment[] = chosen.map((u) => ({ userId: u.userId, termStart, ...picks[u.userId] }));
  const startOutside = !termStart || termStart < from || (!!to && termStart > to);
  const missingRef = appointments.some((a) => !a.appointmentRef?.trim());
  const blocked = check?.issues.some((i) => i.severity === 'ERROR') ?? false;

  // Live composition check of the whole selection; references do not affect it.
  const checkKey = JSON.stringify(appointments.map((a) => [a.userId, a.role]));
  React.useEffect(() => {
    if (appointments.length === 0) {
      setCheck(null);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      committees.checkAppointments(c.id, appointments).then((r) => !cancelled && setCheck(r)).catch(() => !cancelled && setCheck(null));
    }, 250);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [checkKey, c.id]);

  const appoint = useMutate(() => committees.appointMany(c.id, {
    termStart,
    appointments: appointments.map((a) => ({ userId: a.userId, role: a.role, appointmentRef: a.appointmentRef!.trim() })),
  }), {
    invalidate: [['committee', c.id], ['composition', c.id], ['committees'], ['candidates', c.id]],
    onSuccess: () => {
      setPicks({});
      setCheck(null);
    },
    success: t('committee.appointedMany', { count: appointments.length }),
  });

  const toggle = (userId: string, on: boolean) => setPicks((p) => {
    const next = { ...p };
    if (on) next[userId] = p[userId] ?? { role: 'MEMBER', appointmentRef: '' };
    else delete next[userId];
    return next;
  });
  const allOn = eligible.length > 0 && chosen.length === eligible.length;
  const toggleAll = (on: boolean) => setPicks(on
    ? Object.fromEntries(eligible.map((u) => [u.userId, picks[u.userId] ?? { role: 'MEMBER' as CommitteeRole, appointmentRef: '' }]))
    : {});
  const update = (userId: string, patch: Partial<Pick>) => setPicks((p) => ({ ...p, [userId]: { ...p[userId], ...patch } }));

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t('committee.eligibleTitle')}</CardTitle>
        <CardDescription>{t('committee.eligibleHelp')}</CardDescription>
      </CardHeader>
      <CardContent className="grid gap-4">
        <QueryState query={candidates}>
          {() => eligible.length === 0 ? (
            <p className="text-sm text-muted-foreground">{t('committee.noEligible')}</p>
          ) : (
            <>
              <div className="grid gap-3 sm:grid-cols-3 sm:items-start">
                <Field id="el-start" label={t('committee.termStart')} hint={t('committee.commonStart')}
                  error={startOutside
                    ? (to ? t('committee.termStartWithin', { from: formatDate(from, i18n.language), to: formatDate(to, i18n.language) })
                      : t('committee.termStartFrom', { from: formatDate(from, i18n.language) }))
                    : undefined}>
                  <Input id="el-start" type="date" min={from} max={to} value={termStart} onChange={(e) => setTermStart(e.target.value)} />
                </Field>
                <Field id="el-end" label={t('committee.termEnd')} hint={t('committee.termEndPeriod', { committee: c.name })}>
                  <Input id="el-end" readOnly aria-readonly="true" tabIndex={-1} className="cursor-not-allowed bg-muted text-muted-foreground"
                    value={to ? formatDate(to, i18n.language) : '—'} />
                </Field>
                <div className="sm:pt-7">
                  <Button className="w-full" disabled={chosen.length === 0 || missingRef || startOutside || blocked || appoint.isPending}
                    onClick={() => appoint.mutate(undefined)}>
                    <UserPlus className="h-4 w-4" aria-hidden />{t('committee.appointSelected', { count: chosen.length })}
                  </Button>
                </div>
              </div>
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead className="w-10">
                      <Checkbox aria-label={t('committee.selectAll')} checked={allOn ? true : chosen.length > 0 ? 'indeterminate' : false}
                        onCheckedChange={(v) => toggleAll(v === true)} />
                    </TableHead>
                    <TableHead>{t('common.name')}</TableHead>
                    <TableHead>{t('users.jobTitle')}</TableHead>
                    <TableHead>{t('committee.roleLabel')}</TableHead>
                    <TableHead>{t('committee.appointmentRef')} *</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {eligible.map((u) => {
                    const p = picks[u.userId];
                    const refMissing = !!p && !p.appointmentRef.trim();
                    return (
                      <TableRow key={u.userId} data-state={p ? 'selected' : undefined}>
                        <TableCell>
                          <Checkbox aria-label={u.fullName} checked={!!p} onCheckedChange={(v) => toggle(u.userId, v === true)} />
                        </TableCell>
                        <TableCell className="font-medium">
                          {u.fullName} {u.isProcurementOfficer && <Badge variant="secondary">{t('committee.procurementOfficer')}</Badge>}
                        </TableCell>
                        <TableCell className="text-muted-foreground">{u.jobTitle ?? '—'}</TableCell>
                        <TableCell className="min-w-40">
                          {p && <SimpleSelect id={`el-role-${u.userId}`} value={p.role} onChange={(v) => update(u.userId, { role: v as CommitteeRole })}
                            options={ROLES.map((r) => ({ value: r, label: t(`committee.role.${r}`) }))} />}
                        </TableCell>
                        <TableCell className="min-w-48">
                          {p && <Input aria-label={`${t('committee.appointmentRef')} — ${u.fullName}`} aria-invalid={refMissing}
                            className={refMissing ? 'border-destructive' : undefined}
                            value={p.appointmentRef} onChange={(e) => update(u.userId, { appointmentRef: e.target.value })} />}
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
              {missingRef && <p className="text-sm text-destructive">{t('errors.committee.appointment_ref_required')}</p>}
              {check && <CompositionIssues result={check} title={t('composition.liveCheck')} />}
            </>
          )}
        </QueryState>
      </CardContent>
    </Card>
  );
}
