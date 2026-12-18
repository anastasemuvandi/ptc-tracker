import * as React from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { files } from '@/api/endpoints';
import type { ItemType } from '@/api/types';
import { formatDate } from '@/lib/time';
import { Field } from '@/components/ui/field';
import { Input } from '@/components/ui/input';
import { UrgentBadge } from './UrgentBadge';

/**
 * The target date of a file. For an amendment (C) or extension (D) on a contract it may not go beyond the contract's
 * completion date less the configured margin of working days; with fewer working days left, it is the completion date
 * and the file is urgent. The computed date is filled in, and the officer may choose an earlier one.
 */
export function TargetDateField({ id, itemType, contractId, dateReceived, value, onChange, hint }: {
  id: string; itemType: ItemType; contractId?: string | null; dateReceived?: string; value: string;
  onChange: (v: string) => void; hint: string;
}) {
  const { t, i18n } = useTranslation();
  const linked = !!contractId && (itemType === 'C' || itemType === 'D');
  const q = useQuery({
    queryKey: ['contract-target', itemType, contractId, dateReceived],
    queryFn: () => files.contractTarget(itemType, contractId!, dateReceived),
    enabled: linked,
  });
  const ct = linked && q.data && 'maxTarget' in q.data ? q.data : null;
  // Fill in the computed date once known, and pull back a date beyond the limit.
  React.useEffect(() => {
    if (!ct) return;
    if (!value || value > ct.maxTarget) onChange(ct.defaultTarget);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [ct?.maxTarget, ct?.defaultTarget]);

  return (
    <Field id={id} label={t('files.target')}
      hint={ct ? (ct.urgent
        ? t('files.contractTarget.urgentHint', { end: formatDate(ct.contractEnd, i18n.language), margin: ct.marginDays })
        : t('files.contractTarget.hint', { end: formatDate(ct.contractEnd, i18n.language), max: formatDate(ct.maxTarget, i18n.language), margin: ct.marginDays }))
        : hint}>
      <div className="flex items-center gap-2">
        <Input id={id} type="date" value={value} max={ct?.maxTarget} onChange={(e) => onChange(e.target.value)} />
        {ct?.urgent && <UrgentBadge />}
      </div>
    </Field>
  );
}
