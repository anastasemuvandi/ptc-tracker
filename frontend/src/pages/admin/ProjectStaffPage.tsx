import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { UserPlus } from 'lucide-react';
import { identity } from '@/api/endpoints';
import type { Locale, UserRow } from '@/api/types';
import { useMutate } from '@/hooks/useMutate';
import { PageHeader, QueryState, StatusBadge } from '@/components/app/common';
import { Card } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { SimpleSelect } from '@/components/ui/select';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import {
  AccessPeriod, RequesterAccessFields, accessState, draftComplete, draftOf, draftToInput, type AccessDraft,
} from './requesterAccess';
import { requesterFields } from './UsersPage';
import { agencyName, useFinancingAgencies } from '@/pages/contracts/FinancingAgencies';

const isRequester = (u: UserRow) => u.roles.includes('REQUESTER') || u.requesterCategory !== null;
const hasAccess = (u: UserRow) => u.roles.includes('REQUESTER') && u.status !== 'DISABLED';

/**
 * Project staff: the consultants (Project Manager, Procurement Specialist, Procurement Officer)
 * and, where no PM consultant is available, employees acting as PM, who send
 * requests to the PTC. The Chief Budget Manager alone registers them, with their
 * position and an access period.
 */
export function ProjectStaffPage() {
  const { t } = useTranslation();
  const q = useQuery({ queryKey: ['users'], queryFn: identity.users });
  const fa = useFinancingAgencies();
  const [registerOpen, setRegisterOpen] = React.useState(false);
  const [editing, setEditing] = React.useState<UserRow | null>(null);
  return (
    <div>
      <PageHeader title={t('requesters.title')} subtitle={t('requesters.subtitle')}
        actions={<Button onClick={() => setRegisterOpen(true)}><UserPlus className="h-4 w-4" aria-hidden />{t('requesters.register')}</Button>} />
      <QueryState query={q} empty={(d) => !d.some(isRequester)}>
        {(all) => (
          <Card>
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t('common.name')}</TableHead>
                  <TableHead>{t('auth.email')}</TableHead>
                  <TableHead>{t('requesters.position')}</TableHead>
                  <TableHead>{t('contracts.financingAgency')}</TableHead>
                  <TableHead>{t('users.jobTitle')}</TableHead>
                  <TableHead>{t('requesters.period')}</TableHead>
                  <TableHead>{t('requesters.access')}</TableHead>
                  <TableHead>{t('common.status')}</TableHead>
                  <TableHead />
                </TableRow>
              </TableHeader>
              <TableBody>
                {all.filter(isRequester).map((u) => {
                  const state = accessState(u);
                  return (
                    <TableRow key={u.id}>
                      <TableCell className="font-medium">{u.fullName}</TableCell>
                      <TableCell>{u.email}</TableCell>
                      <TableCell>{u.requesterPosition ? (fa.data?.find((a) => a.code === u.financingAgency)?.employeesOnly
                        ? t('requesters.employeePosition', { position: t(`requesters.positions.${u.requesterPosition}`) })
                        : t(`requesters.positions.${u.requesterPosition}`)) : <Badge variant="warning">{t('requesters.noPosition')}</Badge>}</TableCell>
                      <TableCell>{u.financingAgency ? agencyName(fa.data, u.financingAgency) : <Badge variant="warning">{t('requesters.noAgency')}</Badge>}</TableCell>
                      <TableCell>{u.jobTitle ?? '—'}</TableCell>
                      <TableCell><AccessPeriod user={u} /></TableCell>
                      <TableCell>
                        {state && <Badge variant={state === 'ENDED' ? 'destructive' : state === 'NOT_STARTED' ? 'secondary' : 'success'}>
                          {t(`requesters.state.${state}`)}</Badge>}
                      </TableCell>
                      <TableCell><StatusBadge ns="users.status" value={u.status} /></TableCell>
                      <TableCell><Button size="sm" variant="outline" onClick={() => setEditing(u)}>{t('common.manage')}</Button></TableCell>
                    </TableRow>
                  );
                })}
              </TableBody>
            </Table>
          </Card>
        )}
      </QueryState>
      {registerOpen && <RegisterDialog users={q.data ?? []} onClose={() => setRegisterOpen(false)} />}
      {editing && <ManageRequesterDialog user={editing} onClose={() => setEditing(null)} />}
    </div>
  );
}

/** Registers a new person by invitation, or gives an existing account of the institution request access. */
function RegisterDialog({ users, onClose }: { users: UserRow[]; onClose: () => void }) {
  const { t } = useTranslation();
  const [f, setF] = React.useState({ email: '', fullName: '', jobTitle: '', locale: 'en' as Locale });
  const [access, setAccess] = React.useState<AccessDraft>(draftOf());
  const existing = users.find((u) => u.email.toLowerCase() === f.email.trim().toLowerCase());
  const alreadyRequester = existing ? hasAccess(existing) : false;
  const invite = useMutate(() => identity.invite({
    email: f.email.trim(), fullName: f.fullName.trim(), jobTitle: f.jobTitle || undefined, locale: f.locale,
    procurementOfficer: false, roles: ['REQUESTER'], ...requesterFields(access),
  }), { invalidate: [['users']], onSuccess: onClose, success: t('users.invited') });
  const grant = useMutate(() => identity.grantRequester(existing!.id, draftToInput(access)),
    { invalidate: [['users']], onSuccess: onClose, success: t('requesters.granted') });
  const pending = invite.isPending || grant.isPending;
  const ready = draftComplete(access) && !!f.email && (existing ? !alreadyRequester : !!f.fullName);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent closeLabel={t('common.close')}>
        <DialogHeader><DialogTitle>{t('requesters.register')}</DialogTitle><DialogDescription>{t('requesters.registerHelp')}</DialogDescription></DialogHeader>
        <div className="grid gap-3">
          <Field id="rq-email" label={t('auth.email')} required>
            <Input id="rq-email" type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} />
          </Field>
          {existing ? (
            <Alert>
              <AlertDescription>
                {alreadyRequester
                  ? t('requesters.alreadyRequester', { name: existing.fullName })
                  : t('requesters.existingAccount', { name: existing.fullName })}
              </AlertDescription>
            </Alert>
          ) : (
            <>
              <Field id="rq-name" label={t('common.name')} required>
                <Input id="rq-name" value={f.fullName} onChange={(e) => setF({ ...f, fullName: e.target.value })} />
              </Field>
              <Field id="rq-title" label={t('users.jobTitle')}>
                <Input id="rq-title" value={f.jobTitle} onChange={(e) => setF({ ...f, jobTitle: e.target.value })} />
              </Field>
              <Field id="rq-locale" label={t('settings.language')}>
                <SimpleSelect id="rq-locale" value={f.locale} onChange={(v) => setF({ ...f, locale: v as Locale })}
                  options={[{ value: 'en', label: 'English' }, { value: 'rw', label: 'Ikinyarwanda' }, { value: 'fr', label: 'Français' }]} />
              </Field>
            </>
          )}
          <RequesterAccessFields idPrefix="rq" value={access} onChange={setAccess} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>{t('common.cancel')}</Button>
          <Button disabled={!ready || pending} onClick={() => (existing ? grant.mutate(undefined) : invite.mutate(undefined))}>
            {existing ? t('requesters.giveAccess') : t('users.sendInvite')}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** Changes a requester's period, gives access again after it ended, or ends it now. */
function ManageRequesterDialog({ user, onClose }: { user: UserRow; onClose: () => void }) {
  const { t } = useTranslation();
  const [access, setAccess] = React.useState<AccessDraft>(draftOf(user));
  const active = hasAccess(user);
  const inv = [['users']];
  const save = useMutate(() => identity.setRequesterAccess(user.id, draftToInput(access)), { invalidate: inv, onSuccess: onClose, success: t('common.saved') });
  const grant = useMutate(() => identity.grantRequester(user.id, draftToInput(access)), { invalidate: inv, onSuccess: onClose, success: t('requesters.granted') });
  const end = useMutate(() => identity.endRequester(user.id), { invalidate: inv, onSuccess: onClose, success: t('requesters.ended') });
  const resend = useMutate(() => identity.resendInvitation(user.id), { success: t('users.invitationResent') });
  const requesterOnly = user.roles.length === 1 && user.roles[0] === 'REQUESTER';
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-xl" closeLabel={t('common.close')}>
        <DialogHeader><DialogTitle>{user.fullName}</DialogTitle><DialogDescription>{user.email}</DialogDescription></DialogHeader>
        <div className="grid gap-3">
          {!active && <Alert><AlertDescription>{t('requesters.endedNote')}</AlertDescription></Alert>}
          <RequesterAccessFields idPrefix="rm" value={access} onChange={setAccess} help={false} />
        </div>
        <DialogFooter className="flex-wrap">
          {user.status === 'INVITED' && requesterOnly && (
            <Button variant="outline" onClick={() => resend.mutate(undefined)}>{t('users.resendInvitation')}</Button>
          )}
          {active && (
            <Button variant="destructive" disabled={end.isPending}
              onClick={() => window.confirm(t('requesters.endConfirm', { name: user.fullName })) && end.mutate(undefined)}>
              {t('requesters.end')}
            </Button>
          )}
          {active
            ? <Button disabled={!draftComplete(access) || save.isPending} onClick={() => save.mutate(undefined)}>{t('requesters.savePeriod')}</Button>
            : <Button disabled={!draftComplete(access) || grant.isPending} onClick={() => grant.mutate(undefined)}>{t('requesters.giveAccess')}</Button>}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
