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

export function SessionsPage() {
  const { me, hasRole } = useSession();
  // The CBM and read-only users sit on no committee but read them all: they choose a committee first.
  const pickCommittee = (me?.committees ?? []).length === 0 && hasRole('CBM', 'READ_ONLY');
  return pickCommittee ? <CommitteeSessions /> : <MySessions />;
}

/** Committee members and officers: the sessions of their own committee(s). */
function MySessions() {
  const { t } = useTranslation();
  const { me, isOfficerAnywhere } = useSession();
  const [committeeId, setCommitteeId] = React.useState('');
  const q = useQuery({ queryKey: ['sessions', committeeId], queryFn: () => sessions.list({ committeeId: committeeId || undefined }) });
  const committees = me?.committees ?? [];
  return (
    <div>
      <PageHeader
        title={t('sessions.title')}
        actions={isOfficerAnywhere && (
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
            options={committees.map((c) => ({ value: c.committeeId, label: `${c.code} — ${c.name}` }))}
          />
        </div>
      )}
      <QueryState query={q} empty={(d) => d.length === 0}>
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
              {[...list].sort((a, b) => (a.status === b.status ? a.code.localeCompare(b.code) : a.status === 'ACTIVE' ? -1 : 1)).map((c) => (
                <li key={c.id}>
                  <Card className="h-full hover:border-primary">
                    <button type="button" className="block h-full w-full text-left" onClick={() => setParams({ committee: c.id })}>
                      <CardContent className="grid gap-1 pt-4">
                        <span className="flex items-center gap-2">
                          <span className="font-semibold">{c.code} — {c.name}</span>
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
      <PageHeader title={chosen ? `${t('sessions.title')} — ${chosen.code}` : t('sessions.title')} subtitle={chosen?.name} />
      <QueryState query={q} empty={(d) => d.length === 0}>
        {(list) => <SessionList list={list} />}
      </QueryState>
    </div>
  );
}

/** Groups in this order; within a group, the most relevant first (sooner planned, latest held). */
const GROUPS: { status: SessionRow['status']; order: 'asc' | 'desc' }[] = [
  { status: 'IN_PROGRESS', order: 'asc' },
  { status: 'HELD', order: 'desc' },
  { status: 'PLANNED', order: 'asc' },
  { status: 'CANCELLED', order: 'desc' },
];

/** Sessions grouped by status: in progress, held, planned (then cancelled). */
function SessionList({ list }: { list: SessionRow[] }) {
  const { t } = useTranslation();
  return (
    <div className="grid gap-6">
      {GROUPS.map(({ status, order }) => {
        const rows = list.filter((s) => s.status === status)
          .sort((a, b) => (order === 'asc' ? 1 : -1) * a.scheduledAt.localeCompare(b.scheduledAt));
        if (rows.length === 0) return null;
        const id = `sessions-${status.toLowerCase()}`;
        return (
          <section key={status} aria-labelledby={id}>
            <h2 id={id} className="mb-2 flex items-center gap-2 text-lg font-semibold">
              {t(`sessions.status.${status}`)}
              <span className="rounded-full bg-muted px-2 text-sm font-medium text-muted-foreground">{rows.length}</span>
            </h2>
            <ul className="grid gap-2">{rows.map((s) => <SessionItem key={s.id} s={s} />)}</ul>
          </section>
        );
      })}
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
          <span className="text-sm text-muted-foreground">{s.committeeCode}</span>
          <span className="text-sm">{formatInstant(s.scheduledAt, i18n.language)}</span>
          <span className="text-sm text-muted-foreground">{t(`sessions.kind.${s.kind}`)}</span>
          {s.agendaCount !== undefined && <span className="text-sm">{t('sessions.agendaCount', { count: s.agendaCount })}</span>}
        </Link>
      </Card>
    </li>
  );
}
