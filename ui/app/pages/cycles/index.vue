<script setup lang="ts">
import type { FundCycle } from '~/types/fund'

const fund = useFund()
const cycles = ref<FundCycle[]>([])
const includeRisk = ref(false)
const error = ref('')

async function load() {
  try {
    cycles.value = await fund.cycles(200, includeRisk.value)
    error.value = ''
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
}
watch(includeRisk, load)
onMounted(load)
</script>

<template>
  <div class="space-y-4">
    <div class="flex items-center justify-between">
      <div>
        <h1 class="text-2xl font-bold text-white">Cycles</h1>
        <p class="text-sm text-gray-400">Every run of the fund. Open one to see each agent's input, answer and verdict.</p>
      </div>
      <label class="flex items-center gap-2 text-sm text-gray-300">
        <input v-model="includeRisk" type="checkbox" class="rounded border-gray-600 bg-gray-800"> Show risk checks
      </label>
    </div>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>
    <div class="card overflow-x-auto p-0">
      <table class="w-full text-left text-sm">
        <thead class="text-xs uppercase text-gray-400">
          <tr><th class="px-4 py-3">Started</th><th>Type</th><th>Trigger</th><th>Status</th><th>Duration</th><th>LLM</th><th>Cost</th><th class="w-1/2">Summary</th></tr>
        </thead>
        <tbody>
          <tr v-for="c in cycles" :key="c.id" class="cursor-pointer border-t border-gray-800 align-top hover:bg-gray-800/50"
              @click="navigateTo(`/cycles/${c.id}`)">
            <td class="px-4 py-2 whitespace-nowrap text-gray-300">{{ dateTime(c.startedAt) }}</td>
            <td class="font-medium text-gray-200">{{ c.type }}</td>
            <td class="text-gray-400">{{ c.triggerSource }}</td>
            <td><FundStatusBadge :value="c.status" /></td>
            <td class="text-gray-400">{{ duration(c.startedAt, c.finishedAt) }}</td>
            <td class="text-gray-400">{{ c.llmCalls }}</td>
            <td class="text-gray-400">{{ money(c.costUsd) }}</td>
            <td class="py-2 pr-4 text-xs text-gray-400">{{ c.summary || c.error }}</td>
          </tr>
          <tr v-if="!cycles.length"><td colspan="8" class="px-4 py-6 text-center text-gray-500">No cycles yet.</td></tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
