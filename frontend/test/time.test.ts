import { describe, expect, it } from 'vitest';
import { formatDate, formatInstant } from '@/lib/time';

describe('date formatting never throws while rendering', () => {
  it('formats calendar dates and instants', () => {
    expect(formatDate('2026-11-20')).toBe('20 Nov 2026');
    expect(formatInstant('2026-12-04T07:00:00Z')).toContain('2026');
  });

  it('returns unexpected values as they came', () => {
    // A negative day count once reached formatDate and blanked the Chair dashboard.
    expect(formatDate('-12')).toBe('-12');
    expect(formatInstant('not a time')).toBe('not a time');
  });
});
