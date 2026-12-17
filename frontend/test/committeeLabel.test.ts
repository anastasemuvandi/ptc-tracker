import { describe, expect, it } from 'vitest';
import { committeeLabels } from '../src/lib/committeeLabel';

describe('committeeLabels', () => {
  it('adds the period years only to names that repeat', () => {
    expect(committeeLabels([
      { id: '1', name: 'PTC A', start: '2023-11-01', end: '2026-10-31' },
      { id: '2', name: 'PTC A', start: '2026-11-01', end: '2029-10-31' },
      { id: '3', name: 'PTC B', start: '2025-01-01', end: '2027-12-31' },
    ])).toEqual([
      { value: '1', label: 'PTC A (2023–2026)' },
      { value: '2', label: 'PTC A (2026–2029)' },
      { value: '3', label: 'PTC B' },
    ]);
  });
});
