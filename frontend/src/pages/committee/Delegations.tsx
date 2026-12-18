import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { committees } from '@/api/endpoints';
import type { CommitteeDetail } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { useSession } from '@/hooks/useSession';
import { formatDate, todayKigali } from '@/lib/time';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';

const STATE_VARIANT = { ACTIVE: 'success', UPCOMING: 'secondary', ENDED: 'outline', REVOKED: 'outline' } as const;

/**
 * Officer work is the Chairperson's. The Chairperson hands it, for one day or a period, to the Vice-Chairperson or
 * the Secretary (one at a time), and may take it back. The Secretary keeps attendance, agenda and minutes anyway.
 */
export function Delegations({ c }: { c: CommitteeDetail }) {
  const { t, i18n } = useTranslation();
  const { committeeRole, reloadRights } = useSession();
  const isChairperson = committeeRole(c.id) === 'CHAIRPERSON';
  const list = useQuery({ queryKey: ['delegations', c.id], queryFn: () => committees.delegations(c.id) });
  const officers = c.members.filter((m) => m.status === 'ACTIVE' && (m.role === 'VICE_CHAIRPERSON' || m.role === 'SECRETARY'));
  const today = todayKigali();
  const [to, setTo] = React.useState('');
  const [length, setLength] = React.useState<'DAY' | 'PERIOD' | 'OPEN'>('DAY');
  const [from, setFrom] = React.useState(today);
  const [until, setUntil] = React.useState(today);
  const [reason, setReason] = React.useState('');
  const grant = useMutate(() => committees.delegate(c.id, {
    delegateUserId: to, startsOn: from, endsOn: length === 'DAY' ? from : length === 'PERIOD' ? until : undefined,
    reason: reason.trim() || undefined,
  }), {
    invalidate: [['delegations', c.id]],
    success: t('delegation.granted'),
    onSuccess: () => { setReason(''); void reloadRights(); },
  });
  const revoke = useMutate((id: string) => committees.revokeDelegation(c.id, id), {
    invalidate: [['delegations', c.id]], success: t('delegation.revoked'), onSuccess: () => void reloadRights(),
  });
  const ready = !!to && !!from && (length !== 'PERIOD' || (!!until && until >= from));
  const rows = list.data ?? [];

  return (
    <div className="grid gap-4">
      <Card>
        <CardHeader>
          <CardTitle>{t('delegation.title')}</CardTitle>
          <CardDescription>{t('delegation.help')}</CardDescription>
        </CardHeader>
        <CardContent className="grid gap-2">
          {rows.length === 0 && <p className="text-sm text-muted-foreground">{t('delegation.none')}</p>}
          {rows.map((d) => (
            <div key={d.id} className="flex flex-wrap items-center gap-2 rounded-md border p-3 text-sm">
              <span className="font-medium">{d.delegateName}</span>
              <span className="text-xs text-muted-foreground">{t(`committee.role.${d.delegateRole}`)}</span>
              <Badge variant={STATE_VARIANT[d.state]}>{t(`delegation.state.${d.state}`)}</Badge>
              <span className="w-full text-muted-foreground sm:w-auto sm:flex-1">
                {!d.endsOn
                  ? t('delegation.openRange', { from: formatDate(d.startsOn, i18n.language) })
                  : d.startsOn === d.endsOn
                    ? formatDate(d.startsOn, i18n.language)
                    : t('delegation.range', { from: formatDate(d.startsOn, i18n.language), to: formatDate(d.endsOn, i18n.language) })}
                {d.reason ? ` · ${d.reason}` : ''}
              </span>
              {isChairperson && (d.state === 'ACTIVE' || d.state === 'UPCOMING') && (
                <Button size="sm" variant="outline" disabled={revoke.isPending}
                  onClick={() => window.confirm(t('delegation.revokeConfirm', { name: d.delegateName })) && revoke.mutate(d.id)}>
                  {t('delegation.revoke')}
                </Button>
              )}
            </div>
          ))}
        </CardContent>
      </Card>

      {isChairperson && (
        <Card>
          <CardHeader>
            <CardTitle>{t('delegation.new')}</CardTitle>
            <CardDescription>{t('delegation.newHelp')}</CardDescription>
          </CardHeader>
          <CardContent className="grid gap-3">
            {officers.length === 0 ? <p className="text-sm text-muted-foreground">{t('delegation.noOfficers')}</p> : (
              <>
                <Field id="dg-to" label={t('delegation.to')} required>
                  <SimpleSelect id="dg-to" value={to} onChange={setTo} placeholder={t('common.choose')}
                    options={officers.map((m) => ({ value: m.userId, label: `${m.fullName} — ${t(`committee.role.${m.role}`)}` }))} />
                </Field>
                <Field id="dg-length" label={t('delegation.length')} hint={length === 'OPEN' ? t('delegation.openEndedHint') : undefined}>
                  <SimpleSelect id="dg-length" value={length} onChange={(v) => setLength(v as 'DAY' | 'PERIOD' | 'OPEN')}
                    options={[{ value: 'DAY', label: t('delegation.oneDay') }, { value: 'PERIOD', label: t('delegation.period') },
                      { value: 'OPEN', label: t('delegation.openEnded') }]} />
                </Field>
                <div className="grid gap-3 sm:grid-cols-2">
                  <Field id="dg-from" label={length === 'DAY' ? t('delegation.day') : t('delegation.from')} required>
                    <Input id="dg-from" type="date" min={today} value={from} onChange={(e) => setFrom(e.target.value)} />
                  </Field>
                  {length === 'PERIOD' && (
                    <Field id="dg-until" label={t('delegation.until')} required>
                      <Input id="dg-until" type="date" min={from || today} value={until} onChange={(e) => setUntil(e.target.value)} />
                    </Field>
                  )}
                </div>
                <Field id="dg-reason" label={t('delegation.reason')}>
                  <Textarea id="dg-reason" value={reason} onChange={(e) => setReason(e.target.value)} />
                </Field>
                <div>
                  <Button disabled={!ready || grant.isPending} onClick={() => grant.mutate(undefined)}>{t('delegation.submit')}</Button>
                </div>
              </>
            )}
          </CardContent>
        </Card>
      )}
    </div>
  );
}
