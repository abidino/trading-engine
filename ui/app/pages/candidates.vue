<script setup lang="ts">
import type { Candidate } from '~/types/fund'

const fund = useFund()
const candidates = ref<Candidate[]>([])
const error = ref('')
onMounted(async () => {
  try {
    candidates.value = await fund.candidates()
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
})
</script>

<template>
  <div class="space-y-4">
    <div>
      <h1 class="text-2xl font-bold text-white">Candidates</h1>
      <p class="text-sm text-gray-400">
        Each morning the scout screens TradingView (trend leaders, volume breakouts, pullbacks in uptrends) and Alpaca's most-active / top-gainer lists, code drops illiquid and penny
        names and ranks the rest by momentum, then the scout picks the names worth a full analysis today.
      </p>
    </div>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>
    <div class="card overflow-x-auto p-0">
      <table class="w-full text-left text-sm">
        <thead class="text-xs uppercase text-gray-400">
          <tr><th class="px-4 py-3">Symbol</th><th>Status</th><th>Score</th><th>Sources</th><th class="w-1/2">Scout thesis</th><th>Last scouted</th></tr>
        </thead>
        <tbody>
          <tr v-for="c in candidates" :key="c.id" class="border-t border-gray-800 align-top">
            <td class="px-4 py-2 font-semibold text-white">
              <NuxtLink :to="`/decisions?symbol=${c.symbol}`" class="hover:underline">{{ c.symbol }}</NuxtLink>
            </td>
            <td><FundStatusBadge :value="c.status" /></td>
            <td>{{ c.scoutScore ?? '—' }}</td>
            <td class="text-xs text-gray-400">{{ c.sources }}</td>
            <td class="py-2 text-xs text-gray-300">{{ c.scoutThesis }}</td>
            <td class="whitespace-nowrap text-gray-400">{{ dateTime(c.lastScoutedAt) }}</td>
          </tr>
          <tr v-if="!candidates.length"><td colspan="6" class="px-4 py-6 text-center text-gray-500">No candidates yet.</td></tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
