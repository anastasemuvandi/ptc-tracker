import * as React from 'react';
import { NavLink, Outlet, Link } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import {
  Bell, Building2, CalendarDays, ClipboardList, FileStack, Gauge, LayoutDashboard, LogOut, Menu, ScrollText,
  Settings, ShieldCheck, SlidersHorizontal, Users, Landmark, BarChart3, FileSignature, BookOpen, Send, UserCheck, Inbox } from 'lucide-react';
import { useSession } from '@/hooks/useSession';
import { notifications, requests } from '@/api/endpoints';
import { Sheet, SheetContent, SheetTitle } from '@/components/ui/sheet';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { LANGUAGES, setLanguage } from '@/i18n';
import { formatDate } from '@/lib/time';
import { ConnectivityBar } from './ConnectivityBar';
import { cn } from '@/lib/utils';

interface NavItem {
  to: string;
  label: string;
  icon: React.ComponentType<{ className?: string }>;
  /** A count shown beside the label, such as the requests waiting. */
  badge?: number;
}

function useNav(): NavItem[] {
  const { t } = useTranslation();
  const { me, hasRole, isOfficerAnywhere, isAdminOnly } = useSession();
  // Requests waiting to be received by the committee's officers.
  const waiting = useQuery({
    queryKey: ['requests', 'inbox', 'SUBMITTED'],
    queryFn: () => requests.inbox('SUBMITTED'),
    enabled: isOfficerAnywhere,
    refetchInterval: 60_000,
  });
  const items: NavItem[] = [];
  if (!me) return items;
  if (hasRole('PLATFORM_ADMIN')) {
    items.push({ to: '/platform', label: t('nav.platform'), icon: Landmark });
    items.push({ to: '/admin/config', label: t('nav.config'), icon: SlidersHorizontal });
    items.push({ to: '/admin/holidays', label: t('nav.holidays'), icon: CalendarDays });
    items.push({ to: '/guide', label: t('nav.guide'), icon: BookOpen });
    return items;
  }
  // The institution administrator's own pages are Users, Institution,
  // Rules & thresholds and the Audit log; other roles the same person holds add theirs.
  const inCommittee = me.committees.length > 0;
  // The CBM has one dashboard, the CBM dashboard, in place of a personal one.
  if (hasRole('CBM')) items.push({ to: '/dashboard/cbm', label: t('nav.cbmDashboard'), icon: Gauge });
  else if (!isAdminOnly) items.push({ to: '/', label: t('nav.home'), icon: LayoutDashboard });
  const readsAll = hasRole('CBM', 'READ_ONLY');
  if (inCommittee || readsAll) {
    items.push({ to: '/sessions', label: t('nav.sessions'), icon: CalendarDays });
    items.push({ to: '/files', label: t('nav.files'), icon: FileStack });
    // Chair, Vice-Chair and Secretary receive the requests addressed to their committee.
    if (isOfficerAnywhere) {
      items.push({ to: '/requests/inbox', label: t('nav.requests'), icon: Inbox, badge: waiting.data?.length });
    }
    items.push({ to: '/contracts', label: t('nav.contracts'), icon: FileSignature });
    items.push({ to: '/committees', label: t('nav.committees'), icon: Users });
  }
  if (hasRole('REQUESTER')) {
    items.push({ to: '/requests', label: t('nav.myRequests'), icon: Send });
    // Project staff register the contracts of their financing agency.
    if (!inCommittee && !readsAll) items.push({ to: '/contracts', label: t('nav.contracts'), icon: FileSignature });
  }
  if (hasRole('CBM')) {
    items.push({ to: '/cbm', label: t('nav.cbm'), icon: ClipboardList });
  }
  if (isOfficerAnywhere) {
    items.push({ to: '/dashboard/chair', label: t('nav.chairDashboard'), icon: Gauge });
  }
  if (readsAll || isOfficerAnywhere) items.push({ to: '/reports', label: t('nav.reports'), icon: BarChart3 });
  // The CBM alone registers the project staff (consultants or Government of Rwanda employees) who send requests.
  if (hasRole('CBM')) items.push({ to: '/project-staff', label: t('nav.projectStaff'), icon: UserCheck });
  if (hasRole('INSTITUTION_ADMIN')) {
    items.push({ to: '/admin/users', label: t('nav.users'), icon: Users });
    items.push({ to: '/admin/institution', label: t('nav.institution'), icon: Building2 });
    items.push({ to: '/admin/config', label: t('nav.config'), icon: SlidersHorizontal });
  }
  if (hasRole('READ_ONLY', 'INSTITUTION_ADMIN', 'CBM')) items.push({ to: '/audit', label: t('nav.audit'), icon: ScrollText });
  items.push({ to: '/guide', label: t('nav.guide'), icon: BookOpen });
  return items;
}

function NavList({ items, onNavigate }: { items: NavItem[]; onNavigate?: () => void }) {
  return (
    <nav className="flex flex-col gap-1">
      {items.map(({ to, label, icon: Icon, badge }) => (
        <NavLink
          key={to}
          to={to}
          end={to === '/'}
          onClick={onNavigate}
          className={({ isActive }) =>
            cn('flex items-center gap-3 rounded-md px-3 py-2.5 text-sm font-medium hover:bg-secondary',
              isActive && 'bg-secondary text-primary')
          }
        >
          <Icon className="h-4 w-4" aria-hidden />
          <span className="flex-1">{label}</span>
          {!!badge && <Badge variant="warning">{badge}</Badge>}
        </NavLink>
      ))}
    </nav>
  );
}

export function AppShell() {
  const { t, i18n } = useTranslation();
  const { me, logout, delegationOf } = useSession();
  const items = useNav();
  const [open, setOpen] = React.useState(false);
  const unread = useQuery({
    queryKey: ['notifications', 'unread'],
    queryFn: () => notifications.list(true),
    refetchInterval: 60_000,
    enabled: !!me?.institutionId,
  });
  const unreadCount = unread.data?.length ?? 0;

  return (
    <div className="flex min-h-screen flex-col">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:left-2 focus:top-2 focus:z-50 focus:rounded focus:bg-card focus:p-2">
        {t('nav.skipToContent')}
      </a>
      <header className="sticky top-0 z-30 border-b bg-primary text-primary-foreground pt-[env(safe-area-inset-top)]">
        <div className="mx-auto flex h-14 max-w-7xl items-center gap-1 px-2 sm:gap-2 sm:px-3">
          <Button variant="ghost" size="icon" className="text-primary-foreground hover:bg-white/10 lg:hidden" onClick={() => setOpen(true)} aria-label={t('nav.menu')}>
            <Menu className="h-5 w-5" aria-hidden />
          </Button>
          <Link to="/" className="flex shrink-0 items-center gap-2 whitespace-nowrap font-bold">
            <ShieldCheck className="h-5 w-5" aria-hidden />
            <span>PTC Tracker</span>
          </Link>
          <span className="hidden truncate text-sm opacity-80 sm:inline">{me?.institution?.abbreviation}</span>
          {/* The signed-in user's committee seat, if any: name and role (name only on narrow screens). */}
          {(me?.committees ?? []).map((c) => (
            <span key={c.committeeId} className="flex shrink-0 items-center gap-1 rounded bg-white/10 px-1.5 py-0.5 text-xs sm:min-w-0 sm:shrink sm:px-2"
              title={`${c.name} — ${t(`committee.role.${c.role}`)}`}>
              <Users className="hidden h-3.5 w-3.5 shrink-0 sm:block" aria-hidden />
              <span className="max-w-[9rem] truncate sm:hidden">{c.name}</span>
              <span className="hidden truncate sm:inline">{c.name} · {t(`committee.role.${c.role}`)}</span>
              {delegationOf(c.committeeId) && (
                <span className="ml-1 whitespace-nowrap rounded bg-warning px-1 text-warning-foreground"
                  title={delegationOf(c.committeeId)!.endsOn
                    ? t('delegation.actingUntil', { date: formatDate(delegationOf(c.committeeId)!.endsOn, i18n.language) })
                    : t('delegation.actingOpen')}>
                  {t('delegation.acting')}
                </span>
              )}
            </span>
          ))}
          <div className="ml-auto flex items-center gap-1">
            <label className="sr-only" htmlFor="lang">{t('settings.language')}</label>
            <select
              id="lang"
              value={i18n.language}
              onChange={(e) => setLanguage(e.target.value)}
              className="rounded bg-white/10 px-2 py-1 text-sm text-primary-foreground [&>option]:text-foreground"
            >
              {LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.code.toUpperCase()}</option>)}
            </select>
            {me?.institutionId && (
              <Button asChild variant="ghost" size="icon" className="relative text-primary-foreground hover:bg-white/10">
                <Link to="/notifications" aria-label={t('nav.notificationsCount', { count: unreadCount })}>
                  <Bell className="h-5 w-5" aria-hidden />
                  {unreadCount > 0 && (
                    <span className="absolute right-1 top-1 rounded-full bg-warning px-1.5 text-[10px] font-bold text-warning-foreground">{unreadCount}</span>
                  )}
                </Link>
              </Button>
            )}
            <Button asChild variant="ghost" size="icon" className="text-primary-foreground hover:bg-white/10">
              <Link to="/settings" aria-label={t('nav.settings')}><Settings className="h-5 w-5" aria-hidden /></Link>
            </Button>
            <Button variant="ghost" size="icon" className="text-primary-foreground hover:bg-white/10" onClick={() => void logout()} aria-label={t('auth.signOut')}>
              <LogOut className="h-5 w-5" aria-hidden />
            </Button>
          </div>
        </div>
      </header>
      <ConnectivityBar />
      <div className="mx-auto flex w-full max-w-7xl flex-1">
        <aside className="hidden w-60 shrink-0 border-r p-3 lg:block">
          <NavList items={items} />
        </aside>
        <Sheet open={open} onOpenChange={setOpen}>
          <SheetContent side="left" closeLabel={t('common.close')}>
            <SheetTitle className="mb-2 font-bold">{me?.fullName}</SheetTitle>
            <NavList items={items} onNavigate={() => setOpen(false)} />
          </SheetContent>
        </Sheet>
        <main id="main" className="min-w-0 flex-1 p-3 pb-24 sm:p-5">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
