<script setup lang="ts">
import type { TradeDecision } from '~/types/fund'

const route = useRoute()
const fund = useFund()
const decisions = ref<TradeDecision[]>([])
const symbol = ref(String(route.query.symbol || ''))
const status = ref('')
const error = ref('')

async function load() {
  try {
    decisions.value = await fund.decisions(500, symbol.value.trim().toUpperCase() || undefined)
    error.value = ''
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
}
onMounted(load)

const filtered = computed(() => decisions.value.filter(d => !status.value || d.status === status.value))
const scored = computed(() => decisions.value.filter(d => d.evalExcessPct !== null && (d.action === 'BUY' || d.action === 'ADD')))
const hitRate = computed(() => scored.value.length ? scored.value.filter(d => d.evalExcessPct! > 0).length / scored.value.length * 100 : null)
</script>

<template>
  <div class="space-y-4">
    <div>
      <h1 class="text-2xl font-bold text-white">Decisions</h1>
      <p class="text-sm text-gray-400">
        Every trade idea and what happened to it. After 7 days each one is scored against the benchmark:
        <em>excess</em> = the stock's move minus SPY's move (positive is good for buys, negative is good for sells).
      </p>
    </div>
    <div class="flex flex-wrap items-end gap-3">
      <div>
        <label class="input-label">Symbol</label>
        <input v-model="symbol" class="input w-32" placeholder="e.g. AAPL" @keyup.enter="load">
      </div>
      <div>
        <label class="input-label">Status</label>
        <select v-model="status" class="input w-40">
          <option value="">All</option>
          <option v-for="s in ['EXECUTED', 'PENDING', 'REJECTED', 'SKIPPED', 'HOLD', 'EXPIRED', 'CANCELLED', 'FAILED']" :key="s" :value="s">{{ s }}</option>
        </select>
      </div>
      <button class="btn-secondary" @click="load">Apply</button>
      <div v-if="hitRate !== null" class="ml-auto text-sm text-gray-300">
        Scored buys beating the benchmark: <span :class="signClass(hitRate - 50)">{{ num(hitRate, 0) }}%</span> of {{ scored.length }}
      </div>
    </div>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>
    <div class="card overflow-x-auto p-0">
      <table class="w-full text-left text-sm">
        <thead class="text-xs uppercase text-gray-400">
          <tr><th class="px-4 py-3">Time</th><th>Symbol</th><th>Action</th><th>Status</th><th>Price</th><th>Amount</th><th class="w-1/3">Thesis</th><th>Return</th><th>Excess</th><th /></tr>
        </thead>
        <tbody>
          <tr v-for="d in filtered" :key="d.id" class="border-t border-gray-800 align-top">
            <td class="px-4 py-2 whitespace-nowrap text-gray-400">{{ dateTime(d.createdAt) }}</td>
            <td class="font-semibold text-white">{{ d.symbol }}</td>
            <td><FundStatusBadge :value="d.action" /></td>
            <td><FundStatusBadge :value="d.status" /><div class="mt-1 max-w-xs text-[11px] text-gray-500">{{ d.statusReason }}</div></td>
            <td>{{ num(d.priceAtDecision) }}<div v-if="d.limitPrice" class="text-[11px] text-yellow-300">limit {{ num(d.limitPrice) }}</div></td>
            <td>{{ money(d.approvedNotional ?? d.proposedNotional) }}</td>
            <td class="py-2 text-xs text-gray-400">{{ d.pmThesis }}</td>
            <td :class="signClass(d.evalReturnPct)">{{ pct(d.evalReturnPct) }}</td>
            <td :class="signClass(d.evalExcessPct)">{{ pct(d.evalExcessPct) }}</td>
            <td class="pr-4"><NuxtLink :to="`/cycles/${d.cycleId}`" class="text-xs text-blue-400 hover:underline">cycle</NuxtLink></td>
          </tr>
          <tr v-if="!filtered.length"><td colspan="10" class="px-4 py-6 text-center text-gray-500">No decisions.</td></tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
