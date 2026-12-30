// Mirrors the JSON returned by /api/v1/fund/** (backend: com.trading.fund.web.FundController).

export type CycleType = 'PRE_OPEN' | 'DECISION' | 'RISK_CHECK' | 'DAILY_CLOSE' | 'WEEKLY_REVIEW'
export type CycleStatus = 'RUNNING' | 'COMPLETED' | 'FAILED' | 'SKIPPED'
export type TradeAction = 'BUY' | 'ADD' | 'TRIM' | 'SELL' | 'HOLD'
export type DecisionStatus = 'PROPOSED' | 'EXECUTED' | 'REJECTED' | 'SKIPPED' | 'FAILED' | 'HOLD' | 'PENDING' | 'EXPIRED' | 'CANCELLED'

export interface Holding {
  symbol: string
  quantity: number
  avgCost: number
  price: number
  marketValue: number
  weightPct: number
  pnlPct: number
  stopLoss: number | null
  takeProfit: number | null
  sector: string | null
  daysHeld: number
  thesis: string | null
}

export interface FundCycle {
  id: string
  type: CycleType
  slotKey: string | null
  triggerSource: string
  status: CycleStatus
  startedAt: string
  finishedAt: string | null
  summary: string | null
  error: string | null
  llmCalls: number
  promptTokens: number
  completionTokens: number
  costUsd: number
}

export interface FundMemo {
  id: string
  cycleId: string | null
  kind: 'CYCLE' | 'DAILY' | 'WEEKLY'
  title: string
  body: string
  createdAt: string
}

export interface Overview {
  startingCash: number
  cash: number
  positionsValue: number
  equity: number
  peakEquity: number
  totalReturnPct: number
  drawdownPct: number
  inceptionAt: string
  benchmarkSymbol: string
  benchmarkStartPrice: number | null
  benchmarkPrice: number | null
  benchmarkEquity: number | null
  benchmarkReturnPct: number | null
  realizedPnl: number
  commissionsPaid: number
  llmCalls: number
  llmCostUsd: number
  busy: boolean
  live: boolean
  holdings: Holding[]
  latestMemo: FundMemo | null
  marketBrief: AnalystReport | null
  recentCycles: FundCycle[]
}

export interface NavSnapshot {
  id: string
  asOfDate: string
  cash: number
  positionsValue: number
  equity: number
  benchmarkPrice: number | null
  benchmarkEquity: number | null
}

export interface Trade {
  id: string
  symbol: string
  side: 'BUY' | 'SELL'
  quantity: number
  price: number
  notional: number
  slippageCost: number
  commission: number
  realizedPnl: number | null
  reason: 'STRATEGY' | 'STOP_LOSS' | 'TAKE_PROFIT' | 'TRAILING_STOP' | 'PRE_OPEN_PLAN' | 'RISK_LIQUIDATION'
  decisionId: string | null
  cycleId: string | null
  executedAt: string
}

export interface TradeDecision {
  id: string
  cycleId: string
  symbol: string
  action: TradeAction
  conviction: number | null
  proposedNotional: number | null
  stopLoss: number | null
  takeProfit: number | null
  limitPrice: number | null
  expiresAt: string | null
  pmThesis: string | null
  ruleNotes: string | null
  riskVerdict: string | null
  riskReason: string | null
  approvedNotional: number | null
  cioVerdict: string | null
  cioReason: string | null
  status: DecisionStatus
  statusReason: string | null
  tradeId: string | null
  priceAtDecision: number | null
  benchmarkPriceAtDecision: number | null
  evalPrice: number | null
  evalReturnPct: number | null
  evalExcessPct: number | null
  evaluatedAt: string | null
  createdAt: string
}

export interface Candidate {
  id: string
  symbol: string
  status: 'ACTIVE' | 'DROPPED'
  sources: string | null
  scoutScore: number | null
  scoutThesis: string | null
  firstSeenAt: string
  lastScoutedAt: string
  cycleId: string | null
}

export interface Lesson {
  id: string
  body: string
  category: string | null
  active: boolean
  sourceCycleId: string | null
  createdAt: string
}

export interface FundEvent {
  id: string
  cycleId: string | null
  severity: 'INFO' | 'WARN' | 'ERROR'
  eventType: string
  symbol: string | null
  message: string
  createdAt: string
}

export interface AnalystReport {
  id: string
  cycleId: string
  agentCallId: string | null
  agent: string
  symbol: string
  stance: string | null
  score: number | null
  conviction: number | null
  summary: string | null
  payload: string | null
  createdAt: string
}

export interface AgentCallSummary {
  id: string
  agent: string
  symbol: string | null
  provider: string | null
  model: string | null
  success: boolean
  error: string | null
  promptTokens: number
  completionTokens: number
  costUsd: number
  latencyMs: number
  createdAt: string
}

export interface AgentCall extends AgentCallSummary {
  cycleId: string | null
  systemPrompt: string | null
  userPrompt: string | null
  response: string | null
}

export interface CycleDetail {
  cycle: FundCycle
  agentCalls: AgentCallSummary[]
  reports: AnalystReport[]
  decisions: TradeDecision[]
  trades: Trade[]
  memos: FundMemo[]
  events: FundEvent[]
}

export interface TickResult {
  action: string
  detail: string
  cycleId: string | null
}

export type FundConfig = Record<string, unknown>
