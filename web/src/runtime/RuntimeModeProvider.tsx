import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { api, apiErrorMessage } from '../api/client'
import type { PlannerRuntimeMode, PlannerRuntimeStatus } from '../api/types'

type RuntimeModeContextValue = {
  status: PlannerRuntimeStatus | null
  loading: boolean
  switching: boolean
  error: string
  refresh: () => Promise<void>
  switchMode: (mode: PlannerRuntimeMode) => Promise<PlannerRuntimeStatus>
}

const RuntimeModeContext = createContext<RuntimeModeContextValue | null>(null)

export function RuntimeModeProvider({ children }: { children: ReactNode }) {
  const [status, setStatus] = useState<PlannerRuntimeStatus | null>(null)
  const [loading, setLoading] = useState(true)
  const [switching, setSwitching] = useState(false)
  const [error, setError] = useState('')

  const refresh = useCallback(async () => {
    setLoading(true)
    try {
      setStatus(await api.plannerStatus())
      setError('')
    } catch (caught) {
      setError(apiErrorMessage(caught))
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void refresh() }, [refresh])

  const switchMode = useCallback(async (mode: PlannerRuntimeMode) => {
    setSwitching(true)
    try {
      const next = await api.switchPlannerMode(mode)
      setStatus(next)
      setError('')
      return next
    } catch (caught) {
      setError(apiErrorMessage(caught))
      throw caught
    } finally {
      setSwitching(false)
    }
  }, [])

  const value = useMemo(
    () => ({ status, loading, switching, error, refresh, switchMode }),
    [status, loading, switching, error, refresh, switchMode],
  )
  return <RuntimeModeContext.Provider value={value}>{children}</RuntimeModeContext.Provider>
}

export function useRuntimeMode(): RuntimeModeContextValue {
  const value = useContext(RuntimeModeContext)
  if (!value) throw new Error('useRuntimeMode must be used inside RuntimeModeProvider')
  return value
}
