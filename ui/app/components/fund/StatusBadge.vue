<script setup lang="ts">
/** Colored pill for statuses/verdicts. Color is never the only signal: the label is always shown. */
const props = defineProps<{ value: string | null | undefined }>()

const cls = computed(() => {
  const v = (props.value || '').toUpperCase()
  if (['EXECUTED', 'COMPLETED', 'APPROVE', 'BUY', 'ADD', 'ACTIVE', 'BULLISH'].includes(v)) return 'badge-green'
  if (['REJECTED', 'FAILED', 'VETO', 'REJECT', 'RULE_BLOCK', 'SELL', 'STOP_LOSS', 'BEARISH', 'ERROR'].includes(v)) return 'badge-red'
  if (['SKIPPED', 'PENDING', 'REDUCE', 'TRIM', 'WARN', 'RUNNING', 'NEUTRAL', 'TAKE_PROFIT', 'TRAILING_STOP'].includes(v)) return 'badge-yellow'
  return 'badge-blue'
})
</script>

<template>
  <span :class="cls">{{ value || '—' }}</span>
</template>
