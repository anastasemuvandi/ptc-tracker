import * as React from 'react';
import { useTranslation } from 'react-i18next';
import { contracts } from '@/api/endpoints';
import type { Contract, ProcurementType } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { KeyValue } from '@/components/app/common';
import { Card, CardContent, CardDescription, CardHeader } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { AmountInput } from '@/components/ui/amount-input';
import { SimpleSelect } from '@/components/ui/select';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { formatDate, formatMoney, todayKigali } from '@/lib/time';

const PROC: ProcurementType[] = ['WORKS', 'GOODS', 'CONSULTANCY', 'NON_CONSULTANCY'];
const STATUSES = ['ACTIVE', 'COMPLETED', 'TERMINATED', 'CANCELLED'];

type Form = {
  title: string; tenderRef: string; supplierRef: string; procurementType: ProcurementType; signedDate: string;
  perfSecurityRef: string; perfSecurityAmount: string; perfSecurityCurrency: string; perfSecurityExpiry: string;
  isFramework: boolean; frameworkExpiry: string; status: string;
};

function formOf(c: Contract): Form {
  return {
    title: c.title, tenderRef: c.tenderRef ?? '', supplierRef: c.supplierRef ?? '', procurementType: c.procurementType,
    signedDate: c.signedDate ?? '', perfSecurityRef: c.perfSecurityRef ?? '',
    perfSecurityAmount: c.perfSecurityAmount == null ? '' : String(c.perfSecurityAmount),
    perfSecurityCurrency: c.perfSecurityCurrency ?? '', perfSecurityExpiry: c.perfSecurityExpiry ?? '',
    isFramework: c.isFramework, frameworkExpiry: c.frameworkExpiry ?? '', status: c.status,
  };
}

/**
 * The consultant of the contract's financing agency corrects its details. The reference, currency,
 * original value and original completion date are fixed at registration: approved amendments and
 * extensions change the value and end date.
 */
export function ContractSettings({ c }: { c: Contract }) {
  const { t, i18n } = useTranslation();
  const initial = React.useMemo(() => formOf(c), [c]);
  const [f, setF] = React.useState<Form>(initial);
  const set = <K extends keyof Form>(k: K, v: Form[K]) => setF((s) => ({ ...s, [k]: v }));
  const changed = (Object.keys(f) as (keyof Form)[]).some((k) => f[k] !== initial[k]);
  const today = todayKigali();
  const latestSignature = c.originalCompletionDate < today ? c.originalCompletionDate : today;
  const signedInFuture = !!f.signedDate && f.signedDate > today;
  const signedAfterCompletion = !!f.signedDate && f.signedDate > c.originalCompletionDate;
  const save = useMutate(() => contracts.update(c.id, {
    title: f.title.trim(),
    tenderRef: f.tenderRef.trim(),
    supplierRef: f.supplierRef.trim(),
    procurementType: f.procurementType,
    signedDate: f.signedDate || undefined,
    perfSecurityRef: f.perfSecurityRef.trim(),
    perfSecurityAmount: f.perfSecurityAmount || undefined,
    perfSecurityCurrency: f.perfSecurityCurrency || undefined,
    perfSecurityExpiry: f.perfSecurityExpiry || undefined,
    isFramework: f.isFramework,
    frameworkExpiry: f.isFramework ? f.frameworkExpiry || undefined : undefined,
    status: f.status,
    version: c.version,
  }), { invalidate: [['contract-timeline', c.id], ['contracts']], success: t('common.saved') });

  return (
    <Card>
      <CardHeader><CardDescription>{t('contracts.settingsHelp')}</CardDescription></CardHeader>
      <CardContent className="grid gap-4">
        <div className="rounded-md border bg-muted/40 p-3">
          <KeyValue items={[
            [t('contracts.ref'), c.contractRef],
            [t('common.currency'), c.currency],
            [t('contracts.originalValue'), formatMoney(c.originalValue, c.currency, i18n.language)],
            [t('contracts.originalCompletion'), formatDate(c.originalCompletionDate, i18n.language)],
          ]} />
          <p className="mt-2 text-xs text-muted-foreground">{t('contracts.fixedAtRegistration')}</p>
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id="cs-title" label={t('files.titleCol')} className="sm:col-span-2" required>
            <Input id="cs-title" value={f.title} onChange={(e) => set('title', e.target.value)} />
          </Field>
          <Field id="cs-tender" label={t('files.tenderRef')}><Input id="cs-tender" value={f.tenderRef} onChange={(e) => set('tenderRef', e.target.value)} /></Field>
          <Field id="cs-supplier" label={t('contracts.supplier')}><Input id="cs-supplier" value={f.supplierRef} onChange={(e) => set('supplierRef', e.target.value)} /></Field>
          <Field id="cs-ptype" label={t('files.procurementType')}>
            <SimpleSelect id="cs-ptype" value={f.procurementType} onChange={(v) => set('procurementType', v as ProcurementType)}
              options={PROC.map((p) => ({ value: p, label: t(`procurementType.${p}`) }))} />
          </Field>
          <Field id="cs-status" label={t('common.status')}>
            <SimpleSelect id="cs-status" value={f.status} onChange={(v) => set('status', v)}
              options={STATUSES.map((s) => ({ value: s, label: t(`contracts.status.${s}`) }))} />
          </Field>
          <Field id="cs-signed" label={t('contracts.signed')}
            error={signedInFuture ? t('errors.contract.signed_in_future')
              : signedAfterCompletion ? t('errors.contract.completion_before_signature') : undefined}>
            <Input id="cs-signed" type="date" max={latestSignature} value={f.signedDate} onChange={(e) => set('signedDate', e.target.value)} />
          </Field>
          <div />
          <Field id="cs-ps-ref" label={t('contracts.perfSecurityRef')}><Input id="cs-ps-ref" value={f.perfSecurityRef} onChange={(e) => set('perfSecurityRef', e.target.value)} /></Field>
          <Field id="cs-ps-amt" label={t('contracts.perfSecurityAmount')}><AmountInput id="cs-ps-amt" value={f.perfSecurityAmount} onChange={(v) => set('perfSecurityAmount', v)} /></Field>
          <Field id="cs-ps-cur" label={t('contracts.perfSecurityCurrency')}>
            <Input id="cs-ps-cur" maxLength={3} value={f.perfSecurityCurrency} onChange={(e) => set('perfSecurityCurrency', e.target.value.toUpperCase())} />
          </Field>
          <Field id="cs-ps-exp" label={t('contracts.perfSecurityExpiry')}>
            <Input id="cs-ps-exp" type="date" value={f.perfSecurityExpiry} onChange={(e) => set('perfSecurityExpiry', e.target.value)} />
          </Field>
          <div className="flex items-center gap-2">
            <Checkbox id="cs-fw" checked={f.isFramework} onCheckedChange={(v) => set('isFramework', v === true)} />
            <Label htmlFor="cs-fw">{t('contracts.framework')}</Label>
          </div>
          {f.isFramework && (
            <Field id="cs-fw-exp" label={t('contracts.frameworkExpiry')}>
              <Input id="cs-fw-exp" type="date" value={f.frameworkExpiry} onChange={(e) => set('frameworkExpiry', e.target.value)} />
            </Field>
          )}
        </div>
        <div className="flex gap-2">
          <Button disabled={!changed || !f.title.trim() || signedInFuture || signedAfterCompletion || save.isPending}
            onClick={() => save.mutate(undefined)}>{t('common.save')}</Button>
          <Button variant="outline" disabled={!changed || save.isPending} onClick={() => setF(initial)}>{t('common.cancel')}</Button>
        </div>
      </CardContent>
    </Card>
  );
}
