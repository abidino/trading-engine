import { describe, expect, it } from 'vitest'
import { duration, money, pct, signClass } from '../app/utils/format'

describe('format helpers', () => {
  it('formats money and signed percentages', () => {
    expect(money(1234.5)).toBe('$1,234.50')
    expect(money(null)).toBe('—')
    expect(pct(2.345)).toBe('+2.35%')
    expect(pct(-1)).toBe('-1.00%')
  })

  it('colors signs and measures durations', () => {
    expect(signClass(1)).toBe('text-profit')
    expect(signClass(-1)).toBe('text-loss')
    expect(signClass(0)).toBe('text-gray-300')
    expect(duration('2027-01-06T14:00:00Z', '2027-01-06T14:02:05Z')).toBe('2m 5s')
    expect(duration('2027-01-06T14:00:00Z', null)).toBe('running')
  })
})
