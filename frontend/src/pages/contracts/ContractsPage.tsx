import * as React from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Plus } from 'lucide-react';
import { contracts } from '@/api/endpoints';
import type { Contract, ProcurementType } from '@/api/types';
import { useSession } from '@/hooks/useSession';
import { useMutate } from '@/hooks/useMutate';
import { PageHeader, QueryState } from '@/components/app/common';
import { Card, CardContent } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { cn } from '@/lib/utils';
import { ContractDetail } from '@/pages/contracts/ContractDetail';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { daysUntil, formatDate } from '@/lib/time';
import { configList, useConfig } from '@/lib/config';

export function ContractsPage() {
  const { t, i18n } = useTranslation();
  const { hasRole } = useSession();
  const { id: selected } = useParams();
  const q = useQuery({ queryKey: ['contracts'], queryFn: contracts.list });
  const [open, setOpen] = React.useState(false);
  const [search, setSearch] = React.useState('');
  const cfg = useConfig();
  // Amber from the same lead time as the contract completion reminder.
  const warnAt = Number(cfg.data?.values['contract.completionAlertDays'] ?? 30);
  const needle = search.trim().toLowerCase();
  const shown = (q.data ?? []).filter((c) => !needle
    || [c.contractRef, c.title, c.supplierRef ?? '', c.financingAgency ?? ''].some((v) => v.toLowerCase().includes(needle)));
  // Grouped by financing agency, in the configured order; agencies no longer configured follow, then contracts without one.
  const agencies = configList(cfg.data?.values, 'contract.financingAgencies');
  const keys = [...agencies, ...[...new Set(shown.map((c) => c.financingAgency ?? ''))].filter((a) => a && !agencies.includes(a)).sort(), ''];
  const groups = keys.map((a) => ({ agency: a, list: shown.filter((c) => (c.financingAgency ?? '') === a) })).filter((g) => g.list.length > 0);
  return (
    <div>
      <PageHeader title={t('contracts.title')} subtitle={t('contracts.subtitle')}
        actions={hasRole('CBM') && <Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden />{t('contracts.new')}</Button>} />
      {/* Side by side once a contract is chosen; the list alone fills the page until then. */}
      <div className={cn('grid gap-4', selected && 'lg:grid-cols-[minmax(0,22rem)_minmax(0,1fr)]')}>
        {/* The list; on small screens it gives way to the selected contract. */}
        <Card className={cn('self-start', selected && 'hidden lg:block')}>
          <CardContent className="grid gap-3 pt-5">
            <Input aria-label={t('contracts.search')} placeholder={t('contracts.search')} value={search} onChange={(e) => setSearch(e.target.value)} />
            <QueryState query={q} empty={(d) => d.length === 0}>
              {() => shown.length === 0 ? <p className="text-sm text-muted-foreground">{t('common.empty')}</p> : (
                <div className="grid gap-4">
                {groups.map((g) => (
                <section key={g.agency || 'none'} aria-labelledby={`agency-${g.agency || 'none'}`} className="grid gap-1">
                <h3 id={`agency-${g.agency || 'none'}`} className="flex items-center gap-2 text-sm font-semibold">
                  {g.agency ? agencyLabel(t, g.agency) : t('contracts.noFinancingAgency')}
                  <Badge variant="secondary">{g.list.length}</Badge>
                </h3>
                <ul className="grid gap-1">
                  {g.list.map((c) => {
                    const days = daysUntil(c.currentCompletionDate);
                    return (
                      <li key={c.id}>
                        <Link to={`/contracts/${c.id}`} aria-current={c.id === selected ? 'page' : undefined}
                          className={cn('grid gap-0.5 rounded-md border p-2 text-sm hover:bg-muted',
                            c.id === selected && 'border-primary bg-primary/5')}>
                          <span className="flex items-center gap-2">
                            <span className="font-medium">{c.contractRef}</span>
                            <span className="ml-auto text-xs text-muted-foreground">{t(`contracts.status.${c.status}`, { defaultValue: c.status })}</span>
                          </span>
                          <span className="truncate">{c.title}</span>
                          <span className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                            {c.supplierRef && <span>{c.supplierRef}</span>}
                            <span>{t('contracts.endsOn', { date: formatDate(c.currentCompletionDate, i18n.language) })}</span>
                            <Badge variant={days < 0 ? 'destructive' : days <= warnAt ? 'warning' : 'secondary'}>
                              {days < 0 ? t('time.daysOverdue', { count: -days }) : t('time.daysLeft', { count: days })}
                            </Badge>
                          </span>
                        </Link>
                      </li>
                    );
                  })}
                </ul>
                </section>
                ))}
                </div>
              )}
            </QueryState>
          </CardContent>
        </Card>
        {selected && (
          <div className="grid min-w-0 gap-3 self-start">
            <Link to="/contracts" className="flex items-center gap-1 text-sm text-primary lg:hidden">
              <ArrowLeft className="h-4 w-4" aria-hidden />{t('contracts.backToList')}
            </Link>
            <ContractDetail id={selected} />
          </div>
        )}
      </div>
      <ContractDialog open={open} onClose={() => setOpen(false)} />
    </div>
  );
}

const PROC: ProcurementType[] = ['WORKS', 'GOODS', 'CONSULTANCY', 'NON_CONSULTANCY'];

/** The agency's name where one is known (e.g. KfW), otherwise its code. */
export function agencyLabel(t: (k: string, o?: Record<string, unknown>) => string, code: string): string {
  return t(`contracts.agency.${code}`, { defaultValue: code });
}

function ContractDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const { me } = useSession();
  const [c, setC] = React.useState<Partial<Contract>>({ procurementType: 'WORKS', currency: me?.institution?.defaultCurrency ?? 'RWF', isFramework: false });
  const cfg = useConfig();
  const agencies = configList(cfg.data?.values, 'contract.financingAgencies');
  const set = <K extends keyof Contract>(k: K, v: Contract[K] | undefined) => setC((s) => ({ ...s, [k]: v }));
  const save = useMutate(() => contracts.create(c), { invalidate: [['contracts']], onSuccess: onClose, success: t('common.saved') });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-2xl" closeLabel={t('common.close')}>
        <DialogHeader><DialogTitle>{t('contracts.new')}</DialogTitle></DialogHeader>
        <p className="text-sm text-muted-foreground">{t('contracts.referenceOnly')}</p>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id="c-ref" label={t('contracts.ref')} required><Input id="c-ref" value={c.contractRef ?? ''} onChange={(e) => set('contractRef', e.target.value)} /></Field>
          <Field id="c-tender" label={t('files.tenderRef')}><Input id="c-tender" value={c.tenderRef ?? ''} onChange={(e) => set('tenderRef', e.target.value)} /></Field>
          <Field id="c-title" label={t('files.titleCol')} className="sm:col-span-2" required><Input id="c-title" value={c.title ?? ''} onChange={(e) => set('title', e.target.value)} /></Field>
          <Field id="c-supplier" label={t('contracts.supplier')}><Input id="c-supplier" value={c.supplierRef ?? ''} onChange={(e) => set('supplierRef', e.target.value)} /></Field>
          <Field id="c-ptype" label={t('files.procurementType')}>
            <SimpleSelect id="c-ptype" value={c.procurementType ?? 'WORKS'} onChange={(v) => set('procurementType', v as ProcurementType)}
              options={PROC.map((p) => ({ value: p, label: t(`procurementType.${p}`) }))} />
          </Field>
          <Field id="c-agency" label={t('contracts.financingAgency')} required>
            <SimpleSelect id="c-agency" value={c.financingAgency ?? ''} onChange={(v) => set('financingAgency', v || null)} placeholder={t('common.choose')}
              options={agencies.map((a) => ({ value: a, label: agencyLabel(t, a) }))} />
          </Field>
          <Field id="c-value" label={t('contracts.originalValue')} required>
            <Input id="c-value" inputMode="decimal" value={String(c.originalValue ?? '')} onChange={(e) => set('originalValue', e.target.value)} />
          </Field>
          <Field id="c-cur" label={t('common.currency')} hint={t('contracts.currencyHint')} required>
            <Input id="c-cur" maxLength={3} value={c.currency ?? ''} onChange={(e) => set('currency', e.target.value.toUpperCase())} />
          </Field>
          <Field id="c-signed" label={t('contracts.signed')}><Input id="c-signed" type="date" value={c.signedDate ?? ''} onChange={(e) => set('signedDate', e.target.value || null)} /></Field>
          <Field id="c-comp" label={t('contracts.originalCompletion')} required>
            <Input id="c-comp" type="date" value={c.originalCompletionDate ?? ''} onChange={(e) => set('originalCompletionDate', e.target.value)} />
          </Field>
          <Field id="c-ps-ref" label={t('contracts.perfSecurityRef')}><Input id="c-ps-ref" value={c.perfSecurityRef ?? ''} onChange={(e) => set('perfSecurityRef', e.target.value)} /></Field>
          <Field id="c-ps-amt" label={t('contracts.perfSecurityAmount')}><Input id="c-ps-amt" inputMode="decimal" value={String(c.perfSecurityAmount ?? '')} onChange={(e) => set('perfSecurityAmount', e.target.value || null)} /></Field>
          <Field id="c-ps-cur" label={t('contracts.perfSecurityCurrency')}><Input id="c-ps-cur" maxLength={3} value={c.perfSecurityCurrency ?? ''} onChange={(e) => set('perfSecurityCurrency', e.target.value.toUpperCase() || null)} /></Field>
          <Field id="c-ps-exp" label={t('contracts.perfSecurityExpiry')}><Input id="c-ps-exp" type="date" value={c.perfSecurityExpiry ?? ''} onChange={(e) => set('perfSecurityExpiry', e.target.value || null)} /></Field>
          <div className="flex items-center gap-2">
            <Checkbox id="c-fw" checked={!!c.isFramework} onCheckedChange={(v) => set('isFramework', v === true)} />
            <Label htmlFor="c-fw">{t('contracts.framework')}</Label>
          </div>
          {c.isFramework && (
            <Field id="c-fw-exp" label={t('contracts.frameworkExpiry')}><Input id="c-fw-exp" type="date" value={c.frameworkExpiry ?? ''} onChange={(e) => set('frameworkExpiry', e.target.value || null)} /></Field>
          )}
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.cancel')}</Button>
          <Button disabled={save.isPending || !c.contractRef || !c.title || !c.financingAgency || !c.originalValue || !c.originalCompletionDate || c.currency?.length !== 3}
            onClick={() => save.mutate(undefined)}>{t('common.save')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
