import { describe, expect, it } from 'vitest';
import { countdown, formatDate, formatInstant } from '@/lib/time';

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

describe('session countdown', () => {
  const start = '2026-12-18T07:30:00Z';
  it('splits the time left into days, hours, minutes and seconds', () => {
    const now = Date.parse(start) - ((1 * 24 + 2) * 3600 + 3 * 60 + 4) * 1000;
    expect(countdown(start, now)).toEqual({ past: false, days: 1, hours: 2, minutes: 3, seconds: 4 });
  });
  it('counts the overrun once the start has gone by', () => {
    expect(countdown(start, Date.parse(start) + 90_000)).toEqual({ past: true, days: 0, hours: 0, minutes: 1, seconds: 30 });
  });
});
