import { useTranslation } from 'react-i18next';
import { Badge } from '@/components/ui/badge';

/** An amendment or extension whose contract ends within the margin: it must be decided at once. */
export function UrgentBadge() {
  const { t } = useTranslation();
  return <Badge variant="destructive" className="shrink-0 animate-pulse">{t('files.urgent')}</Badge>;
}
