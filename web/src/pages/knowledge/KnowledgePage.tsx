import { useCallback, useState } from 'react'
import { ArrowRight, BrainCircuit, Database, Network, Search, Zap } from 'lucide-react'
import { api, apiErrorMessage } from '../../api/client'
import type { Knowledge, KnowledgeInput } from '../../api/types'
import { knowledge as demoKnowledge } from '../../data/demo'
import { Badge } from '../../components/ui/Badge'
import { Card } from '../../components/ui/Card'
import { KnowledgeCard } from '../../components/safety/KnowledgeCard'
import { useDemoResource } from '../../hooks/useDemoResource'
import { useConsoleLocale } from '../../i18n/ConsoleLocaleProvider'

export default function KnowledgePage() {
  const { t } = useConsoleLocale()
  const statusRequest = useCallback(() => api.ragStatus(), [])
  const statsRequest = useCallback(() => api.ragStats(), [])
  const { data: rag, demo: ragDemo } = useDemoResource(statusRequest, { enabled: true, retrieverMode: 'vector', embeddingProvider: 'deterministic', embeddingModel: 'demo', vectorStoreProvider: 'in-memory', milvusUri: '', milvusCollection: 'safeops_knowledge', milvusDimension: 1536, milvusMetricType: 'COSINE', milvusIndexType: 'HNSW', milvusAutoCreateCollection: true, milvusAutoLoadCollection: true, milvusValidateIndex: true, maxResults: 5, contextMaxLength: 8000, snippetMaxLength: 500 })
  const { data: stats, reload: reloadStats } = useDemoResource(statsRequest, { vectorStoreProvider: 'in-memory', collection: 'safeops_knowledge', vectorRecordCount: 2481, vectorRecordCountStatus: 'known', indexParameters: {} })
  const [query, setQuery] = useState('nginx 故障处理方案')
  const [items, setItems] = useState<Knowledge[]>(demoKnowledge)
  const [demo, setDemo] = useState(true)
  const [form, setForm] = useState<KnowledgeInput>({ title: '', source: 'runbook', content: '', tags: '' })
  const search = async () => {
    try { const result = await api.search(query, 5); setItems(result.results); setDemo(false) }
    catch { setItems(demoKnowledge); setDemo(true) }
  }
  const ingest = async () => {
    if (!form.title || !form.content) return
    try {
      await api.ingest(form)
      await reloadStats()
      setForm({ title: '', source: 'runbook', content: '', tags: '' })
      window.alert(t('Knowledge document entered the secure ingestion pipeline.'))
    } catch (error) {
      window.alert(t(apiErrorMessage(error)))
    }
  }
  const ragConnected = !demo && !ragDemo
  const provider = rag.vectorStoreProvider.toUpperCase()
  const vectorCount = stats.vectorRecordCount >= 0 ? stats.vectorRecordCount : t('stats pending')

  return <div className="page">
    <div className="pagehead" data-rag-status={ragConnected ? 'connected' : 'demo'}>
      <div><p>{t('RETRIEVAL-AUGMENTED OPERATIONS')}</p><h1>{t('Knowledge intelligence')}</h1></div>
      <Badge key={`${ragConnected}-${rag.vectorStoreProvider}`} tone={ragConnected ? 'success' : 'demo'}>{ragConnected ? t('{provider} CONNECTED', { provider }) : t('DEMO INDEX')}</Badge>
    </div>
    <div className="knowledge-top">
      <Card className="searchcard">
        <div className="cardhead"><div><p>{t('SEMANTIC RETRIEVAL')}</p><h3>{t('Search operational knowledge')}</h3></div><BrainCircuit/></div>
        <div className="knowledge-search"><input aria-label={t('Search knowledge base')} value={query} onChange={event => setQuery(event.target.value)} onKeyDown={event => event.key === 'Enter' && void search()}/><button className="primary" onClick={() => void search()}><Search size={16}/> {t('Retrieve')}</button></div>
        <div className="result-meta"><span key={items.length}>{t('{count} ranked results', { count: items.length })}</span><span>{t('Hybrid context protection enabled')}</span></div>
      </Card>
      <Card className="milvus" key={`${rag.vectorStoreProvider}-${stats.vectorRecordCount}`}>
        <Database/>
        <div><p>{t('{provider} VECTOR STORE', { provider })}</p><b>{stats.collection || rag.milvusCollection}</b><span>{t('{index} · {dimensions} dimensions · {metric} · {vectors} vectors', { index: rag.milvusIndexType, dimensions: rag.milvusDimension, metric: rag.milvusMetricType, vectors: vectorCount })}</span></div>
        <Network size={28}/>
      </Card>
    </div>
    <div className="knowledge-layout">
      <div className="knowledge-results">{items.map(item => <KnowledgeCard item={item} key={item.knowledgeId}/>)}</div>
      <Card className="ingest">
        <div className="cardhead"><div><p>{t('KNOWLEDGE INGESTION')}</p><h3>{t('Add a trusted source')}</h3></div><Zap size={18}/></div>
        {(['title', 'source', 'content', 'tags'] as const).map(key => <label key={key}>{t(key)}{key === 'content' ? <textarea value={form[key]} onChange={event => setForm({ ...form, [key]: event.target.value })} placeholder={t('Paste verified operations knowledge…')}/> : <input value={form[key]} onChange={event => setForm({ ...form, [key]: event.target.value })} placeholder={key === 'title' ? t('Document title') : key === 'tags' ? 'nginx, incident' : ''}/>}</label>)}
        <button className="primary wide" onClick={() => void ingest()}>{t('Ingest securely')} <ArrowRight size={15}/></button>
      </Card>
    </div>
  </div>
}
