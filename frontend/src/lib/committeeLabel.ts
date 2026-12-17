/** A committee in a selector: its name, or with its period years when another committee in the list shares the name. */
export interface Labelled { id: string; name: string; code?: string; start?: string | null; end?: string | null }

export function committeeLabels<T extends Labelled>(list: T[], withCode = false): { value: string; label: string }[] {
  const count = new Map<string, number>();
  for (const c of list) count.set(c.name, (count.get(c.name) ?? 0) + 1);
  return list.map((c) => {
    const base = withCode && c.code ? `${c.code} · ${c.name}` : c.name;
    const years = c.start ? ` (${c.start.slice(0, 4)}–${c.end ? c.end.slice(0, 4) : ''})` : '';
    return { value: c.id, label: (count.get(c.name) ?? 0) > 1 ? base + years : base };
  });
}

/** The selector entry for a committee summary (period from its current or latest period). */
export function fromSummary(c: { id: string; name: string; code: string; currentPeriod: { startsOn: string; endsOn: string; closedOn: string | null } | null }): Labelled {
  return { id: c.id, name: c.name, code: c.code, start: c.currentPeriod?.startsOn, end: c.currentPeriod?.closedOn ?? c.currentPeriod?.endsOn };
}
