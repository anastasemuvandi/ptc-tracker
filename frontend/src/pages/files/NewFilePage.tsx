import * as React from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { files, identity, contracts } from '@/api/endpoints';
import type { ItemType, NewFile, ProcurementType } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { useSession } from '@/hooks/useSession';
import { PageHeader } from '@/components/app/common';
import { Card, CardContent } from '@/components/ui/card';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { SimpleSelect } from '@/components/ui/select';
import { Button } from '@/components/ui/button';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { todayKigali } from '@/lib/time';
import { TargetDateField } from '@/components/domain/TargetDateField';

// An extension (D) comes only from a project staff request, which gives its date and ground.
const TYPES: ItemType[] = ['A', 'B', 'C', 'E', 'F', 'G', 'H'];
const PROC: ProcurementType[] = ['WORKS', 'GOODS', 'CONSULTANCY', 'NON_CONSULTANCY'];

export function NewFilePage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const presetType = params.get('type');
  const { me, actsAsChair } = useSession();
  // A person sits on one committee: the file goes to the committee where the user acts as Chairperson.
  const mine = (me?.committees ?? []).filter((c) => actsAsChair(c.committeeId));
  const users = useQuery({ queryKey: ['users'], queryFn: identity.users });
  const cts = useQuery({ queryKey: ['contracts'], queryFn: contracts.list });
  const [f, setF] = React.useState<NewFile>({
    committeeId: mine.find((c) => c.committeeId === params.get('committeeId'))?.committeeId ?? mine[0]?.committeeId ?? '',
    itemType: TYPES.includes(presetType as ItemType) ? (presetType as ItemType) : 'A',
    title: '', dateReceived: todayKigali() });
  const set = <K extends keyof NewFile>(k: K, v: NewFile[K]) => setF((s) => ({ ...s, [k]: v }));
  // Only amendments, extensions and framework evaluations refer to a contract.
  const needsContract = ['C', 'D', 'G'].includes(f.itemType);
  const create = useMutate(() => files.create(clean(f)), { onSuccess: (d) => navigate(`/files/${d.id}`), success: t('files.created') });

  if (mine.length === 0) {
    return <Alert variant="warning"><AlertDescription>{t('files.onlyOfficers')}</AlertDescription></Alert>;
  }
  const committee = mine.find((c) => c.committeeId === f.committeeId);

  return (
    <div className="max-w-3xl">
      <PageHeader title={t('files.new')} subtitle={t('files.newHelp')} />
      {committee && <p className="mb-3 text-sm">{t('common.forCommittee', { committee: committee.name })}</p>}
      <Alert variant="info" className="mb-4"><AlertDescription>{t('app.scopeNotice')}</AlertDescription></Alert>
      <Card>
        <CardContent className="pt-5">
          <form className="grid gap-4 sm:grid-cols-2" onSubmit={(e) => { e.preventDefault(); create.mutate(undefined); }}>
            {mine.length > 1 && (
              // Only seats appointed before the one-committee rule can leave someone on two committees.
              <Field id="committee" label={t('common.committee')} required>
                <SimpleSelect id="committee" value={f.committeeId} onChange={(v) => set('committeeId', v)}
                  options={mine.map((c) => ({ value: c.committeeId, label: c.name }))} />
              </Field>
            )}
            <Field id="type" label={t('files.type')} hint={t(`itemTypeHelp.${f.itemType}`)} required>
              <SimpleSelect id="type" value={f.itemType}
                onChange={(v) => setF((s) => ({ ...s, itemType: v as ItemType, contractId: ['C', 'D', 'G'].includes(v) ? s.contractId : undefined }))}
                options={TYPES.map((x) => ({ value: x, label: `${x} — ${t(`itemType.${x}`)}` }))} />
            </Field>
            <Field id="title" label={t('files.titleCol')} className="sm:col-span-2" required>
              <Input id="title" value={f.title} onChange={(e) => set('title', e.target.value)} required />
            </Field>
            <Field id="tenderRef" label={t('files.tenderRef')} hint={t('files.refHint')}>
              <Input id="tenderRef" value={f.tenderRef ?? ''} onChange={(e) => set('tenderRef', e.target.value)} />
            </Field>
            {needsContract && (
              <Field id="contract" label={t('files.contract')} hint={(cts.data ?? []).length === 0 ? t('requests.registerContract') : undefined} required>
                <SimpleSelect id="contract" value={f.contractId ?? ''} onChange={(v) => set('contractId', v || undefined)} placeholder={t('common.choose')}
                  options={(cts.data ?? []).filter((c) => f.itemType !== 'G' || c.isFramework).map((c) => ({ value: c.id, label: `${c.contractRef} — ${c.title}` }))} />
              </Field>
            )}
            <Field id="ptype" label={t('files.procurementType')}>
              <SimpleSelect id="ptype" value={f.procurementType ?? ''} onChange={(v) => set('procurementType', (v || undefined) as ProcurementType | undefined)} allowEmpty
                options={PROC.map((p) => ({ value: p, label: t(`procurementType.${p}`) }))} />
            </Field>
            <Field id="method" label={t('files.method')}>
              <Input id="method" value={f.procurementMethod ?? ''} onChange={(e) => set('procurementMethod', e.target.value)} />
            </Field>
            <Field id="officer" label={t('files.officer')}>
              <SimpleSelect id="officer" value={f.procurementOfficerId ?? ''} onChange={(v) => set('procurementOfficerId', v || undefined)} allowEmpty
                options={(users.data ?? []).filter((u) => u.isProcurementOfficer).map((u) => ({ value: u.id, label: u.fullName }))} />
            </Field>
            <Field id="received" label={t('files.received')} required>
              <Input id="received" type="date" value={f.dateReceived} onChange={(e) => set('dateReceived', e.target.value)} required />
            </Field>
            <TargetDateField id="target" itemType={f.itemType} contractId={f.contractId} dateReceived={f.dateReceived}
              value={f.targetDate ?? ''} onChange={(v) => set('targetDate', v || undefined)} hint={t('files.targetHint')} />
            {f.itemType === 'A' && (
              <Field id="validity" label={t('files.bidValidityExpiry')} hint={t('files.bidValidityHint')} required>
                <Input id="validity" type="date" value={f.bidValidityExpiry ?? ''} onChange={(e) => set('bidValidityExpiry', e.target.value || undefined)} required />
              </Field>
            )}
            {f.itemType === 'H' && (
              <>
                <Field id="refRef" label={t('files.referralRef')} required>
                  <Input id="refRef" value={f.referralRef ?? ''} onChange={(e) => set('referralRef', e.target.value)} required />
                </Field>
                <Field id="refReason" label={t('files.referralReason')} className="sm:col-span-2" required>
                  <Textarea id="refReason" value={f.referralReason ?? ''} onChange={(e) => set('referralReason', e.target.value)} required />
                </Field>
              </>
            )}
            <div className="sm:col-span-2">
              <Button type="submit" disabled={create.isPending || !f.committeeId || !f.title || (needsContract && !f.contractId)}>{t('files.create')}</Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}

function clean(f: NewFile): NewFile {
  const out: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(f)) if (v !== '' && v !== undefined) out[k] = v;
  return out as unknown as NewFile;
}
