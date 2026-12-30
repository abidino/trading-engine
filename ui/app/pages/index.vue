<script setup lang="ts">
import type { NavSnapshot, Overview } from '~/types/fund'

const fund = useFund()
const overview = ref<Overview | null>(null)
const nav = ref<NavSnapshot[]>([])
const error = ref('')
const message = ref('')
const loading = ref(true)
let timer: ReturnType<typeof setInterval> | undefined

async function load() {
  try {
    const [o, n] = await Promise.all([fund.overview(), fund.nav()])
    overview.value = o
    nav.value = n
    error.value = ''
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  load()
  timer = setInterval(load, 30_000)
})
onBeforeUnmount(() => clearInterval(timer))

/** End-of-day points plus a live point for today when today's close is not stored yet. */
const points = computed(() => {
  const pts = nav.value.map(n => ({ date: n.asOfDate, fund: n.equity, bench: n.benchmarkEquity }))
  const o = overview.value
  if (o) {
    const today = new Date().toISOString().slice(0, 10)
    if (!pts.length || pts[pts.length - 1]!.date !== today) {
      pts.push({ date: `${today} (live)`, fund: o.equity, bench: o.benchmarkEquity })
    }
  }
  return pts
})

const excess = computed(() => {
  const o = overview.value
  if (!o || o.benchmarkReturnPct === null) return null
  return o.totalReturnPct - o.benchmarkReturnPct
})

async function tick() {
  message.value = ''
  try {
    const r = await fund.tick()
    message.value = `${r.action}: ${r.detail}`
    await load()
  } catch (e: unknown) {
    message.value = e instanceof Error ? e.message : String(e)
  }
}

async function runDecision() {
  message.value = ''
  try {
    const r = await fund.run('DECISION', false)
    message.value = r.action === 'STARTED' ? 'Decision cycle started — it takes a few minutes.' : `${r.action}: ${r.detail}`
    await load()
  } catch (e: unknown) {
    message.value = e instanceof Error ? e.message : String(e)
  }
}
</script>

<template>
  <div class="space-y-6">
    <div class="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h1 class="text-2xl font-bold text-white">Fund overview</h1>
        <p class="text-sm text-gray-400">
          Autonomous paper fund trading US stocks.
          <span v-if="overview">Started {{ dateTime(overview.inceptionAt) }} with {{ money(overview.startingCash) }}.</span>
          <span v-if="overview && !overview.live" class="text-yellow-400">Live prices unavailable — showing last stored prices.</span>
        </p>
      </div>
      <div class="flex items-center gap-2">
        <span v-if="overview?.busy" class="badge-yellow">cycle running</span>
        <button class="btn-secondary" @click="tick">Tick now</button>
        <button class="btn-primary" :disabled="overview?.busy" @click="runDecision">Run decision cycle</button>
      </div>
    </div>
    <p v-if="message" class="text-sm text-blue-300">{{ message }}</p>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>
    <div v-if="loading" class="text-gray-400">Loading…</div>

    <template v-if="overview">
      <div class="grid grid-cols-2 gap-4 lg:grid-cols-5">
        <div class="card">
          <div class="stat-label">Equity</div>
          <div class="stat-value text-white">{{ money(overview.equity) }}</div>
          <div class="text-sm" :class="signClass(overview.totalReturnPct)">{{ pct(overview.totalReturnPct) }} since start</div>
        </div>
        <div class="card">
          <div class="stat-label">{{ overview.benchmarkSymbol }} buy &amp; hold</div>
          <div class="stat-value text-white">{{ money(overview.benchmarkEquity) }}</div>
          <div class="text-sm" :class="signClass(overview.benchmarkReturnPct)">{{ pct(overview.benchmarkReturnPct) }} since start</div>
        </div>
        <div class="card">
          <div class="stat-label">Fund vs benchmark</div>
          <div class="stat-value" :class="signClass(excess)">{{ excess === null ? '—' : pct(excess) }}</div>
          <div class="text-sm text-gray-400">percentage points</div>
        </div>
        <div class="card">
          <div class="stat-label">Cash / invested</div>
          <div class="stat-value text-white">{{ money(overview.cash) }}</div>
          <div class="text-sm text-gray-400">{{ money(overview.positionsValue) }} in {{ overview.holdings.length }} positions</div>
        </div>
        <div class="card">
          <div class="stat-label">Drawdown · realized P/L</div>
          <div class="stat-value" :class="overview.drawdownPct > 0 ? 'text-loss' : 'text-white'">{{ pct(-overview.drawdownPct) }}</div>
          <div class="text-sm" :class="signClass(overview.realizedPnl)">{{ money(overview.realizedPnl) }} realized</div>
          <div class="text-xs text-gray-500">{{ money(overview.commissionsPaid) }} commissions paid</div>
        </div>
      </div>

      <div class="card">
        <div class="card-header">
          <h2 class="card-title">Equity vs {{ overview.benchmarkSymbol }}</h2>
          <span class="text-xs text-gray-500">{{ overview.llmCalls }} LLM calls so far · {{ money(overview.llmCostUsd) }} tracked cost</span>
        </div>
        <FundEquityChart :points="points" :benchmark="overview.benchmarkSymbol" />
      </div>

      <div v-if="overview.marketBrief" class="card">
        <div class="card-header"><h2 class="card-title">Market brief (macro &amp; sentiment analyst)</h2></div>
        <FundMarketBrief :report="overview.marketBrief" />
      </div>

      <div class="card">
        <div class="card-header"><h2 class="card-title">Open positions</h2></div>
        <div v-if="!overview.holdings.length" class="text-sm text-gray-400">No open positions — the fund is in cash.</div>
        <div v-else class="overflow-x-auto">
          <table class="w-full text-left text-sm">
            <thead class="text-xs uppercase text-gray-400">
              <tr>
                <th class="py-2">Symbol</th><th>Qty</th><th>Avg cost</th><th>Last</th><th>Value</th><th>Weight</th>
                <th>P/L</th><th>Stop</th><th>Target</th><th>Days</th><th class="w-1/3">Thesis</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="h in overview.holdings" :key="h.symbol" class="border-t border-gray-800 align-top">
                <td class="py-2 font-semibold text-white">
                  <NuxtLink :to="`/decisions?symbol=${h.symbol}`" class="hover:underline">{{ h.symbol }}</NuxtLink>
                  <div class="text-[11px] font-normal text-gray-500">{{ h.sector || '' }}</div>
                </td>
                <td>{{ qty(h.quantity) }}</td>
                <td>{{ num(h.avgCost) }}</td>
                <td>{{ num(h.price) }}</td>
                <td>{{ money(h.marketValue) }}</td>
                <td>{{ num(h.weightPct, 1) }}%</td>
                <td :class="signClass(h.pnlPct)">{{ pct(h.pnlPct) }}</td>
                <td>{{ num(h.stopLoss) }}</td>
                <td>{{ num(h.takeProfit) }}</td>
                <td>{{ h.daysHeld }}</td>
                <td class="text-xs text-gray-400">{{ h.thesis }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="grid gap-4 lg:grid-cols-2">
        <div class="card">
          <div class="card-header"><h2 class="card-title">Latest memo from the CIO</h2></div>
          <div v-if="overview.latestMemo">
            <div class="mb-1 text-sm font-semibold text-gray-200">{{ overview.latestMemo.title }}</div>
            <div class="mb-2 text-xs text-gray-500">{{ overview.latestMemo.kind }} · {{ dateTime(overview.latestMemo.createdAt) }}</div>
            <p class="whitespace-pre-line text-sm text-gray-300">{{ overview.latestMemo.body }}</p>
          </div>
          <p v-else class="text-sm text-gray-400">No memo yet.</p>
        </div>
        <div class="card">
          <div class="card-header">
            <h2 class="card-title">Recent cycles</h2>
            <NuxtLink to="/cycles" class="text-xs text-blue-400 hover:underline">All cycles</NuxtLink>
          </div>
          <div v-if="!overview.recentCycles.length" class="text-sm text-gray-400">No cycles yet.</div>
          <ul class="space-y-2">
            <li v-for="c in overview.recentCycles" :key="c.id" class="rounded-lg border border-gray-800 p-3">
              <NuxtLink :to="`/cycles/${c.id}`" class="block">
                <div class="flex items-center justify-between text-sm">
                  <span class="font-medium text-gray-200">{{ c.type }} <span class="text-xs text-gray-500">· {{ c.triggerSource }}</span></span>
                  <FundStatusBadge :value="c.status" />
                </div>
                <div class="text-xs text-gray-500">{{ dateTime(c.startedAt) }} · {{ duration(c.startedAt, c.finishedAt) }} · {{ c.llmCalls }} LLM calls</div>
                <div class="mt-1 text-xs text-gray-400">{{ c.summary || c.error }}</div>
              </NuxtLink>
            </li>
          </ul>
        </div>
      </div>
    </template>
  </div>
</template>
