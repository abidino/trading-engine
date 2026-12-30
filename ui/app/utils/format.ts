const usd = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', minimumFractionDigits: 2, maximumFractionDigits: 2 })

export function money(v: number | null | undefined): string {
  return v === null || v === undefined ? '—' : usd.format(v)
}

export function num(v: number | null | undefined, digits = 2): string {
  return v === null || v === undefined ? '—' : v.toLocaleString('en-US', { minimumFractionDigits: digits, maximumFractionDigits: digits })
}

export function pct(v: number | null | undefined, digits = 2, signed = true): string {
  if (v === null || v === undefined || Number.isNaN(v)) return '—'
  const s = v.toFixed(digits)
  return `${signed && v > 0 ? '+' : ''}${s}%`
}

export function qty(v: number | null | undefined): string {
  if (v === null || v === undefined) return '—'
  return v.toLocaleString('en-US', { maximumFractionDigits: 6 })
}

/** Tailwind text color for a signed number. */
export function signClass(v: number | null | undefined): string {
  if (v === null || v === undefined || v === 0) return 'text-gray-300'
  return v > 0 ? 'text-profit' : 'text-loss'
}

export function dateTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return d.toLocaleString('en-US', { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false })
}

export function duration(startIso: string, endIso: string | null): string {
  if (!endIso) return 'running'
  const s = Math.max(0, (new Date(endIso).getTime() - new Date(startIso).getTime()) / 1000)
  if (s < 60) return `${Math.round(s)}s`
  return `${Math.floor(s / 60)}m ${Math.round(s % 60)}s`
}

export function shortId(id: string | null | undefined): string {
  return id ? id.slice(0, 8) : '—'
}
