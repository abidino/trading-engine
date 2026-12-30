<script setup lang="ts">
import type { Trade } from '~/types/fund'

const fund = useFund()
const trades = ref<Trade[]>([])
const error = ref('')
onMounted(async () => {
  try {
    trades.value = await fund.trades(1000)
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
})

const sells = computed(() => trades.value.filter(t => t.realizedPnl !== null))
const wins = computed(() => sells.value.filter(t => t.realizedPnl! > 0).length)
const realized = computed(() => sells.value.reduce((s, t) => s + (t.realizedPnl || 0), 0))
const slippage = computed(() => trades.value.reduce((s, t) => s + (t.slippageCost || 0), 0))
const commissions = computed(() => trades.value.reduce((s, t) => s + (t.commission || 0), 0))
</script>

<template>
  <div class="space-y-4">
    <div>
      <h1 class="text-2xl font-bold text-white">Trades</h1>
      <p class="text-sm text-gray-400">Simulated fills. Prices include 5 bps slippage against the fund; every fill also pays the broker commission. Realized P/L is net of both commissions.</p>
    </div>
    <div class="grid grid-cols-2 gap-4 lg:grid-cols-5">
      <div class="card"><div class="stat-label">Fills</div><div class="stat-value text-white">{{ trades.length }}</div></div>
      <div class="card"><div class="stat-label">Realized P/L</div><div class="stat-value" :class="signClass(realized)">{{ money(realized) }}</div></div>
      <div class="card"><div class="stat-label">Winning exits</div><div class="stat-value text-white">{{ wins }} / {{ sells.length }}</div></div>
      <div class="card"><div class="stat-label">Slippage paid</div><div class="stat-value text-white">{{ money(slippage) }}</div></div>
      <div class="card"><div class="stat-label">Commissions paid</div><div class="stat-value text-white">{{ money(commissions) }}</div></div>
    </div>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>
    <div class="card overflow-x-auto p-0">
      <table class="w-full text-left text-sm">
        <thead class="text-xs uppercase text-gray-400">
          <tr><th class="px-4 py-3">Time</th><th>Side</th><th>Symbol</th><th>Qty</th><th>Price</th><th>Notional</th><th>Commission</th><th>Realized P/L</th><th>Reason</th><th /></tr>
        </thead>
        <tbody>
          <tr v-for="t in trades" :key="t.id" class="border-t border-gray-800">
            <td class="px-4 py-2 text-gray-400">{{ dateTime(t.executedAt) }}</td>
            <td><FundStatusBadge :value="t.side" /></td>
            <td class="font-semibold text-white">{{ t.symbol }}</td>
            <td>{{ qty(t.quantity) }}</td>
            <td>{{ num(t.price) }}</td>
            <td>{{ money(t.notional) }}</td>
            <td class="text-gray-400">{{ money(t.commission) }}</td>
            <td :class="signClass(t.realizedPnl)">{{ money(t.realizedPnl) }}</td>
            <td><FundStatusBadge :value="t.reason" /></td>
            <td class="pr-4"><NuxtLink v-if="t.cycleId" :to="`/cycles/${t.cycleId}`" class="text-xs text-blue-400 hover:underline">cycle</NuxtLink></td>
          </tr>
          <tr v-if="!trades.length"><td colspan="10" class="px-4 py-6 text-center text-gray-500">No trades yet.</td></tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
