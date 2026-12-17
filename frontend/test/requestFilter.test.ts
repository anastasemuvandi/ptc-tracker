import { describe, expect, it } from 'vitest';
import type { RequestRow } from '@/api/types';
import { filterRequests, standingOf } from '@/lib/requestFilter';

const row = (over: Partial<RequestRow>): RequestRow => ({
  id: over.requestNumber ?? 'x', requestNumber: 'REQ-2026/0001', itemType: 'C', title: 'Amendment', status: 'SUBMITTED',
  contractRef: null, tenderRef: null, submittedAt: null, decidedAt: null, createdAt: '2026-12-17T08:00:00Z', requesterName: 'R',
  committeeId: null, committeeCode: null, committeeName: null, documentCount: 1, fileNumber: null, fileStage: null,
  nextSessionNumber: null, nextSessionAt: null, lastMessageKind: null, ...over,
});

const list = [
  row({ requestNumber: 'REQ-2026/0005', itemType: 'B', title: 'RDAP-TOR review 001' }),
  row({ requestNumber: 'REQ-2026/0003', itemType: 'D', title: 'Extension of contract XYZ-CONTRACT01', status: 'ACCEPTED',
    fileNumber: 'F-2026/0003', fileStage: 'SCHEDULED', contractRef: 'XYZ-CONTRACT01' }),
  row({ requestNumber: 'REQ-2026/0001', itemType: 'D', title: 'Extension of contract 0003', status: 'ACCEPTED',
    fileNumber: 'F-2026/0001', fileStage: 'CLOSED' }),
];

describe('request search and filters', () => {
  it('splits accepted requests by whether their file is closed', () => {
    expect(list.map(standingOf)).toEqual(['SUBMITTED', 'IN_PROGRESS', 'CLOSED']);
  });
  it('searches numbers, titles, file numbers and references, ignoring case', () => {
    expect(filterRequests(list, { search: 'tor review' }).map((r) => r.requestNumber)).toEqual(['REQ-2026/0005']);
    expect(filterRequests(list, { search: 'f-2026/0001' }).map((r) => r.requestNumber)).toEqual(['REQ-2026/0001']);
    expect(filterRequests(list, { search: 'xyz-contract01' })).toHaveLength(1);
  });
  it('combines the standing and type filters with the search', () => {
    expect(filterRequests(list, { type: 'D' })).toHaveLength(2);
    expect(filterRequests(list, { type: 'D', standing: 'IN_PROGRESS' }).map((r) => r.requestNumber)).toEqual(['REQ-2026/0003']);
    expect(filterRequests(list, { type: 'D', search: '0005' })).toHaveLength(0);
    expect(filterRequests(list, {})).toHaveLength(3);
  });
});
