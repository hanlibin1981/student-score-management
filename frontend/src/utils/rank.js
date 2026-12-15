/**
 * 排名可能为空（成绩单未导入），统一显示为破折号。
 * @param {number|null|undefined} rank
 * @returns {number|string}
 */
export function formatRank(rank) {
  return rank === null || rank === undefined || rank === '' ? '—' : rank
}
