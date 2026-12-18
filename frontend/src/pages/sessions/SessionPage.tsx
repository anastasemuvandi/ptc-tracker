import * as React from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { ArrowRightLeft, CheckCircle2, ChevronRight, Clock, FileDown, FileText, Plus, Trash2, WifiOff } from 'lucide-react';
import { sessions, files, decisions, requests } from '@/api/endpoints';
import type { AttendanceStatus, ItemType, SessionDetail } from '@/api/types';
import { submitQueueable } from '@/lib/outbox';
import { CancelSessionDialog } from './CancelSessionDialog';
import { MoveAgendaItemDialog } from './MoveAgendaItemDialog';
import { PostponeDialog, movable } from './PostponeDialog';
import { liveQuorum } from '@/lib/quorum';
import { countdown, formatDate, formatInstant, todayKigali } from '@/lib/time';
import { useErrorText } from '@/hooks/useErrorText';
import { useMutate } from '@/hooks/useMutate';
import { useNow } from '@/hooks/useNow';
import { useOnline } from '@/hooks/useOnline';
import { useSession } from '@/hooks/useSession';
import { ItemTypeBadge, PageHeader, QueryState, StatusBadge } from '@/components/app/common';
import { QuorumIndicator } from '@/components/domain/QuorumIndicator';
import { AttendanceToggle } from '@/components/domain/AttendanceToggle';
import { ActivityChecklist, ActivityList, ActivityPicker, CarryOverCard, activityProgress } from '@/components/domain/AgendaActivities';
import { FileDocumentLinks } from '@/components/domain/FileDocuments';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useConfig } from '@/lib/config';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { SimpleSelect } from '@/components/ui/select';
import { Textarea } from '@/components/ui/textarea';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { toast } from '@/components/ui/toast';

const ITEM_TYPES: ItemType[] = ['A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I'];

export function SessionPage() {
  const { id = '' } = useParams();
  const q = useQuery({ queryKey: ['session', id], queryFn: () => sessions.get(id), refetchInterval: 20_000 });
  return <QueryState query={q}>{(d) => <SessionView detail={d} />}</QueryState>;
}

function SessionView({ detail }: { detail: SessionDetail }) {
  const { t, i18n } = useTranslation();
  const errorText = useErrorText();
  const qc = useQueryClient();
  const online = useOnline();
  const { me, actsAsChair, secretarial } = useSession();
  const { session, agenda, members, myRole } = detail;
  const isOfficer = !!myRole && myRole !== 'MEMBER';
  // Officer acts are the Chairperson's (or their delegate's); the Secretary keeps attendance, agenda and activities.
  const canChair = actsAsChair(session.committeeId);
  const canRecord = secretarial(session.committeeId);
  const checkInOpen = session.status === 'IN_PROGRESS';
  // Marks recorded on this device (possibly still queued offline) overlay the server state.
  const [localMarks, setLocalMarks] = React.useState<Record<string, AttendanceStatus>>({});
  const [addOpen, setAddOpen] = React.useState(false);

  const markFor = (membershipId: string) => localMarks[membershipId] ?? members.find((m) => m.membershipId === membershipId)?.attendance?.status ?? null;
  const present = members.filter((m) => markFor(m.membershipId) === 'PRESENT').length;
  const quorum = liveQuorum(detail.quorum, present);

  // Officers record absences (PUT); a member records their own presence by checking in (POST).
  const mark = async (membershipId: string, name: string, status: AttendanceStatus) => {
    setLocalMarks((s) => ({ ...s, [membershipId]: status }));
    const base = members.find((m) => m.membershipId === membershipId)?.attendance?.version;
    const clientRecordedAt = new Date().toISOString();
    const label = `${session.sessionNumber} · ${name}`;
    try {
      const r = status === 'PRESENT'
        ? await submitQueueable('attendance', 'POST', `/api/sessions/${session.id}/check-in`, { clientRecordedAt, baseVersion: base }, label)
        : await submitQueueable('attendance', 'PUT', `/api/sessions/${session.id}/attendance/${membershipId}`, { status, clientRecordedAt, baseVersion: base }, label);
      if (r.queued) toast({ title: t('offline.attendanceQueued'), tone: 'warning' });
      else void qc.invalidateQueries({ queryKey: ['session', session.id] });
    } catch (e) {
      setLocalMarks((s) => {
        const copy = { ...s };
        delete copy[membershipId];
        return copy;
      });
      toast({ title: t('common.actionFailed'), description: errorText(e), tone: 'destructive' });
    }
  };

  const [cancelOpen, setCancelOpen] = React.useState(false);
  const [postponeOpen, setPostponeOpen] = React.useState(false);
  const [moving, setMoving] = React.useState<SessionDetail['agenda'][number] | null>(null);
  const setStatus = useMutate((status: string) => sessions.setStatus(session.id, status), { invalidate: [['session', session.id]] });
  const [openEarly, setOpenEarly] = React.useState(false);
  const [earlyReason, setEarlyReason] = React.useState('');
  const openNow = useMutate(() => sessions.setStatus(session.id, 'IN_PROGRESS', earlyReason.trim() || undefined), {
    invalidate: [['session', session.id]],
    onSuccess: () => setOpenEarly(false),
  });
  const beforeStart = new Date(session.scheduledAt).getTime() > Date.now();
  // Opening early is possible only on the session's day (Kigali).
  const sessionDay = todayKigali() === todayKigali(new Date(session.scheduledAt));
  const removeItem = useMutate((itemId: string) => sessions.removeAgendaItem(session.id, itemId), { invalidate: [['session', session.id]] });
  const progress = activityProgress(agenda);
  const open = session.status === 'PLANNED' || session.status === 'IN_PROGRESS';

  return (
    <div className="mx-auto max-w-3xl">
      <PageHeader
        title={<span>{t('sessions.session')} {session.sessionNumber}</span>}
        subtitle={`${detail.committee.name} · ${formatInstant(session.scheduledAt, i18n.language)}${session.location ? ` · ${session.location}` : ''}`}
        actions={<>
          <StatusBadge ns="sessions.status" value={session.status} />
          <Badge variant="outline">{t(`sessions.kind.${session.kind}`)}</Badge>
        </>}
      />
      {session.shortNotice && (
        <Alert variant="warning" className="mb-3">
          <AlertDescription>{t('sessions.convenedShortNotice', { reason: session.shortNoticeReason ?? '' })}</AlertDescription>
        </Alert>
      )}

      {session.earlyOpenReason && (
        <Alert className="mb-3">
          <AlertDescription>{t('sessions.openEarly.opened', { reason: session.earlyOpenReason })}</AlertDescription>
        </Alert>
      )}

      {session.status === 'PLANNED' && <StartCountdown scheduledAt={session.scheduledAt} />}

      <div className="sticky top-14 z-20 -mx-3 mb-4 bg-background/95 px-3 py-2 backdrop-blur sm:static sm:mx-0 sm:p-0">
        <QuorumIndicator quorum={quorum} />
      </div>

      {canRecord && open && <CarryOverCard detail={detail} />}

      {/* Agenda ---------------------------------------------------------- */}
      <Card className="mb-4">
        <CardHeader className="flex-row items-center justify-between space-y-0">
          <div>
            <CardTitle>{t('sessions.agenda')}</CardTitle>
            {progress.total > 0 && <p className="text-sm text-muted-foreground">{t('activity.progress', { done: progress.done, total: progress.total })}</p>}
          </div>
          {canRecord && session.status !== 'HELD' && session.status !== 'CANCELLED' && (
            <Button size="sm" onClick={() => setAddOpen(true)}><Plus className="h-4 w-4" aria-hidden />{t('sessions.addItem')}</Button>
          )}
        </CardHeader>
        <CardContent>
          {agenda.length === 0 && <p className="text-sm text-muted-foreground">{t('sessions.noAgenda')}</p>}
          <ol className="grid gap-2">
            {[...agenda].sort((a, b) => a.position - b.position).map((item) => (
              <li key={item.id} className="min-w-0 rounded-md border">
                <div className="flex min-w-0 items-stretch gap-1">
                <Link to={item.itemType === 'I' ? '#' : `/sessions/${session.id}/items/${item.id}`}
                  className="flex min-h-[56px] min-w-0 flex-1 items-center gap-3 p-3 hover:bg-muted"
                  onClick={(e) => item.itemType === 'I' && e.preventDefault()}>
                  <span className="w-6 text-sm text-muted-foreground">{item.position}.</span>
                  <ItemTypeBadge type={item.itemType} />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-medium">
                      {item.itemType === 'I' ? t(`agenda.adminKind.${item.adminKind}`) : `${item.fileNumber} — ${item.title ?? ''}`}
                    </span>
                    <span className="block text-xs text-muted-foreground">{t(`itemType.${item.itemType}`)}</span>
                  </span>
                  {item.status === 'DEFERRED' && <Badge variant="outline">{t('sessions.moveItem.moved')}</Badge>}
                  {item.decisionStatus && <StatusBadge ns="decision.status" value={item.decisionStatus} />}
                  {item.itemType !== 'I' && <ChevronRight className="h-4 w-4 text-muted-foreground" aria-hidden />}
                </Link>
                {canChair && open && movable(item) && (
                  <Button variant="ghost" size="icon" className="h-auto" aria-label={t('sessions.moveItem.action')}
                    title={t('sessions.moveItem.action')} onClick={() => setMoving(item)}>
                    <ArrowRightLeft className="h-4 w-4" aria-hidden />
                  </Button>
                )}
                {canRecord && session.status === 'PLANNED' && (
                  <Button variant="ghost" size="icon" className="h-auto" aria-label={t('sessions.removeItem')}
                    onClick={() => removeItem.mutate(item.id)}>
                    <Trash2 className="h-4 w-4" aria-hidden />
                  </Button>
                )}
                </div>
                <ActivityList sessionId={session.id} item={item} canRecord={canRecord && session.status === 'IN_PROGRESS'}
                  canWriteMinutes={canRecord && (session.status === 'IN_PROGRESS' || session.status === 'HELD')} />
                {item.fileId && <FileDocumentLinks fileId={item.fileId} />}
              </li>
            ))}
          </ol>
        </CardContent>
      </Card>

      <Dialog open={openEarly} onOpenChange={(o) => !o && setOpenEarly(false)}>
        <DialogContent closeLabel={t('common.close')}>
          <DialogHeader>
            <DialogTitle>{t('sessions.openEarly.title')}</DialogTitle>
            <DialogDescription>
              {t('sessions.openEarly.help', { when: formatInstant(session.scheduledAt, i18n.language) })}
            </DialogDescription>
          </DialogHeader>
          <Field id="early-reason" label={t('sessions.openEarly.reason')} required>
            <Textarea id="early-reason" value={earlyReason} onChange={(e) => setEarlyReason(e.target.value)} />
          </Field>
          <DialogFooter>
            <Button variant="outline" onClick={() => setOpenEarly(false)}>{t('common.close')}</Button>
            <Button disabled={!earlyReason.trim() || openNow.isPending} onClick={() => openNow.mutate(undefined)}>
              {t('sessions.openEarly.submit')}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {postponeOpen && <PostponeDialog detail={detail} onClose={() => setPostponeOpen(false)} />}
      {moving && <MoveAgendaItemDialog session={session} item={moving} onClose={() => setMoving(null)} />}

      {/* Attendance ------------------------------------------------------ */}
      <Card className="mb-4">
        <CardHeader>
          <CardTitle>{t('attendance.title')}</CardTitle>
          <p className="text-sm text-muted-foreground">{t('attendance.selfCheckInHelp')}</p>
          {!online && myRole && (
            <p className="flex items-center gap-2 text-sm text-muted-foreground"><WifiOff className="h-4 w-4" aria-hidden />{t('offline.attendanceAllowed')}</p>
          )}
        </CardHeader>
        <CardContent className="grid gap-4">
          {members.map((m) => {
            const status = markFor(m.membershipId);
            const mine = !!me && m.userId === me.id;
            const unnotified = m.unnotifiedAbsence ?? (!!status && status !== 'PRESENT' && !m.apology?.timely);
            return (
              <div key={m.membershipId} className="grid gap-2 border-b pb-4 last:border-0 last:pb-0">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-medium">{m.fullName}</span>
                  <span className="text-xs text-muted-foreground">{t(`committee.role.${m.role}`)}</span>
                  {m.apology && (
                    <Badge variant={m.apology.timely ? 'secondary' : 'warning'}>
                      {m.apology.timely ? t('attendance.apologyReceived') : t('attendance.apologyLate')}
                    </Badge>
                  )}
                  {unnotified && <Badge variant="destructive">{t('attendance.unnotified')}</Badge>}
                </div>
                {m.apology && <p className="text-sm text-muted-foreground">“{m.apology.reason}”</p>}
                <div className="flex flex-wrap items-center gap-2">
                  {status === 'PRESENT' ? (
                    <Badge variant="success"><CheckCircle2 className="mr-1 h-3.5 w-3.5" aria-hidden />{t('attendance.status.PRESENT')}</Badge>
                  ) : (
                    <span className="text-sm">{status ? t(`attendance.status.${status}`) : t('attendance.notRecorded')}</span>
                  )}
                  {mine && checkInOpen && status !== 'PRESENT' && (
                    <Button size="lg" className="bg-success text-success-foreground hover:bg-success/90"
                      onClick={() => void mark(m.membershipId, m.fullName, 'PRESENT')}>
                      <CheckCircle2 className="h-4 w-4" aria-hidden />{t('attendance.checkIn')}
                    </Button>
                  )}
                </div>
                {canRecord && (
                  <AttendanceToggle name={m.fullName} value={status} disabled={session.status === 'CANCELLED'}
                    onChange={(s) => void mark(m.membershipId, m.fullName, s)} />
                )}
              </div>
            );
          })}
        </CardContent>
      </Card>

      {myRole && session.status === 'PLANNED' && <ApologyCard detail={detail} />}

      {isOfficer && (
        <Card>
          <CardHeader><CardTitle>{t('sessions.manage')}</CardTitle></CardHeader>
          <CardContent className="flex flex-wrap gap-2">
            {session.status === 'PLANNED' && (
              <p className="w-full text-sm text-muted-foreground">
                {t('sessions.opensAutomatically', { when: formatInstant(session.scheduledAt, i18n.language) })}
              </p>
            )}
            {!canChair && <p className="w-full text-sm text-muted-foreground">{t('delegation.notActing')}</p>}
            {canChair && session.status === 'PLANNED' && beforeStart && !sessionDay && (
              <p className="w-full text-sm text-muted-foreground">{t('sessions.openEarly.onlyOnDay', { date: formatDate(todayKigali(new Date(session.scheduledAt)), i18n.language) })}</p>
            )}
            {canChair && session.status === 'PLANNED' && (!beforeStart || sessionDay) && (
              <Button disabled={openNow.isPending} onClick={() => (beforeStart ? setOpenEarly(true) : openNow.mutate(undefined))}>
                {t('sessions.open')}
              </Button>
            )}
            {canChair && session.status === 'IN_PROGRESS' && <Button disabled={progress.planned > 0} onClick={() => setStatus.mutate('HELD')}>{t('sessions.close')}</Button>}
            {canChair && session.status === 'IN_PROGRESS' && progress.planned > 0 && (
              <p className="w-full text-sm text-muted-foreground">{t('activity.recordBeforeClosing', { count: progress.planned })}</p>
            )}
            {canChair && open && agenda.some(movable) && (
              <Button variant="outline" onClick={() => setPostponeOpen(true)}>{t('sessions.postpone.action')}</Button>
            )}
            {canChair && session.status === 'PLANNED' && (
              <Button variant="outline" onClick={() => setCancelOpen(true)}>{t('sessions.cancel')}</Button>
            )}
            <Button variant="outline" asChild><Link to={`/sessions/${session.id}/minutes`}><FileText className="h-4 w-4" aria-hidden />{t('minutes.title')}</Link></Button>
            <Button variant="outline" onClick={() => void decisions.exportDeclarations(session.id).catch((e) => toast({ title: errorText(e), tone: 'destructive' }))}>
              <FileDown className="h-4 w-4" aria-hidden />{t('coi.export')}
            </Button>
          </CardContent>
        </Card>
      )}
      {!isOfficer && (
        <div className="mt-2"><Button variant="outline" asChild><Link to={`/sessions/${session.id}/minutes`}>{t('minutes.title')}</Link></Button></div>
      )}

      <SignedMinutesCard detail={detail} />

      {canChair && cancelOpen && <CancelSessionDialog detail={detail} open={cancelOpen} onClose={() => setCancelOpen(false)} />}
      {canRecord && <AddAgendaItemDialog open={addOpen} onOpenChange={setAddOpen} detail={detail} />}
    </div>
  );
}

export function ApologyCard({ detail }: { detail: SessionDetail }) {
  const { t, i18n } = useTranslation();
  const errorText = useErrorText();
  const [kind, setKind] = React.useState<'ABSENT_WITH_PERMISSION' | 'ON_LEAVE'>('ABSENT_WITH_PERMISSION');
  const [reason, setReason] = React.useState('');
  const [sent, setSent] = React.useState(false);
  const qc = useQueryClient();
  if (detail.myApology) {
    return (
      <Alert variant="info" className="mb-4">
        <AlertDescription>{t('attendance.yourApology', { at: formatInstant(detail.myApology.submittedAt, i18n.language) })}</AlertDescription>
      </Alert>
    );
  }
  return (
    <Card className="mb-4">
      <CardHeader>
        <CardTitle>{t('attendance.sendApology')}</CardTitle>
        <p className="text-sm text-muted-foreground">{t('attendance.apologyHelp')}</p>
      </CardHeader>
      <CardContent>
        {sent ? <p className="text-sm">{t('attendance.apologySent')}</p> : (
          <form className="grid gap-3" onSubmit={async (e) => {
            e.preventDefault();
            try {
              const r = await submitQueueable('apology', 'POST', `/api/sessions/${detail.session.id}/apologies`,
                { kind, reason, clientRecordedAt: new Date().toISOString() }, `${detail.session.sessionNumber} · ${t('attendance.apology')}`);
              setSent(true);
              toast({ title: r.queued ? t('offline.apologyQueued') : t('attendance.apologySent'), tone: r.queued ? 'warning' : 'success' });
              if (!r.queued) void qc.invalidateQueries({ queryKey: ['session', detail.session.id] });
            } catch (err) {
              toast({ title: t('common.actionFailed'), description: errorText(err), tone: 'destructive' });
            }
          }}>
            <Field id="apology-kind" label={t('attendance.apologyKind')}>
              <SimpleSelect id="apology-kind" value={kind} onChange={(v) => setKind(v as typeof kind)}
                options={(['ABSENT_WITH_PERMISSION', 'ON_LEAVE'] as const).map((k) => ({ value: k, label: t(`attendance.status.${k}`) }))} />
            </Field>
            <Field id="apology-reason" label={t('attendance.reason')} required>
              <Textarea id="apology-reason" value={reason} onChange={(e) => setReason(e.target.value)} required />
            </Field>
            <Button type="submit" size="lg">{t('attendance.sendApology')}</Button>
          </form>
        )}
      </CardContent>
    </Card>
  );
}

function AddAgendaItemDialog({ open, onOpenChange, detail }: { open: boolean; onOpenChange: (o: boolean) => void; detail: SessionDetail }) {
  const { t } = useTranslation();
  const [itemType, setItemType] = React.useState<ItemType>('A');
  const [fileId, setFileId] = React.useState('');
  const [adminKind, setAdminKind] = React.useState('ADOPT_MINUTES');
  const [adminNote, setAdminNote] = React.useState('');
  const [activities, setActivities] = React.useState<string[]>([]);
  const [source, setSource] = React.useState<'normal' | 'request'>('normal');
  const submitted = useQuery({ queryKey: ['requests', 'inbox', 'SUBMITTED'], queryFn: () => requests.inbox('SUBMITTED'), enabled: open });
  const waiting = (submitted.data ?? []).filter((r) => !r.committeeId || r.committeeId === detail.committee.id).length;
  const fileList = useQuery({
    queryKey: ['files', { committeeId: detail.committee.id, type: itemType }],
    queryFn: () => files.list({ committeeId: detail.committee.id, type: itemType }),
    enabled: open && itemType !== 'I',
  });
  const add = useMutate(
    () => sessions.addAgendaItem(detail.session.id, itemType === 'I'
      ? { itemType, adminKind, adminNote: adminNote || undefined }
      : { itemType, fileId, activities }),
    { invalidate: [['session', detail.session.id]], onSuccess: () => { onOpenChange(false); setFileId(''); setActivities([]); }, success: t('sessions.itemAdded') },
  );
  const candidates = (fileList.data ?? []).filter((f) => !['CLOSED'].includes(f.stage));
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader>
          <DialogTitle>{t('sessions.addItem')}</DialogTitle>
          <DialogDescription>{t('agenda.scopeNotice')}</DialogDescription>
        </DialogHeader>
        <Tabs value={source} onValueChange={(v) => setSource(v as 'normal' | 'request')}>
          <TabsList className="mb-3 grid w-full grid-cols-2">
            <TabsTrigger value="normal">{t('agenda.sourceNormal')}</TabsTrigger>
            <TabsTrigger value="request">
              {t('agenda.sourceRequest')}{waiting > 0 && <Badge variant="warning" className="ml-2">{waiting}</Badge>}
            </TabsTrigger>
          </TabsList>
          <TabsContent value="request">
            <FromRequestForm detail={detail} onDone={() => onOpenChange(false)} onCancel={() => onOpenChange(false)} />
          </TabsContent>
          <TabsContent value="normal">
        <div className="grid gap-4">
          <Field id="item-type" label={t('agenda.itemType')}>
            <SimpleSelect id="item-type" value={itemType} onChange={(v) => { setItemType(v as ItemType); setFileId(''); }}
              options={ITEM_TYPES.map((x) => ({ value: x, label: `${x} — ${t(`itemType.${x}`)}` }))} />
          </Field>
          <p className="text-xs text-muted-foreground">{t(`itemTypeHelp.${itemType}`)}</p>
          {itemType === 'I' ? (
            <>
              <Field id="admin-kind" label={t('agenda.adminKindLabel')}>
                <SimpleSelect id="admin-kind" value={adminKind} onChange={setAdminKind}
                  options={['ADOPT_MINUTES', 'WORK_PLANNING', 'MEMBER_INDUCTION'].map((k) => ({ value: k, label: t(`agenda.adminKind.${k}`) }))} />
              </Field>
              <Field id="admin-note" label={t('common.note')}>
                <Textarea id="admin-note" value={adminNote} onChange={(e) => setAdminNote(e.target.value)} />
              </Field>
              <Alert variant="info"><AlertDescription>{t('agenda.adminNoRecommendation')}</AlertDescription></Alert>
            </>
          ) : (
            <Field id="file" label={t('common.file')} hint={candidates.length === 0 ? t('agenda.noFilesOfType') : undefined}>
              <SimpleSelect id="file" value={fileId} onChange={setFileId} placeholder={t('agenda.chooseFile')}
                disabled={candidates.length === 0}
                options={candidates.map((f) => ({ value: f.id, label: `${f.fileNumber} — ${f.title}` }))} />
              {candidates.length === 0 && !fileList.isLoading && itemType !== 'D' && (
                <Link className="mt-2 inline-flex items-center gap-1 text-sm font-medium text-primary underline-offset-4 hover:underline"
                  to={`/files/new?committeeId=${encodeURIComponent(detail.committee.id)}&type=${itemType}`}>
                  <Plus className="h-4 w-4" aria-hidden />{t('agenda.registerFile')}
                </Link>
              )}
            </Field>
          )}
          {itemType !== 'I' && fileId && <ActivityPicker sessionId={detail.session.id} fileId={fileId} value={activities} onChange={setActivities} />}
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>{t('common.cancel')}</Button>
          <Button disabled={add.isPending || (itemType !== 'I' && (!fileId || activities.length === 0))} onClick={() => add.mutate(undefined)}>{t('sessions.addItem')}</Button>
        </DialogFooter>
          </TabsContent>
        </Tabs>
      </DialogContent>
    </Dialog>
  );
}

/**
 * A submitted request goes on the agenda in one step: it is accepted as a
 * file of this session's committee and tabled with the chosen activities.
 */
function FromRequestForm({ detail, onDone, onCancel }: { detail: SessionDetail; onDone: () => void; onCancel: () => void }) {
  const { t } = useTranslation();
  const cfg = useConfig();
  const submitted = useQuery({
    queryKey: ['requests', 'inbox', 'SUBMITTED'], queryFn: () => requests.inbox('SUBMITTED'),
    select: (list) => list.filter((r) => !r.committeeId || r.committeeId === detail.committee.id),
  });
  const [requestId, setRequestId] = React.useState('');
  const [activities, setActivities] = React.useState<string[]>([]);
  const chosen = (submitted.data ?? []).find((r) => r.id === requestId);
  const allowed = chosen ? ((cfg.data?.values['agenda.activities'] as Record<string, string[]> | undefined)?.[chosen.itemType] ?? []) : [];
  React.useEffect(() => {
    setActivities(allowed);
    // Reset when another request is chosen.
  }, [requestId, cfg.data]);
  const schedule = useMutate(() => requests.schedule(requestId, { sessionId: detail.session.id, activities }), {
    invalidate: [['session', detail.session.id], ['requests'], ['files']],
    onSuccess: () => { setRequestId(''); onDone(); }, success: t('agenda.requestScheduled'),
  });
  if (submitted.isLoading) return null;
  if ((submitted.data ?? []).length === 0) {
    return (
      <div className="grid gap-3">
        <p className="text-sm text-muted-foreground">{t('agenda.noSubmittedRequests')}</p>
        <DialogFooter><Button variant="outline" onClick={onCancel}>{t('common.close')}</Button></DialogFooter>
      </div>
    );
  }
  return (
    <div className="grid gap-4">
      <Field id="req" label={t('agenda.chooseRequest')} hint={t('agenda.fromRequestHelp', { committee: detail.committee.name })}>
        <SimpleSelect id="req" value={requestId} onChange={setRequestId} placeholder={t('common.choose')}
          options={(submitted.data ?? []).map((r) => ({ value: r.id, label: `${r.requestNumber} — ${r.itemType} — ${r.title} (${r.requesterName})` }))} />
      </Field>
      {chosen && (
        <p className="text-sm">
          <ItemTypeBadge type={chosen.itemType} /> {t(`itemType.${chosen.itemType}`)} · {t('agenda.requestDocuments', { count: chosen.documentCount })}
          {chosen.contractRef && ` · ${chosen.contractRef}`} ·{' '}
          <Link className="text-primary underline" to={`/requests/${chosen.id}`} target="_blank" rel="noreferrer">{t('requests.openRequest')}</Link>
        </p>
      )}
      {chosen && <ActivityChecklist allowed={allowed} outstanding={allowed} value={activities} onChange={setActivities} />}
      <DialogFooter>
        <Button variant="outline" onClick={onCancel}>{t('common.cancel')}</Button>
        <Button disabled={!chosen || activities.length === 0 || schedule.isPending}
          onClick={() => schedule.mutate(undefined)}>{t('agenda.acceptAndAdd')}</Button>
      </DialogFooter>
    </div>
  );
}

/** Live time left before a planned session's scheduled start; once it has passed, how late the opening is. */
function StartCountdown({ scheduledAt }: { scheduledAt: string }) {
  const { t } = useTranslation();
  const c = countdown(scheduledAt, useNow());
  const units: [number, string][] = [[c.days, 'days'], [c.hours, 'hours'], [c.minutes, 'minutes'], [c.seconds, 'seconds']];
  return (
    <div className={`mb-3 flex flex-wrap items-center gap-3 rounded-lg border px-4 py-3 ${c.past ? 'border-warning bg-warning/10' : 'bg-card'}`}
      role="timer" aria-live="off">
      <Clock className={`h-5 w-5 shrink-0 ${c.past ? 'text-warning-foreground' : 'text-primary'}`} aria-hidden />
      <p className="flex-1 text-sm font-medium">{t(c.past ? 'sessions.countdown.late' : 'sessions.countdown.startsIn')}</p>
      <ol className="flex gap-2">
        {units.map(([n, unit]) => (
          <li key={unit} className="min-w-[3.25rem] rounded-md bg-muted px-2 py-1 text-center">
            <span className="block text-xl font-semibold tabular-nums">{String(n).padStart(2, '0')}</span>
            <span className="block text-[11px] text-muted-foreground">{t(`sessions.countdown.${unit}`)}</span>
          </li>
        ))}
      </ol>
    </div>
  );
}

/** Signed minutes attached for this session's decisions, as sent (or to be sent) to the requesters. */
function SignedMinutesCard({ detail }: { detail: SessionDetail }) {
  const { t, i18n } = useTranslation();
  const errorText = useErrorText();
  const list = detail.signedMinutes ?? [];
  if (list.length === 0) return null;
  return (
    <Card className="mt-4">
      <CardHeader><CardTitle>{t('requests.minutes.label')}</CardTitle></CardHeader>
      <CardContent>
        <ul className="grid gap-2 text-sm">
          {list.map((m) => (
            <li key={m.id} className="flex flex-wrap items-center gap-x-2">
              <button type="button" className="inline-flex items-center gap-1 text-primary underline-offset-4 hover:underline"
                onClick={() => void requests.downloadFileMinutes(m.fileId, m).catch((e) => toast({ title: errorText(e), tone: 'destructive' }))}>
                <FileText className="h-4 w-4" aria-hidden />{m.fileName}
              </button>
              <span className="text-xs text-muted-foreground">
                {m.fileNumber && <Link className="text-primary underline-offset-2 hover:underline" to={`/files/${m.fileId}`}>{m.fileNumber}</Link>}
                {' · '}{m.requestNumber}
                {' · '}{m.sentAt
                  ? t('requests.minutes.sentOn', { date: formatInstant(m.sentAt, i18n.language) })
                  : t('requests.minutes.notSent', { name: m.uploadedByName ?? '' })}
              </span>
            </li>
          ))}
        </ul>
      </CardContent>
    </Card>
  );
}
