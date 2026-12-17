import type { RequestRow } from '@/api/types';

/** Where a request stands, as the requester sees it: accepted requests split by whether their file is closed. */
export const REQUEST_STANDINGS = ['DRAFT', 'SUBMITTED', 'RETURNED', 'IN_PROGRESS', 'CLOSED', 'WITHDRAWN'] as const;
export type RequestStanding = (typeof REQUEST_STANDINGS)[number];

export function standingOf(r: RequestRow): RequestStanding {
  if (r.status === 'ACCEPTED') return r.fileStage === 'CLOSED' ? 'CLOSED' : 'IN_PROGRESS';
  return r.status as RequestStanding;
}

/** Requests matching the search text (any reference or the title) and the chosen standing and type. */
export function filterRequests(list: RequestRow[], f: { search?: string; standing?: string; type?: string }): RequestRow[] {
  const needle = (f.search ?? '').trim().toLowerCase();
  return list.filter((r) => (!f.standing || standingOf(r) === f.standing)
    && (!f.type || r.itemType === f.type)
    && (!needle || [r.requestNumber, r.title, r.fileNumber, r.contractRef, r.tenderRef, r.nextSessionNumber, r.committeeName]
      .some((v) => v?.toLowerCase().includes(needle))));
}
