import type {
  AgentCall, Candidate, CycleDetail, FundConfig, FundCycle, FundEvent, FundMemo, Lesson,
  NavSnapshot, Overview, TickResult, Trade, TradeDecision, CycleType,
} from '~/types/fund'

/** All calls to the fund API. */
export function useFund() {
  const api = useApi()
  return {
    overview: () => api.get<Overview>('/fund/overview'),
    nav: () => api.get<NavSnapshot[]>('/fund/nav'),
    trades: (limit = 300) => api.get<Trade[]>('/fund/trades', { limit }),
    decisions: (limit = 300, symbol?: string) => api.get<TradeDecision[]>('/fund/decisions', { limit, symbol }),
    candidates: () => api.get<Candidate[]>('/fund/candidates'),
    lessons: () => api.get<Lesson[]>('/fund/lessons'),
    memos: (kind?: string, limit = 50) => api.get<FundMemo[]>('/fund/memos', { kind, limit }),
    events: (limit = 300) => api.get<FundEvent[]>('/fund/events', { limit }),
    cycles: (limit = 100, includeRiskChecks = false) => api.get<FundCycle[]>('/fund/cycles', { limit, includeRiskChecks }),
    cycle: (id: string) => api.get<CycleDetail>(`/fund/cycles/${id}`),
    agentCall: (id: string) => api.get<AgentCall>(`/fund/agent-calls/${id}`),
    config: () => api.get<FundConfig>('/fund/config'),
    tick: () => api.post<TickResult>('/fund/tick', undefined, { source: 'UI' }),
    run: (type: CycleType, forceScout = false) => api.post<TickResult>('/fund/run', undefined, { type, forceScout }),
    reset: (startingCash: number) => api.post<{ message: string }>('/fund/reset', undefined, { confirm: 'RESET', startingCash }),
  }
}
