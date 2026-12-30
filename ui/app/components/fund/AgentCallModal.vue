<script setup lang="ts">
import type { AgentCall } from '~/types/fund'

/** Shows the exact system prompt, user prompt and raw answer of one LLM call. */
const props = defineProps<{ callId: string | null }>()
const emit = defineEmits<{ close: [] }>()
const fund = useFund()
const call = ref<AgentCall | null>(null)
const error = ref('')
const tab = ref<'response' | 'user' | 'system'>('response')

watch(() => props.callId, async (id) => {
  call.value = null
  error.value = ''
  tab.value = 'response'
  if (!id) return
  try {
    call.value = await fund.agentCall(id)
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
}, { immediate: true })

const pretty = computed(() => {
  const raw = call.value?.response || ''
  try {
    const start = raw.indexOf('{')
    const end = raw.lastIndexOf('}')
    return JSON.stringify(JSON.parse(raw.slice(start, end + 1)), null, 2)
  } catch {
    return raw
  }
})
</script>

<template>
  <div v-if="callId" class="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4" @click.self="emit('close')">
    <div class="flex max-h-[90vh] w-full max-w-4xl flex-col rounded-xl border border-gray-700 bg-gray-900">
      <div class="flex items-center justify-between border-b border-gray-800 px-5 py-3">
        <div>
          <div class="font-semibold text-white">{{ call?.agent }} <span v-if="call?.symbol" class="text-gray-400">· {{ call.symbol }}</span></div>
          <div v-if="call" class="text-xs text-gray-400">
            {{ call.provider }} / {{ call.model }} · {{ call.promptTokens }} in / {{ call.completionTokens }} out tokens ·
            {{ (call.latencyMs / 1000).toFixed(1) }}s · {{ money(call.costUsd) }}
          </div>
        </div>
        <button class="btn-secondary" @click="emit('close')">Close</button>
      </div>
      <div class="flex gap-2 border-b border-gray-800 px-5 py-2">
        <button :class="tab === 'response' ? 'chip chip-active' : 'chip'" @click="tab = 'response'">Answer</button>
        <button :class="tab === 'user' ? 'chip chip-active' : 'chip'" @click="tab = 'user'">Input (user prompt)</button>
        <button :class="tab === 'system' ? 'chip chip-active' : 'chip'" @click="tab = 'system'">Role (system prompt)</button>
      </div>
      <div class="overflow-auto p-5">
        <p v-if="error" class="text-sm text-loss">{{ error }}</p>
        <p v-if="call?.error" class="mb-3 text-sm text-loss">Error: {{ call.error }}</p>
        <pre v-if="call" class="whitespace-pre-wrap break-words font-mono text-xs text-gray-200">{{ tab === 'response' ? pretty : tab === 'user' ? call.userPrompt : call.systemPrompt }}</pre>
      </div>
    </div>
  </div>
</template>
