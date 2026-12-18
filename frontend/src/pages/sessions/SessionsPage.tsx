import * as React from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Plus } from 'lucide-react';
import { committees as committeesApi, sessions } from '@/api/endpoints';
import type { SessionRow } from '@/api/types';
import { useSession } from '@/hooks/useSession';
import { PageHeader, QueryState, StatusBadge } from '@/components/app/common';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { SimpleSelect } from '@/components/ui/select';
import { formatInstant } from '@/lib/time';
import { CountdownChip } from '@/components/domain/CountdownChip';
import { cn } from '@/lib/utils';

export function SessionsPage() {
  const { me, hasRole } = useSession();
  // The CBM and read-only users sit on no committee but read them all: they choose a committee first.
  const pickCommittee = (me?.committees ?? []).length === 0 && hasRole('CBM', 'READ_ONLY');
  return pickCommittee ? <CommitteeSessions /> : <MySessions />;
}

/** Committee members and officers: the sessions of their own committee(s). */
function MySessions() {
  const { t } = useTranslation();
  const { me, actsAsChairAnywhere } = useSession();
  const [committeeId, setCommitteeId] = React.useState('');
  const q = useQuery({ queryKey: ['sessions', committeeId], queryFn: () => sessions.list({ committeeId: committeeId || undefined }) });
  const committees = me?.committees ?? [];
  return (
    <div>
      <PageHeader
        title={t('sessions.title')}
        actions={actsAsChairAnywhere && (
          <Button asChild><Link to="/sessions/new"><Plus className="h-4 w-4" aria-hidden />{t('sessions.schedule')}</Link></Button>
        )}
      />
      {committees.length > 1 && (
        <div className="mb-3 max-w-xs">
          <SimpleSelect
            value={committeeId}
            onChange={setCommitteeId}
            allowEmpty
            emptyLabel={t('common.allCommittees')}
            options={committees.map((c) => ({ value: c.committeeId, label: c.name }))}
          />
        </div>
      )}
      <QueryState query={q}>
        {(list) => <SessionList list={list} />}
      </QueryState>
    </div>
  );
}

/** The CBM and read-only users: the institution's committees, then the chosen committee's sessions. */
function CommitteeSessions() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const committeeId = params.get('committee') ?? '';
  const cs = useQuery({ queryKey: ['committees'], queryFn: committeesApi.list });
  const chosen = (cs.data ?? []).find((c) => c.id === committeeId);
  const q = useQuery({
    queryKey: ['sessions', committeeId], queryFn: () => sessions.list({ committeeId }), enabled: !!committeeId,
  });
  if (!committeeId) {
    return (
      <div>
        <PageHeader title={t('sessions.title')} subtitle={t('sessions.chooseCommittee')} />
        <QueryState query={cs} empty={(d) => d.length === 0}>
          {(list) => (
            <ul className="grid gap-2 sm:grid-cols-2">
              {[...list].sort((a, b) => (a.status === b.status ? a.name.localeCompare(b.name) : a.status === 'ACTIVE' ? -1 : 1)).map((c) => (
                <li key={c.id}>
                  <Card className="h-full hover:border-primary">
                    <button type="button" className="block h-full w-full text-left" onClick={() => setParams({ committee: c.id })}>
                      <CardContent className="grid gap-1 pt-4">
                        <span className="flex items-center gap-2">
                          <span className="font-semibold">{c.name}</span>
                          <span className="ml-auto"><StatusBadge ns="committee.status" value={c.status} /></span>
                        </span>
                        <span className="text-sm text-muted-foreground">{t('sessions.committeeMembers', { count: c.activeMembers })}</span>
                      </CardContent>
                    </button>
                  </Card>
                </li>
              ))}
            </ul>
          )}
        </QueryState>
      </div>
    );
  }
  return (
    <div>
      <Button variant="ghost" size="sm" className="mb-2" onClick={() => setParams({})}>
        <ArrowLeft className="h-4 w-4" aria-hidden />{t('common.allCommittees')}
      </Button>
      <PageHeader title={chosen ? `${t('sessions.title')} — ${chosen.name}` : t('sessions.title')} />
      <QueryState query={q}>
        {(list) => <SessionList list={list} />}
      </QueryState>
    </div>
  );
}

/** The cards, in this order; within a list, the most relevant first (sooner planned, latest held). */
const GROUPS: { status: SessionRow['status']; order: 'asc' | 'desc' }[] = [
  { status: 'PLANNED', order: 'asc' },
  { status: 'HELD', order: 'desc' },
  { status: 'IN_PROGRESS', order: 'asc' },
  { status: 'CANCELLED', order: 'desc' },
];

/** A card per status with its number of sessions; choosing one lists those sessions. */
function SessionList({ list }: { list: SessionRow[] }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const chosen = GROUPS.find((g) => g.status === params.get('status'));
  // Keeps the other parameters (the CBM's chosen committee).
  const choose = (status: string | null) => {
    const next = new URLSearchParams(params);
    if (status) next.set('status', status); else next.delete('status');
    setParams(next);
  };
  const rows = chosen ? list.filter((s) => s.status === chosen.status)
    .sort((a, b) => (chosen.order === 'asc' ? 1 : -1) * a.scheduledAt.localeCompare(b.scheduledAt)) : [];
  return (
    <div className="grid gap-4">
      <ul className="grid gap-3 grid-cols-2 lg:grid-cols-4" aria-label={t('common.status')}>
        {GROUPS.map(({ status }) => {
          const count = list.filter((s) => s.status === status).length;
          const on = chosen?.status === status;
          return (
            <li key={status}>
              <Card className={cn('h-full hover:border-primary', on && 'border-primary bg-primary/5 ring-1 ring-primary')}>
                <button type="button" aria-pressed={on} className="block h-full w-full text-left"
                  onClick={() => choose(on ? null : status)}>
                  <CardContent className="grid gap-1 pt-5">
                    <span className="font-semibold">{t(`sessions.status.${status}`)}</span>
                    <span className="text-3xl font-extrabold">{count}</span>
                  </CardContent>
                </button>
              </Card>
            </li>
          );
        })}
      </ul>
      {chosen && (
        <section aria-labelledby="sessions-chosen">
          <h2 id="sessions-chosen" className="mb-2 text-lg font-semibold">{t(`sessions.status.${chosen.status}`)}</h2>
          {rows.length === 0 ? <p className="text-sm text-muted-foreground">{t('common.empty')}</p>
            : <ul className="grid gap-2">{rows.map((s) => <SessionItem key={s.id} s={s} />)}</ul>}
        </section>
      )}
    </div>
  );
}

function SessionItem({ s }: { s: SessionRow }) {
  const { t, i18n } = useTranslation();
  return (
    <li>
      <Card className="hover:border-primary">
        <Link to={`/sessions/${s.id}`} className="flex flex-wrap items-center gap-x-4 gap-y-1 p-4">
          <span className="font-semibold">{s.sessionNumber}</span>
          <span className="text-sm text-muted-foreground">{s.committeeName}</span>
          <span className="text-sm">{formatInstant(s.scheduledAt, i18n.language)}</span>
          <span className="text-sm text-muted-foreground">{t(`sessions.kind.${s.kind}`)}</span>
          {s.agendaCount !== undefined && <span className="text-sm">{t('sessions.agendaCount', { count: s.agendaCount })}</span>}
          {s.status === 'PLANNED' && <CountdownChip scheduledAt={s.scheduledAt} className="ml-auto" />}
        </Link>
      </Card>
    </li>
  );
}
