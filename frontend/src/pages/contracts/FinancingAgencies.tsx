import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { financingAgencies } from '@/api/endpoints';
import type { FinancingAgency } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { QueryState } from '@/components/app/common';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

export const AGENCIES_KEY = ['financing-agencies'];

/** The CBM's register of financing agencies, for everyone who reads contracts. */
export function useFinancingAgencies() {
  return useQuery({ queryKey: AGENCIES_KEY, queryFn: financingAgencies.list });
}

/** "Agence Française de Développement (AFD)", or the code alone when the name is the code. */
export function agencyName(list: FinancingAgency[] | undefined, code: string): string {
  const a = list?.find((x) => x.code === code);
  if (!a || a.name === a.code) return code;
  return `${a.name} (${a.code})`;
}

/** The CBM registers agencies, renames them, and deactivates those no longer financing new contracts. */
export function FinancingAgenciesDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const q = useFinancingAgencies();
  const [code, setCode] = React.useState('');
  const [name, setName] = React.useState('');
  const [employeesOnly, setEmployeesOnly] = React.useState(false);
  const create = useMutate(() => financingAgencies.create({ code: code.trim(), name: name.trim(), employeesOnly }), {
    invalidate: [AGENCIES_KEY], success: t('common.saved'), onSuccess: () => { setCode(''); setName(''); setEmployeesOnly(false); },
  });
  return (
    <Dialog open={open} onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-2xl" closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('contracts.agencies.title')}</DialogTitle>
          <DialogDescription>{t('contracts.agencies.help')}</DialogDescription>
        </DialogHeader>
        <form className="grid gap-3 sm:grid-cols-[8rem_1fr_auto] sm:items-end"
          onSubmit={(e) => { e.preventDefault(); create.mutate(undefined); }}>
          <Field id="fa-code" label={t('contracts.agencies.code')} hint={t('contracts.agencies.codeHint')} required>
            <Input id="fa-code" maxLength={20} value={code} onChange={(e) => setCode(e.target.value.toUpperCase())} />
          </Field>
          <Field id="fa-name" label={t('contracts.agencies.name')} required>
            <Input id="fa-name" value={name} onChange={(e) => setName(e.target.value)} />
          </Field>
          <Button type="submit" disabled={!code.trim() || !name.trim() || create.isPending}>{t('contracts.agencies.register')}</Button>
          <div className="flex items-center gap-2 sm:col-span-3">
            <Checkbox id="fa-employees" checked={employeesOnly} onCheckedChange={(v) => setEmployeesOnly(v === true)} />
            <Label htmlFor="fa-employees" className="font-normal">{t('contracts.agencies.employeesOnlyLabel')}</Label>
          </div>
        </form>
        <QueryState query={q} empty={(d) => d.length === 0}>
          {(list) => (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('contracts.agencies.code')}</TableHead>
                  <TableHead>{t('contracts.agencies.name')}</TableHead>
                  <TableHead>{t('contracts.agencies.contracts')}</TableHead>
                  <TableHead><span className="sr-only">{t('common.actions')}</span></TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {list.map((a) => <AgencyRow key={a.id} agency={a} />)}
              </TableBody>
            </Table>
          )}
        </QueryState>
      </DialogContent>
    </Dialog>
  );
}

function AgencyRow({ agency }: { agency: FinancingAgency }) {
  const { t } = useTranslation();
  const [editing, setEditing] = React.useState(false);
  const [name, setName] = React.useState(agency.name);
  const update = useMutate((body: { name?: string; active?: boolean; employeesOnly?: boolean }) =>
    financingAgencies.update(agency.id, { ...body, version: agency.version }), {
    invalidate: [AGENCIES_KEY], success: t('common.saved'), onSuccess: () => setEditing(false),
  });
  return (
    <TableRow>
      <TableCell className="font-medium">
        {agency.code}
        {!agency.active && <Badge variant="outline" className="ml-2">{t('contracts.agencies.inactive')}</Badge>}
        {agency.employeesOnly && <Badge variant="secondary" className="ml-2">{t('contracts.agencies.employeesOnly')}</Badge>}
      </TableCell>
      <TableCell>
        {editing ? (
          <Input aria-label={t('contracts.agencies.name')} value={name} onChange={(e) => setName(e.target.value)} />
        ) : agency.name}
      </TableCell>
      <TableCell>{agency.contractCount}</TableCell>
      <TableCell className="whitespace-nowrap text-right">
        {editing ? (
          <>
            <Button size="sm" disabled={!name.trim() || update.isPending} onClick={() => update.mutate({ name: name.trim() })}>{t('common.save')}</Button>
            <Button size="sm" variant="ghost" onClick={() => { setName(agency.name); setEditing(false); }}>{t('common.cancel')}</Button>
          </>
        ) : (
          <>
            <Button size="sm" variant="ghost" onClick={() => setEditing(true)}>{t('contracts.agencies.rename')}</Button>
            <Button size="sm" variant="ghost" disabled={update.isPending} onClick={() => update.mutate({ employeesOnly: !agency.employeesOnly })}>
              {agency.employeesOnly ? t('contracts.agencies.allowConsultants') : t('contracts.agencies.markEmployeesOnly')}
            </Button>
            <Button size="sm" variant="ghost" disabled={update.isPending} onClick={() => update.mutate({ active: !agency.active })}>
              {agency.active ? t('contracts.agencies.deactivate') : t('contracts.agencies.reactivate')}
            </Button>
          </>
        )}
      </TableCell>
    </TableRow>
  );
}
