import { describe, expect, it } from 'vitest';
import { formatAmountInput, parseAmountInput, positionAfter, significantBefore } from '@/lib/amount';

describe('amount input', () => {
  it('groups thousands in English', () => {
    expect(formatAmountInput('13000000', 'en')).toBe('13,000,000');
    expect(formatAmountInput('500000000.00', 'en')).toBe('500,000,000.00');
    expect(formatAmountInput(1234.5, 'en')).toBe('1,234.5');
    expect(formatAmountInput('', 'en')).toBe('');
    expect(formatAmountInput(null, 'en')).toBe('');
  });

  it('reads back what was typed', () => {
    expect(parseAmountInput('13,000,000', 'en')).toBe('13000000');
    expect(parseAmountInput('1,234.567', 'en')).toBe('1234.56');
    expect(parseAmountInput('1,234.', 'en')).toBe('1234.');
    expect(parseAmountInput('007', 'en')).toBe('7');
    expect(parseAmountInput('.5', 'en')).toBe('0.5');
    expect(parseAmountInput('RWF 1a2', 'en')).toBe('12');
  });

  it('round-trips in French, with a comma or a point as decimal mark', () => {
    const shown = formatAmountInput('1234567.5', 'fr');
    expect(shown.replace(/[   ]/g, ' ')).toBe('1 234 567,5');
    expect(parseAmountInput(shown, 'fr')).toBe('1234567.5');
    expect(parseAmountInput('1 234,50', 'fr')).toBe('1234.50');
    expect(parseAmountInput('1234.5', 'fr')).toBe('1234.5');
  });

  it('keeps the caret after the same digit', () => {
    // Typing the fourth digit of "123|" turns "1234" into "1,234": the caret stays after the 4.
    const n = significantBefore('1234', 4, 'en');
    expect(positionAfter('1,234', n, 'en')).toBe(5);
    expect(positionAfter('1,234', significantBefore('1234', 1, 'en'), 'en')).toBe(1);
  });
});
