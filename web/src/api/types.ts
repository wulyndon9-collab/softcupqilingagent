export type AgentExecutionResult = { success?: boolean; failureCode?: string; durationMs?: number; evidenceHash?: string; hostId?: string; structuredOutput?: Record<string, unknown>; stdout?: string; stderr?: string; truncated?: boolean; redacted?: boolean }
export type AgentVerificationResult = { verified?: boolean; verifierName?: string; reason?: string; evidence?: Record<string, unknown>; suggestedRecovery?: string[] }
export type AgentStep = { stepId?: string; name?: string; toolName?: string; status?: string; decision?: string; executed?: boolean; executionResult?: AgentExecutionResult; verificationResult?: AgentVerificationResult; message?: string; arguments?: Record<string, unknown>; reason?: string }
export type PlanningMetadata = { mode: 'DEMO' | 'REAL_LLM' | 'UNKNOWN'; planner: string; provider: string; model: string; generation: number }
export type OrchestrationMetadata = { roundsCompleted: number; maxRounds: number; totalSteps: number; maxTotalSteps: number; terminationReason: string }
export type AgentResponse = { traceId: string; status: string; answer: string; steps?: AgentStep[]; startedAt?: string; endedAt?: string; approvalId?: string; planning?: PlanningMetadata; orchestration?: OrchestrationMetadata }
export type RiskLevel = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL'
export type Approval = { approvalId: string; toolName: string; serviceName?: string; requester: string; riskLevel: RiskLevel; reason: string; createdAt: string; status: string; traceId?: string; arguments?: Record<string, unknown>; actionHash?: string; expiresAt?: string; decidedAt?: string; decidedBy?: string; executionLeaseId?: string; executionLeaseExpiresAt?: string; executionLeaseConsumed?: boolean }
export type AuditEvent = { eventType?: string; actor?: string; toolName?: string; createdAt?: string; eventTime?: string; hash?: string; eventHash?: string; previousHash?: string; status?: string; sequence?: number; keyId?: string; success?: boolean; payload?: Record<string, unknown>; errorMessage?: string; schemaVersion?: number }
export type AuditTrace = { traceId: string; status?: string; summary?: string; userInput?: string; finalAnswer?: string; startedAt?: string; endedAt?: string; events?: AuditEvent[] }
export type TraceRetrospectiveEvidence = { sequence: number; eventType: string; success: boolean; eventTime?: string; reason: string }
export type TraceRetrospective = { traceId: string; status: string; failurePhase: string; failureEventType: string; failureReason: string; conclusion: string; recommendedAction: string; totalEvents: number; completedEvents: number; retryCount: number; failureAt?: string; evidence: TraceRetrospectiveEvidence[] }
export type Knowledge = { knowledgeId: string; sourceType: string; title: string; snippet: string; score: number; lastUpdatedAt?: string; metadata?: Record<string, string> }
export type HealthResponse = { status: string; components?: Record<string, unknown> }
export type PlannerRuntimeMode = 'DEMO' | 'REAL_LLM'
export type PlannerRuntimeStatus = {
  activeMode: PlannerRuntimeMode
  activePlanner: string
  activeProvider: string
  activeModel: string
  generation: number
  changedAt: string
  changedBy: string
  switchAllowed: boolean
  availableModes: PlannerRuntimeMode[]
  realModeReady: boolean
  realProvider: string
  realModel: string
  realBaseUrlHost: string
  apiKeyConfigured: boolean
  realModeUnavailableReason: string
}
export type SystemStatus = { status: string; serviceName: string; version: string; activeProfiles: string[]; serverTime: string; agent: { status: string; registeredToolCount: number }; approvals: { total: number; pending: number; highRiskPending: number }; audit: { traceCount: number; integrityMode: string }; rag: { enabled: boolean; retrieverMode: string; vectorStoreProvider: string }; planner: PlannerRuntimeStatus; runtime: Record<string, unknown> }
export type RagStatus = { enabled: boolean; retrieverMode: string; embeddingProvider: string; embeddingModel: string; vectorStoreProvider: string; milvusUri: string; milvusCollection: string; milvusDimension: number; milvusMetricType: string; milvusIndexType: string; milvusAutoCreateCollection: boolean; milvusAutoLoadCollection: boolean; milvusValidateIndex: boolean; maxResults: number; contextMaxLength: number; snippetMaxLength: number }
export type RagStats = { vectorStoreProvider: string; collection: string; vectorRecordCount: number; vectorRecordCountStatus: string; indexParameters: Record<string, number> }
export type ToolDefinition = { name: string; description?: string; riskLevel?: RiskLevel }
export type KnowledgeInput = { title: string; source: string; content: string; tags: string }
export type ApprovalDecision = { approvalId: string; status: string; leaseId: string; actionHash: string; leaseExpiresAt: string }
export type ApprovalExecution = { executionId?: string; leaseId: string; status?: string; executionSuccess: boolean | null; verified: boolean | null; failureCode: string; verificationReason: string; duplicate?: boolean }
export type SystemMetrics = { generatedAt: string; windowHours: number; operationTrend: { hour: string; count: number }[]; riskDistribution: Record<RiskLevel, number>; approvalStatusDistribution: Record<string, number>; verification: { total: number; successful: number; failed: number; successRate: number }; auditTraceCount: number; ragRetrievalCount: number }
