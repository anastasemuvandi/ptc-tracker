import { localeTag } from '@/lib/time';

/** The grouping and decimal separators of the user's language, as amounts are displayed. */
export function amountSeparators(lng = 'en'): { group: string; decimal: string } {
  const parts = new Intl.NumberFormat(localeTag(lng)).formatToParts(1234567.5);
  return {
    group: parts.find((p) => p.type === 'group')?.value ?? ',',
    decimal: parts.find((p) => p.type === 'decimal')?.value ?? '.',
  };
}

const SPACES = /[\s  ]/g;

/**
 * What the user typed, as the plain amount the API takes ("13000000.5"): separators
 * removed, at most two decimals. A trailing decimal point is kept while typing.
 */
export function parseAmountInput(text: string, lng = 'en'): string {
  const { group, decimal } = amountSeparators(lng);
  let s = text.replace(SPACES, '');
  if (group.trim()) s = s.split(group).join('');
  if (decimal !== '.') s = s.split(decimal).join('.');
  s = s.replace(/[^\d.]/g, '');
  const dot = s.indexOf('.');
  let int = dot < 0 ? s : s.slice(0, dot);
  const frac = dot < 0 ? null : s.slice(dot + 1).replace(/\./g, '').slice(0, 2);
  int = int.replace(/^0+(?=\d)/, '');
  if (frac !== null && int === '') int = '0';
  return frac === null ? int : `${int}.${frac}`;
}

/** A plain amount ("13000000.5") shown with the separators of the user's language ("13,000,000.5"). */
export function formatAmountInput(raw: string | number | null | undefined, lng = 'en'): string {
  if (raw === null || raw === undefined || raw === '') return '';
  const { group, decimal } = amountSeparators(lng);
  const [int, frac] = String(raw).split('.');
  const grouped = int.replace(/\B(?=(\d{3})+(?!\d))/g, group);
  return frac === undefined ? grouped : `${grouped}${decimal}${frac}`;
}

/** How many digits and decimal marks precede position `at` of `text`: kept across reformatting to hold the caret. */
export function significantBefore(text: string, at: number, lng = 'en'): number {
  const { decimal } = amountSeparators(lng);
  let n = 0;
  for (const ch of text.slice(0, at)) if (/\d/.test(ch) || ch === decimal || ch === '.') n += 1;
  return n;
}

/** The position in `text` just after its `count`-th digit or decimal mark. */
export function positionAfter(text: string, count: number, lng = 'en'): number {
  if (count <= 0) return 0;
  const { decimal } = amountSeparators(lng);
  let n = 0;
  for (let i = 0; i < text.length; i += 1) {
    if (/\d/.test(text[i]) || text[i] === decimal) n += 1;
    if (n === count) return i + 1;
  }
  return text.length;
}
