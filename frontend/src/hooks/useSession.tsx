import * as React from 'react';
import { identity, auth, committees } from '@/api/endpoints';
import { refreshAccessToken } from '@/api/refresh';
import { tokenStore } from '@/api/tokenStore';
import { setUnauthorizedHandler } from '@/api/client';
import { setLanguage } from '@/i18n';
import type { CommitteeRole, InstitutionRole, Me, OfficerRights } from '@/api/types';

type Status = 'loading' | 'anonymous' | 'authenticated';
interface SessionValue {
  status: Status;
  me: Me | null;
  reload: () => Promise<void>;
  signedIn: () => Promise<void>;
  logout: () => Promise<void>;
  hasRole: (...roles: InstitutionRole[]) => boolean;
  committeeRole: (committeeId: string) => CommitteeRole | null;
  /** Chairperson, Vice-Chairperson or Secretary of this committee: they alone record the committee's work on a file. */
  isOfficerOf: (committeeId: string) => boolean;
  isOfficerAnywhere: boolean;
  /**
   * Officer acts (sessions, files, decisions, requests): the Chairperson, or the Vice-Chairperson or Secretary the
   * Chairperson delegated to for today.
   */
  actsAsChair: (committeeId: string) => boolean;
  actsAsChairAnywhere: boolean;
  /** Attendance, agenda, activities and minutes: the Secretary always, or whoever acts as Chairperson. */
  secretarial: (committeeId: string) => boolean;
  /** Today's delegation to the user, when they act as Chairperson through one. */
  delegationOf: (committeeId: string) => OfficerRights['delegation'];
  /** Reloads the officer rights (after a delegation changes). */
  reloadRights: () => Promise<void>;
  /** Institution administrator holding no other role or committee seat: sees only the administration pages. */
  isAdminOnly: boolean;
}

const SessionContext = React.createContext<SessionValue | null>(null);

export function SessionProvider({ children }: { children: React.ReactNode }) {
  const [status, setStatus] = React.useState<Status>('loading');
  const [me, setMe] = React.useState<Me | null>(null);
  const [rights, setRights] = React.useState<OfficerRights[]>([]);

  const loadRights = React.useCallback(async (m: Me | null) => {
    if (!m || !m.committees.some((c) => c.role !== 'MEMBER')) {
      setRights([]);
      return;
    }
    try {
      setRights(await committees.myRights());
    } catch {
      // Offline: keep the last known rights, or assume the default (no delegation); the server decides anyway.
      setRights((known) => (known.length > 0 ? known : m.committees.filter((c) => c.role !== 'MEMBER').map((c) => ({
        committeeId: c.committeeId, role: c.role, actsAsChair: c.role === 'CHAIRPERSON',
        secretarial: c.role === 'CHAIRPERSON' || c.role === 'SECRETARY', delegation: null,
      }))));
    }
  }, []);

  const loadMe = React.useCallback(async () => {
    const m = await identity.me();
    await loadRights(m);
    setMe(m);
    if (m.locale) setLanguage(m.locale);
    setStatus('authenticated');
  }, []);

  // Cold start (including relaunch of the installed app): try the refresh
  // cookie silently before showing the sign-in screen.
  React.useEffect(() => {
    let cancelled = false;
    (async () => {
      const ok = await refreshAccessToken();
      if (cancelled) return;
      if (ok) {
        try {
          await loadMe();
          return;
        } catch {
          // fall through
        }
      }
      setStatus('anonymous');
    })();
    return () => {
      cancelled = true;
    };
  }, [loadMe]);

  // Delegations start and end by the day: look again now and then.
  React.useEffect(() => {
    if (!me) return undefined;
    const timer = window.setInterval(() => void loadRights(me), 5 * 60_000);
    return () => window.clearInterval(timer);
  }, [me, loadRights]);

  React.useEffect(() => {
    setUnauthorizedHandler(() => {
      setMe(null);
      setStatus('anonymous');
    });
    const unsub = tokenStore.subscribe((authed) => {
      if (!authed) {
        setMe(null);
        setStatus('anonymous');
      }
    });
    return () => {
      setUnauthorizedHandler(null);
      unsub();
    };
  }, []);

  const value = React.useMemo<SessionValue>(() => ({
    status,
    me,
    reload: loadMe,
    signedIn: loadMe,
    logout: async () => {
      await auth.logout();
      // Shared devices: drop cached working data on sign-out.
      navigator.serviceWorker?.controller?.postMessage({ type: 'CLEAR_DATA_CACHES' });
      setMe(null);
      setStatus('anonymous');
    },
    hasRole: (...roles) => !!me && roles.some((r) => me.roles.includes(r)),
    committeeRole: (id) => me?.committees.find((c) => c.committeeId === id)?.role ?? null,
    isOfficerOf: (id) => !!me?.committees.some((c) => c.committeeId === id && c.role !== 'MEMBER'),
    isOfficerAnywhere: !!me?.committees.some((c) => c.role !== 'MEMBER'),
    isAdminOnly: !!me && me.roles.length > 0 && me.roles.every((r) => r === 'INSTITUTION_ADMIN') && me.committees.length === 0,
    actsAsChair: (id) => rights.some((r) => r.committeeId === id && r.actsAsChair),
    actsAsChairAnywhere: rights.some((r) => r.actsAsChair),
    secretarial: (id) => rights.some((r) => r.committeeId === id && r.secretarial),
    delegationOf: (id) => rights.find((r) => r.committeeId === id)?.delegation ?? null,
    reloadRights: () => loadRights(me),
  }), [status, me, loadMe, rights, loadRights]);

  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): SessionValue {
  const v = React.useContext(SessionContext);
  if (!v) throw new Error('useSession outside SessionProvider');
  return v;
}
