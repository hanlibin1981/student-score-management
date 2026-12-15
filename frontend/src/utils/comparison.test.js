import { describe, expect, it } from 'vitest'
import { deltaClass, formatDelta, formatRankDelta } from './comparison'

describe('comparison formatting', () => {
  it('formats score deltas', () => {
    expect(formatDelta(null)).toBe('—')
    expect(formatDelta(30)).toBe('+30')
    expect(formatDelta(-1.3)).toBe('-1.3')
    expect(formatDelta(0)).toBe('0')
  })

  it('formats rank deltas', () => {
    expect(formatRankDelta(null)).toBe('—')
    expect(formatRankDelta(8)).toBe('↑8')
    expect(formatRankDelta(-5)).toBe('↓5')
    expect(formatRankDelta(0)).toBe('持平')
  })

  it('classifies deltas for colors', () => {
    expect(deltaClass(1)).toBe('up')
    expect(deltaClass(-1)).toBe('down')
    expect(deltaClass(0)).toBe('flat')
    expect(deltaClass(null)).toBe('flat')
  })
})
