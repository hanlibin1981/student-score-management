import { describe, expect, it } from 'vitest'
import { formatRank } from './rank'

describe('formatRank', () => {
  it('returns an em dash for missing ranks', () => {
    expect(formatRank(null)).toBe('—')
    expect(formatRank(undefined)).toBe('—')
  })

  it('returns the rank when present', () => {
    expect(formatRank(10)).toBe(10)
  })
})
