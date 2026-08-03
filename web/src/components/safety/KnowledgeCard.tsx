import type { Knowledge } from '../../api/types'
import { Badge } from '../ui/Badge'
import { Card } from '../ui/Card'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'
export function KnowledgeCard({ item }: { item: Knowledge }) { const { t } = useConsoleLocale(); return <Card className="knowledge-card"><div><Badge tone="violet">{t(item.sourceType)}</Badge><span className="score">{t('{score}% match', { score: Math.round(item.score * 100) })}</span></div><h3>{item.title}</h3><p>{item.snippet}</p><footer><span>{item.metadata?.collection || 'safeops_knowledge'}</span><span>{item.metadata?.tags || t('operations')}</span></footer></Card> }
