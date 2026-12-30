<script setup lang="ts">
import type { AnalystReport } from '~/types/fund'

/** The macro & sentiment analyst's market brief (regime, drivers, risks, sectors, guidance). */
const props = defineProps<{ report: AnalystReport }>()

const data = computed<Record<string, unknown>>(() => {
  try {
    return props.report.payload ? JSON.parse(props.report.payload) : {}
  } catch {
    return {}
  }
})

function list(key: string): string[] {
  const v = data.value[key]
  return Array.isArray(v) ? v.map(String) : []
}

function text(key: string): string {
  const v = data.value[key]
  return typeof v === 'string' ? v : ''
}

const regimeClass = computed(() => ({
  RISK_ON: 'badge-green',
  RISK_OFF: 'badge-red',
}[props.report.stance || ''] || 'badge-yellow'))
</script>

<template>
  <div>
    <div class="mb-2 flex flex-wrap items-center gap-2 text-sm">
      <span :class="regimeClass">{{ report.stance }}</span>
      <span class="text-gray-400">confidence {{ num(report.conviction) }}</span>
      <span class="text-xs text-gray-500">{{ dateTime(report.createdAt) }}</span>
    </div>
    <p class="text-sm text-gray-300">{{ text('summary') || report.summary }}</p>
    <div class="mt-3 grid gap-3 text-xs md:grid-cols-2">
      <div v-if="list('macroDrivers').length">
        <div class="input-label">Macro drivers</div>
        <ul class="list-disc space-y-0.5 pl-4 text-gray-300"><li v-for="d in list('macroDrivers')" :key="d">{{ d }}</li></ul>
      </div>
      <div v-if="list('risks').length">
        <div class="input-label">Risks</div>
        <ul class="list-disc space-y-0.5 pl-4 text-gray-300"><li v-for="d in list('risks')" :key="d">{{ d }}</li></ul>
      </div>
      <div v-if="list('favoredSectors').length || list('avoidSectors').length">
        <div class="input-label">Sectors</div>
        <p class="text-gray-300">Favoured: {{ list('favoredSectors').join(', ') || '—' }}</p>
        <p class="text-gray-300">Avoid: {{ list('avoidSectors').join(', ') || '—' }}</p>
      </div>
      <div v-if="text('socialHeat')">
        <div class="input-label">Retail / Reddit</div>
        <p class="text-gray-300">{{ text('socialHeat') }}</p>
      </div>
    </div>
    <p v-if="text('guidance')" class="mt-3 text-sm text-blue-300">Guidance: {{ text('guidance') }}</p>
  </div>
</template>
