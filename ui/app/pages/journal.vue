<script setup lang="ts">
import type { FundEvent, FundMemo, Lesson } from '~/types/fund'

const fund = useFund()
const memos = ref<FundMemo[]>([])
const lessons = ref<Lesson[]>([])
const events = ref<FundEvent[]>([])
const kind = ref('')
const error = ref('')

async function load() {
  try {
    const [m, l, e] = await Promise.all([fund.memos(kind.value || undefined, 100), fund.lessons(), fund.events(300)])
    memos.value = m
    lessons.value = l
    events.value = e
    error.value = ''
  } catch (e: unknown) {
    error.value = e instanceof Error ? e.message : String(e)
  }
}
watch(kind, load)
onMounted(load)
</script>

<template>
  <div class="space-y-6">
    <div>
      <h1 class="text-2xl font-bold text-white">Journal</h1>
      <p class="text-sm text-gray-400">The CIO's memos, the lessons the fund learned from its weekly reviews, and the event log.</p>
    </div>
    <p v-if="error" class="text-sm text-loss">{{ error }}</p>

    <div class="card">
      <div class="card-header"><h2 class="card-title">Lessons (fed into every agent prompt while active)</h2></div>
      <p v-if="!lessons.length" class="text-sm text-gray-400">No lessons yet — the first weekly review writes them.</p>
      <ul class="space-y-2">
        <li v-for="l in lessons" :key="l.id" class="flex items-start gap-3 text-sm" :class="l.active ? 'text-gray-200' : 'text-gray-500 line-through'">
          <span class="badge-blue shrink-0">{{ l.category || 'GENERAL' }}</span>
          <span>{{ l.body }}</span>
          <span class="ml-auto shrink-0 text-xs text-gray-500">{{ dateTime(l.createdAt) }}</span>
        </li>
      </ul>
    </div>

    <div class="card">
      <div class="card-header">
        <h2 class="card-title">Memos</h2>
        <select v-model="kind" class="input w-36">
          <option value="">All</option><option value="CYCLE">Cycle</option><option value="DAILY">Daily</option><option value="WEEKLY">Weekly</option>
        </select>
      </div>
      <p v-if="!memos.length" class="text-sm text-gray-400">No memos yet.</p>
      <div class="space-y-4">
        <div v-for="m in memos" :key="m.id" class="border-t border-gray-800 pt-3">
          <div class="flex items-center gap-2 text-sm">
            <FundStatusBadge :value="m.kind" />
            <span class="font-semibold text-gray-200">{{ m.title }}</span>
            <span class="text-xs text-gray-500">{{ dateTime(m.createdAt) }}</span>
            <NuxtLink v-if="m.cycleId" :to="`/cycles/${m.cycleId}`" class="ml-auto text-xs text-blue-400 hover:underline">cycle</NuxtLink>
          </div>
          <p class="mt-1 whitespace-pre-line text-sm text-gray-300">{{ m.body }}</p>
        </div>
      </div>
    </div>

    <div class="card">
      <div class="card-header"><h2 class="card-title">Event log</h2></div>
      <ul class="space-y-1 text-xs">
        <li v-for="e in events" :key="e.id" class="flex gap-2">
          <span class="whitespace-nowrap text-gray-500">{{ dateTime(e.createdAt) }}</span>
          <FundStatusBadge :value="e.severity" />
          <span class="font-mono text-gray-400">{{ e.eventType }}</span>
          <span v-if="e.symbol" class="font-semibold text-gray-200">{{ e.symbol }}</span>
          <span class="text-gray-300">{{ e.message }}</span>
        </li>
      </ul>
    </div>
  </div>
</template>
