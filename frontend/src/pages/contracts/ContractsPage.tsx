import * as React from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Landmark, Plus } from 'lucide-react';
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
import { daysUntil, formatDate, todayKigali } from '@/lib/time';
import { useConfig } from '@/lib/config';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { AGENCIES_KEY, FinancingAgenciesDialog, agencyName, useFinancingAgencies } from '@/pages/contracts/FinancingAgencies';

/** Key for contracts registered before the financing agency was required. */
const NONE = 'NONE';

export function ContractsPage() {
  const { t, i18n } = useTranslation();
  const { hasRole, me } = useSession();
  const { id: selected } = useParams();
  // A consultant registers and sees only the contracts of their own financing agency.
  const consultant = hasRole('REQUESTER') && !hasRole('CBM', 'READ_ONLY', 'INSTITUTION_ADMIN') && !me?.committees.length;
  const myAgency = consultant ? me?.financingAgency ?? null : null;
  const [params, setParams] = useSearchParams();
  const q = useQuery({ queryKey: ['contracts'], queryFn: contracts.list });
  const [open, setOpen] = React.useState(false);
  const [registerOpen, setRegisterOpen] = React.useState(false);
  const [search, setSearch] = React.useState('');
  const cfg = useConfig();
  const fa = useFinancingAgencies();
  // Amber from the same lead time as the contract completion reminder.
  const warnAt = Number(cfg.data?.values['contract.completionAlertDays'] ?? 30);
  const all = q.data ?? [];
  const keyOf = (c: Contract) => c.financingAgency ?? NONE;
  // The agency chosen, or, when a contract is opened directly (e.g. from a file), that contract's agency.
  const opened = all.find((c) => c.id === selected);
  const agency = params.get('agency') ?? (opened ? keyOf(opened) : myAgency);
  // The CBM's register: active agencies, inactive ones that still have contracts, then contracts without one.
  const registered = (fa.data ?? []).filter((a) => a.active || all.some((c) => c.financingAgency === a.code)).map((a) => a.code);
  const unknown = [...new Set(all.map((c) => c.financingAgency).filter((a): a is string => !!a && !registered.includes(a)))].sort();
  const cards = [...registered, ...unknown, ...(all.some((c) => !c.financingAgency) ? [NONE] : [])]
    .map((a) => ({ agency: a, count: all.filter((c) => keyOf(c) === a).length }));
  const label = (a: string) => (a === NONE ? t('contracts.noFinancingAgency') : agencyName(fa.data, a));
  const needle = search.trim().toLowerCase();
  const shown = all.filter((c) => keyOf(c) === agency).filter((c) => !needle
    || [c.contractRef, c.title, c.supplierRef ?? ''].some((v) => v.toLowerCase().includes(needle)));
  const choose = (a: string | null) => { setSearch(''); setParams(a ? { agency: a } : {}); };
  return (
    <div>
      <PageHeader title={agency ? `${t('contracts.title')} — ${label(agency)}` : t('contracts.title')}
        subtitle={agency ? t('contracts.subtitle') : t('contracts.chooseAgency')}
        actions={<>
          {hasRole('CBM') && (
            <Button variant="outline" onClick={() => setRegisterOpen(true)}><Landmark className="h-4 w-4" aria-hidden />{t('contracts.agencies.title')}</Button>
          )}
          {myAgency && <Button onClick={() => setOpen(true)}><Plus className="h-4 w-4" aria-hidden />{t('contracts.new')}</Button>}
        </>} />
      {consultant && !myAgency && (
        <Alert variant="warning" className="mb-3"><AlertDescription>{t('contracts.noAgencyYet')}</AlertDescription></Alert>
      )}

      {/* First the financing agencies, each with its number of contracts. */}
      {!consultant && !agency && fa.isSuccess && fa.data.length === 0 && (
        <Alert variant="info" className="mb-3"><AlertDescription>{hasRole('CBM') ? t('contracts.agencies.noneCbm') : t('contracts.agencies.none')}</AlertDescription></Alert>
      )}
      {!consultant && !agency && (
        <QueryState query={q}>
          {() => (
            <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4" aria-label={t('contracts.financingAgency')}>
              {cards.map((g) => (
                <li key={g.agency}>
                  <Card className="h-full hover:border-primary">
                    <button type="button" className="block h-full w-full text-left" onClick={() => choose(g.agency)}>
                      <CardContent className="grid gap-1 pt-5">
                        <span className={cn('font-semibold', g.agency === NONE && 'text-muted-foreground')}>{label(g.agency)}</span>
                        <span className="text-3xl font-extrabold">{g.count}</span>
                        <span className="text-sm text-muted-foreground">{t('contracts.contractCount', { count: g.count })}</span>
                      </CardContent>
                    </button>
                  </Card>
                </li>
              ))}
            </ul>
          )}
        </QueryState>
      )}

      {agency && (
        <>
          {/* A consultant has one agency: there is no list of agencies to go back to. */}
          {!consultant && (
            <Button variant="ghost" size="sm" className={cn('mb-2', selected && 'hidden lg:inline-flex')} onClick={() => choose(null)}>
              <ArrowLeft className="h-4 w-4" aria-hidden />{t('contracts.allAgencies')}
            </Button>
          )}
          {/* Side by side once a contract is chosen; the list alone fills the page until then. */}
          <div className={cn('grid gap-4', selected && 'lg:grid-cols-[minmax(0,22rem)_minmax(0,1fr)]')}>
            {/* The agency's contracts; on small screens the list gives way to the selected contract. */}
            <Card className={cn('self-start', selected && 'hidden lg:block')}>
              <CardContent className="grid gap-3 pt-5">
                <Input aria-label={t('contracts.search')} placeholder={t('contracts.search')} value={search} onChange={(e) => setSearch(e.target.value)} />
                <QueryState query={q}>
                  {() => shown.length === 0 ? <p className="text-sm text-muted-foreground">{t('common.empty')}</p> : (
                    <ul className="grid gap-1" aria-label={label(agency)}>
                      {shown.map((c) => {
                        const days = daysUntil(c.currentCompletionDate);
                        return (
                          <li key={c.id}>
                            <Link to={`/contracts/${c.id}?agency=${encodeURIComponent(agency)}`} aria-current={c.id === selected ? 'page' : undefined}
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
                  )}
                </QueryState>
              </CardContent>
            </Card>
            {selected && (
              <div className="grid min-w-0 gap-3 self-start">
                <Link to={`/contracts?agency=${encodeURIComponent(agency)}`} className="flex items-center gap-1 text-sm text-primary lg:hidden">
                  <ArrowLeft className="h-4 w-4" aria-hidden />{t('contracts.backToList')}
                </Link>
                <ContractDetail id={selected} />
              </div>
            )}
          </div>
        </>
      )}
      {/* A contract opened directly while its agency is not yet known (list loading). */}
      {!agency && selected && q.isSuccess && !opened && <ContractDetail id={selected} />}
      {myAgency && <ContractDialog agency={myAgency} open={open} onClose={() => setOpen(false)} />}
      <FinancingAgenciesDialog open={registerOpen} onClose={() => setRegisterOpen(false)} />
    </div>
  );
}

const PROC: ProcurementType[] = ['WORKS', 'GOODS', 'CONSULTANCY', 'NON_CONSULTANCY'];


/** A consultant registers a contract; its financing agency is theirs. */
function ContractDialog({ agency, open, onClose }: { agency: string; open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const { me } = useSession();
  const [c, setC] = React.useState<Partial<Contract>>({ procurementType: 'WORKS', currency: me?.institution?.defaultCurrency ?? 'RWF', isFramework: false });
  const fa = useFinancingAgencies();
  const set = <K extends keyof Contract>(k: K, v: Contract[K] | undefined) => setC((s) => ({ ...s, [k]: v }));
  const signedInFuture = !!c.signedDate && c.signedDate > todayKigali();
  const completionBeforeSignature = !!c.signedDate && !!c.originalCompletionDate && c.originalCompletionDate < c.signedDate;
  const save = useMutate(() => contracts.create(c), { invalidate: [['contracts'], AGENCIES_KEY], onSuccess: onClose, success: t('common.saved') });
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
          <div className="grid gap-1 text-sm">
            <span className="font-medium">{t('contracts.financingAgency')}</span>
            <span>{agencyName(fa.data, agency)}</span>
            <span className="text-xs text-muted-foreground">{t('contracts.yourAgency')}</span>
          </div>
          <Field id="c-value" label={t('contracts.originalValue')} required>
            <Input id="c-value" inputMode="decimal" value={String(c.originalValue ?? '')} onChange={(e) => set('originalValue', e.target.value)} />
          </Field>
          <Field id="c-cur" label={t('common.currency')} hint={t('contracts.currencyHint')} required>
            <Input id="c-cur" maxLength={3} value={c.currency ?? ''} onChange={(e) => set('currency', e.target.value.toUpperCase())} />
          </Field>
          <Field id="c-signed" label={t('contracts.signed')} error={signedInFuture ? t('errors.contract.signed_in_future') : undefined}>
            <Input id="c-signed" type="date" max={todayKigali()} value={c.signedDate ?? ''} onChange={(e) => set('signedDate', e.target.value || null)} />
          </Field>
          <Field id="c-comp" label={t('contracts.originalCompletion')} required
            error={completionBeforeSignature ? t('errors.contract.completion_before_signature') : undefined}>
            <Input id="c-comp" type="date" min={c.signedDate ?? undefined} value={c.originalCompletionDate ?? ''} onChange={(e) => set('originalCompletionDate', e.target.value)} />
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
          <Button disabled={save.isPending || signedInFuture || completionBeforeSignature || !c.contractRef || !c.title || !c.originalValue || !c.originalCompletionDate || c.currency?.length !== 3}
            onClick={() => save.mutate(undefined)}>{t('common.save')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
