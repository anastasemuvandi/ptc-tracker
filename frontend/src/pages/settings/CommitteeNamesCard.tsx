import * as React from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Check, Pencil, Plus, Trash2, X } from 'lucide-react';
import { committeeNames } from '@/api/endpoints';
import type { CommitteeName } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { QueryState } from '@/components/app/common';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatDate } from '@/lib/time';
import { CommitteeStatusBadge } from '@/pages/committee/CommitteeStatusBadge';

/**
 * The CBM keeps the institution's committee names here. A committee is created from a
 * name for one period; the committees of a name (one per period) are listed under it.
 */
export function CommitteeNamesCard() {
  const { t } = useTranslation();
  const q = useQuery({ queryKey: ['committee-names'], queryFn: committeeNames.list });
  const [name, setName] = React.useState('');
  const ref = React.useRef<HTMLDivElement>(null);
  // Reached from the committee creation dialog (/settings#committee-names).
  React.useEffect(() => {
    if (window.location.hash === '#committee-names') ref.current?.scrollIntoView({ block: 'start' });
  }, [q.isSuccess]);
  const add = useMutate(() => committeeNames.create(name.trim()),
    { invalidate: [['committee-names']], onSuccess: () => setName(''), success: t('common.saved') });
  return (
    <Card id="committee-names" ref={ref} className="scroll-mt-20">
      <CardHeader>
        <CardTitle>{t('committeeNames.title')}</CardTitle>
        <CardDescription>{t('committeeNames.help')}</CardDescription>
      </CardHeader>
      <CardContent className="grid gap-4">
        <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); if (name.trim()) add.mutate(undefined); }}>
          <label htmlFor="cn-new" className="sr-only">{t('committeeNames.new')}</label>
          <Input id="cn-new" value={name} onChange={(e) => setName(e.target.value)} placeholder={t('committeeNames.placeholder')} />
          <Button type="submit" disabled={!name.trim() || add.isPending}><Plus className="h-4 w-4" aria-hidden />{t('committeeNames.add')}</Button>
        </form>
        <QueryState query={q} empty={(d) => d.length === 0}>
          {(list) => <ul className="grid gap-2">{list.map((n) => <NameRow key={n.id} n={n} />)}</ul>}
        </QueryState>
      </CardContent>
    </Card>
  );
}

function NameRow({ n }: { n: CommitteeName }) {
  const { t, i18n } = useTranslation();
  const [editing, setEditing] = React.useState(false);
  const [value, setValue] = React.useState(n.name);
  const rename = useMutate(() => committeeNames.rename(n.id, value.trim(), n.version),
    { invalidate: [['committee-names'], ['committees']], onSuccess: () => setEditing(false), success: t('common.saved') });
  const remove = useMutate(() => committeeNames.remove(n.id), { invalidate: [['committee-names']], success: t('common.deleted') });
  const used = n.committees.length > 0;
  return (
    <li className="rounded-md border p-3">
      <div className="flex flex-wrap items-center gap-2">
        {editing ? (
          <form className="flex flex-1 gap-2" onSubmit={(e) => { e.preventDefault(); if (value.trim()) rename.mutate(undefined); }}>
            <label htmlFor={`cn-${n.id}`} className="sr-only">{t('common.name')}</label>
            <Input id={`cn-${n.id}`} value={value} onChange={(e) => setValue(e.target.value)} autoFocus />
            <Button type="submit" size="icon" aria-label={t('common.save')} disabled={!value.trim() || rename.isPending}><Check className="h-4 w-4" aria-hidden /></Button>
            <Button type="button" size="icon" variant="ghost" aria-label={t('common.cancel')} onClick={() => { setValue(n.name); setEditing(false); }}><X className="h-4 w-4" aria-hidden /></Button>
          </form>
        ) : (
          <>
            <span className="font-medium">{n.name}</span>
            <span className="text-xs text-muted-foreground">{t('committeeNames.code', { code: n.code })}</span>
            <span className="ml-auto flex gap-1">
              <Button size="icon" variant="ghost" aria-label={t('committeeNames.rename', { name: n.name })} onClick={() => setEditing(true)}><Pencil className="h-4 w-4" aria-hidden /></Button>
              {!used && (
                <Button size="icon" variant="ghost" aria-label={t('committeeNames.delete', { name: n.name })} disabled={remove.isPending}
                  onClick={() => remove.mutate(undefined)}><Trash2 className="h-4 w-4" aria-hidden /></Button>
              )}
            </span>
          </>
        )}
      </div>
      {editing && used && <p className="mt-1 text-xs text-muted-foreground">{t('committeeNames.renameHint')}</p>}
      {used ? (
        <ul className="mt-2 grid gap-1 text-sm">
          {n.committees.map((c) => (
            <li key={c.id} className="flex flex-wrap items-center gap-2">
              <Link className="text-primary underline-offset-4 hover:underline" to={`/committees/${c.id}`}>
                {formatDate(c.startsOn, i18n.language)} – {formatDate(c.endsOn, i18n.language)}
              </Link>
              <CommitteeStatusBadge c={{ status: c.status, currentPeriod: { startsOn: c.startsOn } }} />
            </li>
          ))}
        </ul>
      ) : <p className="mt-1 text-sm text-muted-foreground">{t('committeeNames.unused')}</p>}
    </li>
  );
}
