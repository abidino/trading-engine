<script setup lang="ts">
import type { AnalystReport, CycleDetail } from '~/types/fund'

const route = useRoute()
const fund = useFund()
const detail = ref<CycleDetail | null>(null)
const error = ref('')
const openCall = ref<string | null>(null)
let timer: ReturnType<typeof setInterval> | undefined

async function load() {
  try {
    detail.value = await fund.cycle(String(route.params.id))
    error.value = ''
    if (detail.value.cycle.status !== 'RUNNING') clearInterval(timer)
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
}
onMounted(() => {
  load()
  timer = setInterval(load, 5000)
})
onBeforeUnmount(() => clearInterval(timer))

/** Analyst reports grouped by symbol: { symbol: { TECHNICAL_ANALYST: r, FUNDAMENTAL_ANALYST: r } } */
const bySymbol = computed(() => {
  const out: Record<string, Record<string, AnalystReport>> = {}
  for (const r of detail.value?.reports || []) {
    if (r.symbol === 'MARKET') continue
    (out[r.symbol] ||= {})[r.agent] = r
  }
  return out
})

const marketBrief = computed(() => (detail.value?.reports || []).find(r => r.symbol === 'MARKET') || null)

const otherCalls = computed(() => (detail.value?.agentCalls || []).filter(c => !c.symbol || !bySymbol.value[c.symbol]))

function payloadField(r: AnalystReport | undefined, field: string): string {
  if (!r?.payload) return ''
  try {
    const v = JSON.parse(r.payload)[field]
    return v === null || v === undefined ? '' : Array.isArray(v) ? v.join('; ') : String(v)
  } catch {
    return ''
  }
}
</script>

<template>
  <div class="space-y-6">
    <NuxtLink to="/cycles" class="text-sm text-blue-400 hover:underline">← All cycles</NuxtLink>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>
    <template v-if="detail">
      <div class="card">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h1 class="text-xl font-bold text-white">{{ detail.cycle.type }} cycle</h1>
            <div class="text-sm text-gray-400">
              {{ dateTime(detail.cycle.startedAt) }} · {{ detail.cycle.triggerSource }} · {{ duration(detail.cycle.startedAt, detail.cycle.finishedAt) }}
              · {{ detail.cycle.llmCalls }} LLM calls · {{ detail.cycle.promptTokens + detail.cycle.completionTokens }} tokens · {{ money(detail.cycle.costUsd) }}
            </div>
          </div>
          <FundStatusBadge :value="detail.cycle.status" />
        </div>
        <p v-if="detail.cycle.summary" class="mt-3 text-sm text-gray-300">{{ detail.cycle.summary }}</p>
        <p v-if="detail.cycle.error" class="mt-3 text-sm text-loss">{{ detail.cycle.error }}</p>
      </div>

      <div v-if="marketBrief" class="card">
        <div class="card-header">
          <h2 class="card-title">Market brief (macro &amp; sentiment analyst)</h2>
          <button v-if="marketBrief.agentCallId" class="text-xs text-blue-400 hover:underline" @click="openCall = marketBrief.agentCallId">prompt &amp; answer</button>
        </div>
        <FundMarketBrief :report="marketBrief" />
      </div>

      <div v-for="m in detail.memos" :key="m.id" class="card">
        <div class="card-header"><h2 class="card-title">CIO memo</h2><span class="text-xs text-gray-500">{{ m.kind }}</span></div>
        <p class="whitespace-pre-line text-sm text-gray-300">{{ m.body }}</p>
      </div>

      <div v-if="detail.decisions.length" class="card">
        <div class="card-header"><h2 class="card-title">Decisions — proposal → rules → risk manager → CIO → execution</h2></div>
        <div class="space-y-3">
          <div v-for="d in detail.decisions" :key="d.id" class="rounded-lg border border-gray-800 p-3">
            <div class="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm">
              <span class="text-base font-semibold text-white">{{ d.symbol }}</span>
              <FundStatusBadge :value="d.action" />
              <span class="text-gray-400">conviction {{ num(d.conviction) }}</span>
              <span v-if="d.proposedNotional !== null" class="text-gray-300">proposed {{ money(d.proposedNotional) }}</span>
              <span v-if="d.approvedNotional !== null" class="text-gray-300">approved {{ money(d.approvedNotional) }}</span>
              <span v-if="d.limitPrice" class="text-yellow-300">limit {{ num(d.limitPrice) }}</span>
              <span class="text-gray-400">stop {{ num(d.stopLoss) }} · target {{ num(d.takeProfit) }}</span>
              <span class="ml-auto flex items-center gap-2">
                <span class="text-xs text-gray-500">risk</span><FundStatusBadge :value="d.riskVerdict" />
                <span class="text-xs text-gray-500">CIO</span><FundStatusBadge :value="d.cioVerdict" />
                <span class="text-xs text-gray-500">result</span><FundStatusBadge :value="d.status" />
              </span>
            </div>
            <div class="mt-2 grid gap-3 text-xs md:grid-cols-2">
              <div><div class="input-label">Portfolio manager</div><p class="text-gray-300">{{ d.pmThesis || '—' }}</p></div>
              <div><div class="input-label">Result</div><p class="text-gray-300">{{ d.statusReason || '—' }}</p></div>
              <div v-if="d.ruleNotes"><div class="input-label">Hard rules</div><p class="text-gray-400">{{ d.ruleNotes }}</p></div>
              <div v-if="d.riskReason"><div class="input-label">Risk manager</div><p class="text-gray-400">{{ d.riskReason }}</p></div>
              <div v-if="d.cioReason"><div class="input-label">CIO</div><p class="text-gray-400">{{ d.cioReason }}</p></div>
            </div>
          </div>
        </div>
      </div>

      <div v-if="detail.trades.length" class="card overflow-x-auto">
        <div class="card-header"><h2 class="card-title">Fills</h2></div>
        <table class="w-full text-left text-sm">
          <thead class="text-xs uppercase text-gray-400"><tr><th class="py-2">Time</th><th>Side</th><th>Symbol</th><th>Qty</th><th>Price</th><th>Notional</th><th>Commission</th><th>Realized P/L</th><th>Reason</th></tr></thead>
          <tbody>
            <tr v-for="t in detail.trades" :key="t.id" class="border-t border-gray-800">
              <td class="py-2 text-gray-400">{{ dateTime(t.executedAt) }}</td>
              <td><FundStatusBadge :value="t.side" /></td>
              <td class="font-semibold text-white">{{ t.symbol }}</td>
              <td>{{ qty(t.quantity) }}</td><td>{{ num(t.price) }}</td><td>{{ money(t.notional) }}</td><td class="text-gray-400">{{ money(t.commission) }}</td>
              <td :class="signClass(t.realizedPnl)">{{ money(t.realizedPnl) }}</td>
              <td><FundStatusBadge :value="t.reason" /></td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="Object.keys(bySymbol).length" class="card">
        <div class="card-header"><h2 class="card-title">Analyst reports</h2></div>
        <div class="grid gap-3 lg:grid-cols-2">
          <div v-for="(reports, symbol) in bySymbol" :key="symbol" class="rounded-lg border border-gray-800 p-3">
            <div class="mb-2 font-semibold text-white">{{ symbol }}</div>
            <div v-for="agent in ['TECHNICAL_ANALYST', 'FUNDAMENTAL_ANALYST']" :key="agent" class="mb-2">
              <div v-if="reports[agent]" class="text-xs">
                <div class="flex items-center gap-2">
                  <span class="text-gray-400">{{ agent === 'TECHNICAL_ANALYST' ? 'Technical' : 'Fundamental' }}</span>
                  <FundStatusBadge :value="reports[agent]!.stance" />
                  <span class="text-gray-500">score {{ reports[agent]!.score }} · conv {{ num(reports[agent]!.conviction) }}</span>
                  <button v-if="reports[agent]!.agentCallId" class="text-blue-400 hover:underline" @click="openCall = reports[agent]!.agentCallId">prompt &amp; answer</button>
                </div>
                <p class="mt-1 text-gray-300">{{ reports[agent]!.summary }}</p>
                <p v-if="agent === 'TECHNICAL_ANALYST' && payloadField(reports[agent], 'setup')" class="text-gray-500">
                  setup: {{ payloadField(reports[agent], 'setup') }} · stop {{ payloadField(reports[agent], 'stopLoss') }} · target {{ payloadField(reports[agent], 'takeProfit') }}
                </p>
                <p v-if="agent === 'FUNDAMENTAL_ANALYST' && payloadField(reports[agent], 'risks')" class="text-gray-500">
                  risks: {{ payloadField(reports[agent], 'risks') }}
                </p>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div class="card overflow-x-auto">
        <div class="card-header"><h2 class="card-title">All LLM calls</h2></div>
        <table class="w-full text-left text-sm">
          <thead class="text-xs uppercase text-gray-400"><tr><th class="py-2">Time</th><th>Agent</th><th>Symbol</th><th>Model</th><th>Tokens in/out</th><th>Latency</th><th>OK</th><th /></tr></thead>
          <tbody>
            <tr v-for="c in detail.agentCalls" :key="c.id" class="border-t border-gray-800">
              <td class="py-2 text-gray-400">{{ dateTime(c.createdAt) }}</td>
              <td class="text-gray-200">{{ c.agent }}</td>
              <td class="text-gray-300">{{ c.symbol || '—' }}</td>
              <td class="text-xs text-gray-400">{{ c.model }}</td>
              <td class="text-gray-400">{{ c.promptTokens }} / {{ c.completionTokens }}</td>
              <td class="text-gray-400">{{ (c.latencyMs / 1000).toFixed(1) }}s</td>
              <td><span :class="c.success ? 'badge-green' : 'badge-red'">{{ c.success ? 'ok' : 'error' }}</span></td>
              <td><button class="text-xs text-blue-400 hover:underline" @click="openCall = c.id">open</button></td>
            </tr>
            <tr v-if="!detail.agentCalls.length"><td colspan="8" class="py-4 text-center text-gray-500">No LLM calls in this cycle.</td></tr>
          </tbody>
        </table>
        <p v-if="otherCalls.length" class="mt-2 text-xs text-gray-500">{{ otherCalls.length }} portfolio-level calls (scout, PM, risk, CIO).</p>
      </div>

      <div v-if="detail.events.length" class="card">
        <div class="card-header"><h2 class="card-title">Journal (non-LLM steps)</h2></div>
        <ul class="space-y-1 text-xs">
          <li v-for="e in detail.events" :key="e.id" class="flex gap-2">
            <span class="whitespace-nowrap text-gray-500">{{ dateTime(e.createdAt) }}</span>
            <FundStatusBadge :value="e.severity" />
            <span class="font-mono text-gray-400">{{ e.eventType }}</span>
            <span v-if="e.symbol" class="font-semibold text-gray-200">{{ e.symbol }}</span>
            <span class="text-gray-300">{{ e.message }}</span>
          </li>
        </ul>
      </div>
    </template>
    <FundAgentCallModal :call-id="openCall" @close="openCall = null" />
  </div>
</template>
