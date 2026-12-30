<script setup lang="ts">
import type { CycleType, FundConfig } from '~/types/fund'

const fund = useFund()
const config = ref<FundConfig | null>(null)
const message = ref('')
const error = ref('')
const resetCash = ref(1000)
const resetConfirm = ref('')

onMounted(async () => {
  try {
    config.value = await fund.config()
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
})

async function run(type: CycleType, forceScout = false) {
  message.value = ''
  try {
    const r = await fund.run(type, forceScout)
    message.value = `${r.action}: ${r.detail}`
  } catch (e: unknown) {
    message.value = e instanceof Error ? e.message : String(e)
  }
}

async function reset() {
  if (resetConfirm.value !== 'RESET') return
  try {
    const r = await fund.reset(resetCash.value)
    message.value = r.message
    resetConfirm.value = ''
  } catch (e: unknown) {
    message.value = e instanceof Error ? e.message : String(e)
  }
}

const sections = computed(() => {
  if (!config.value) return []
  return Object.entries(config.value).map(([k, v]) => ({ key: k, value: v }))
})
</script>

<template>
  <div class="space-y-6">
    <div>
      <h1 class="text-2xl font-bold text-white">Settings &amp; operations</h1>
      <p class="text-sm text-gray-400">Limits are configured on the backend (application.yml / environment). This page shows the live values.</p>
    </div>
    <p v-if="message" class="text-sm text-blue-300">{{ message }}</p>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>

    <div class="card">
      <div class="card-header"><h2 class="card-title">Run a cycle now</h2></div>
      <p class="mb-3 text-sm text-gray-400">
        Normally the scheduler does this on its own (pre-open check of the holdings at 08:45 ET, decisions at 09:45,
        12:30 and 15:15 ET, risk checks every 10 minutes, daily close after 16:10, weekly review on Friday). Manual runs
        ignore the schedule.
      </p>
      <div class="flex flex-wrap gap-2">
        <button class="btn-secondary" @click="run('PRE_OPEN')">Pre-open check</button>
        <button class="btn-primary" @click="run('DECISION', true)">Decision cycle (with fresh scouting)</button>
        <button class="btn-secondary" @click="run('DECISION')">Decision cycle</button>
        <button class="btn-secondary" @click="run('RISK_CHECK')">Risk check</button>
        <button class="btn-secondary" @click="run('DAILY_CLOSE')">Daily close</button>
        <button class="btn-secondary" @click="run('WEEKLY_REVIEW')">Weekly review</button>
      </div>
    </div>

    <div class="card">
      <div class="card-header"><h2 class="card-title">Configuration</h2></div>
      <div class="grid gap-3 lg:grid-cols-2">
        <div v-for="s in sections" :key="s.key" class="field-group">
          <div class="field-group-title">{{ s.key }}</div>
          <pre class="whitespace-pre-wrap break-words font-mono text-xs text-gray-300">{{ typeof s.value === 'object' ? JSON.stringify(s.value, null, 2) : s.value }}</pre>
        </div>
      </div>
    </div>

    <div class="card border-red-900">
      <div class="card-header"><h2 class="card-title text-red-300">Reset the fund</h2></div>
      <p class="mb-3 text-sm text-gray-400">Deletes every position, trade, decision, memo, lesson and log, and starts a new fund with the given cash.</p>
      <div class="flex flex-wrap items-end gap-3">
        <div><label class="input-label">Starting cash (USD)</label><input v-model.number="resetCash" type="number" min="1" class="input w-36"></div>
        <div><label class="input-label">Type RESET to confirm</label><input v-model="resetConfirm" class="input w-36"></div>
        <button class="btn-danger" :disabled="resetConfirm !== 'RESET'" @click="reset">Reset</button>
      </div>
    </div>
  </div>
</template>
