<script setup lang="ts">
/**
 * Fund equity vs the benchmark (same starting cash, buy & hold), one shared USD axis.
 * Two series: legend + direct end labels; crosshair tooltip on hover; table view toggle.
 */
interface Point { date: string, fund: number, bench: number | null }

const props = defineProps<{ points: Point[], benchmark: string }>()

const W = 720
const H = 260
const PAD = { top: 16, right: 92, bottom: 28, left: 56 }
const showTable = ref(false)
const hover = ref<number | null>(null)

const values = computed(() => {
  const v: number[] = []
  for (const p of props.points) {
    v.push(p.fund)
    if (p.bench !== null) v.push(p.bench)
  }
  return v
})

const yDomain = computed<[number, number]>(() => {
  if (!values.value.length) return [0, 1]
  let lo = Math.min(...values.value)
  let hi = Math.max(...values.value)
  if (hi - lo < 1) { lo -= 5; hi += 5 }
  const pad = (hi - lo) * 0.1
  return [lo - pad, hi + pad]
})

function x(i: number): number {
  const n = props.points.length
  return n <= 1 ? PAD.left + (W - PAD.left - PAD.right) / 2 : PAD.left + (i / (n - 1)) * (W - PAD.left - PAD.right)
}

function y(v: number): number {
  const [lo, hi] = yDomain.value
  return PAD.top + (1 - (v - lo) / (hi - lo)) * (H - PAD.top - PAD.bottom)
}

const yTicks = computed(() => {
  const [lo, hi] = yDomain.value
  const step = niceStep((hi - lo) / 4)
  const ticks: number[] = []
  for (let t = Math.ceil(lo / step) * step; t <= hi; t += step) ticks.push(t)
  return ticks
})

function niceStep(raw: number): number {
  const p = Math.pow(10, Math.floor(Math.log10(raw)))
  const f = raw / p
  return (f < 1.5 ? 1 : f < 3 ? 2 : f < 7 ? 5 : 10) * p
}

function path(key: 'fund' | 'bench'): string {
  let d = ''
  props.points.forEach((p, i) => {
    const v = p[key]
    if (v === null) return
    d += `${d ? 'L' : 'M'}${x(i).toFixed(1)},${y(v).toFixed(1)}`
  })
  return d
}

const xLabels = computed(() => {
  const n = props.points.length
  if (!n) return []
  const idx = n <= 6 ? [...Array(n).keys()] : [0, Math.round((n - 1) / 3), Math.round(2 * (n - 1) / 3), n - 1]
  return idx.map(i => ({ i, label: props.points[i]!.date.slice(5) }))
})

const last = computed(() => props.points[props.points.length - 1])

function onMove(e: MouseEvent) {
  const svg = (e.currentTarget as SVGElement).getBoundingClientRect()
  const px = ((e.clientX - svg.left) / svg.width) * W
  const n = props.points.length
  if (!n) return
  const i = Math.round(((px - PAD.left) / (W - PAD.left - PAD.right)) * (n - 1))
  hover.value = Math.max(0, Math.min(n - 1, i))
}

const fmt = (v: number | null) => v === null ? '—' : `$${v.toFixed(2)}`
</script>

<template>
  <div class="equity-chart">
    <div class="mb-2 flex items-center justify-between">
      <div class="flex items-center gap-4 text-xs text-gray-300">
        <span class="flex items-center gap-1.5"><span class="swatch" style="background: var(--series-1)" />Fund</span>
        <span class="flex items-center gap-1.5"><span class="swatch" style="background: var(--series-2)" />{{ benchmark }} buy &amp; hold</span>
      </div>
      <button class="text-xs text-gray-400 underline-offset-2 hover:text-gray-200 hover:underline" @click="showTable = !showTable">
        {{ showTable ? 'Show chart' : 'Show table' }}
      </button>
    </div>

    <div v-if="!points.length" class="flex h-40 items-center justify-center text-sm text-gray-500">
      No end-of-day valuations yet — the first point appears after the first daily close.
    </div>

    <table v-else-if="showTable" class="w-full text-left text-sm">
      <thead class="text-xs text-gray-400">
        <tr><th class="py-1">Date</th><th>Fund</th><th>{{ benchmark }} buy &amp; hold</th></tr>
      </thead>
      <tbody>
        <tr v-for="p in points" :key="p.date" class="border-t border-gray-800">
          <td class="py-1 text-gray-300">{{ p.date }}</td><td>{{ fmt(p.fund) }}</td><td>{{ fmt(p.bench) }}</td>
        </tr>
      </tbody>
    </table>

    <svg v-else :viewBox="`0 0 ${W} ${H}`" class="h-auto w-full" role="img"
         :aria-label="`Fund equity versus ${benchmark}`" @mousemove="onMove" @mouseleave="hover = null">
      <g>
        <line v-for="t in yTicks" :key="t" :x1="PAD.left" :x2="W - PAD.right" :y1="y(t)" :y2="y(t)" class="grid" />
        <text v-for="t in yTicks" :key="`l${t}`" :x="PAD.left - 8" :y="y(t) + 4" text-anchor="end" class="axis">${{ t.toFixed(0) }}</text>
        <text v-for="l in xLabels" :key="`x${l.i}`" :x="x(l.i)" :y="H - 8" text-anchor="middle" class="axis">{{ l.label }}</text>
      </g>
      <path :d="path('bench')" class="line" style="stroke: var(--series-2)" />
      <path :d="path('fund')" class="line" style="stroke: var(--series-1)" />
      <template v-if="last">
        <circle :cx="x(points.length - 1)" :cy="y(last.fund)" r="4" class="dot" style="fill: var(--series-1)" />
        <text :x="x(points.length - 1) + 8" :y="y(last.fund) + 4" class="end-label">Fund {{ fmt(last.fund) }}</text>
        <template v-if="last.bench !== null">
          <circle :cx="x(points.length - 1)" :cy="y(last.bench)" r="4" class="dot" style="fill: var(--series-2)" />
          <text :x="x(points.length - 1) + 8" :y="y(last.bench) + (Math.abs(y(last.bench) - y(last.fund)) < 14 ? (last.bench < last.fund ? 16 : -8) : 4)" class="end-label">{{ benchmark }} {{ fmt(last.bench) }}</text>
        </template>
      </template>
      <g v-if="hover !== null">
        <line :x1="x(hover)" :x2="x(hover)" :y1="PAD.top" :y2="H - PAD.bottom" class="crosshair" />
        <circle :cx="x(hover)" :cy="y(points[hover]!.fund)" r="4" class="dot" style="fill: var(--series-1)" />
        <circle v-if="points[hover]!.bench !== null" :cx="x(hover)" :cy="y(points[hover]!.bench!)" r="4" class="dot" style="fill: var(--series-2)" />
        <g :transform="`translate(${Math.min(x(hover) + 10, W - 190)}, ${PAD.top})`">
          <rect width="180" height="56" rx="6" class="tooltip" />
          <text x="10" y="18" class="tt-title">{{ points[hover]!.date }}</text>
          <text x="10" y="34" class="tt-text">Fund {{ fmt(points[hover]!.fund) }}</text>
          <text x="10" y="49" class="tt-text">{{ benchmark }} {{ fmt(points[hover]!.bench) }}</text>
        </g>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.equity-chart {
  --series-1: #338ced;
  --series-2: #e76624;
  --text-primary: #efefef;
  --text-secondary: #9c9c9c;
  --grid: #263042;
}
.swatch { display: inline-block; width: 10px; height: 10px; border-radius: 2px; }
.grid { stroke: var(--grid); stroke-width: 1; }
.axis { fill: var(--text-secondary); font-size: 11px; }
.line { fill: none; stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
.dot { stroke: #111827; stroke-width: 2; }
.end-label { fill: var(--text-primary); font-size: 11px; }
.crosshair { stroke: var(--text-secondary); stroke-width: 1; stroke-dasharray: 3 3; }
.tooltip { fill: #0b1220; stroke: #374151; }
.tt-title { fill: var(--text-primary); font-size: 12px; font-weight: 600; }
.tt-text { fill: var(--text-primary); font-size: 11px; }
</style>
