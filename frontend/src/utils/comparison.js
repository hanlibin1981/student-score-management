/**
 * @param {number|null|undefined} value
 * @returns {string}
 */
export function formatDelta(value) {
  if (value === null || value === undefined || value === '') return '—'
  const number = Number(value)
  if (Number.isNaN(number)) return '—'
  return `${number > 0 ? '+' : ''}${number}`
}

/**
 * 排名变化：正数表示名次前进。
 * @param {number|null|undefined} value
 * @returns {string}
 */
export function formatRankDelta(value) {
  if (value === null || value === undefined || value === '') return '—'
  const number = Number(value)
  if (Number.isNaN(number)) return '—'
  if (number > 0) return `↑${number}`
  if (number < 0) return `↓${Math.abs(number)}`
  return '持平'
}

/**
 * @param {number|null|undefined} value
 * @returns {'up'|'down'|'flat'}
 */
export function deltaClass(value) {
  if (value === null || value === undefined || value === '') return 'flat'
  const number = Number(value)
  if (Number.isNaN(number) || number === 0) return 'flat'
  return number > 0 ? 'up' : 'down'
}
