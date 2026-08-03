import { Badge } from './Badge'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'

export function StatusBadge({ status }: { status?: string }) {
  const { t } = useConsoleLocale()
  const value = status || 'UNKNOWN'
  const tone = /SUCCESS|APPROVED|PASSED|HEALTHY/i.test(value) ? 'success' : /WAIT|PENDING/i.test(value) ? 'warning' : /DENIED|FAILED|CRITICAL|BUDGET|LOOP/i.test(value) ? 'danger' : 'info'
  const translated = t(value)
  return <Badge tone={tone}><i/> {translated === value ? t(value.replaceAll('_', ' ')) : translated}</Badge>
}
