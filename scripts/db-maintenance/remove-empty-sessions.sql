-- ============================================================
-- 清理空考试场次
--
-- “空场次”定义：
--   1. 没有任何 exam 关联；
--   2. 没有任何 exam_result 汇总。
--
-- 只删除同时满足两条的场次。有汇总但无考试的场次会保留，
-- 避免丢掉已导入的总分/排名。
--
-- 执行：
--   mysql -uroot score_db < remove-empty-sessions.sql
-- 或：
--   ./remove-empty-sessions.sh
-- ============================================================

START TRANSACTION;

CREATE TEMPORARY TABLE tmp_empty_session (
    id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT INTO tmp_empty_session (id)
SELECT es.id
FROM exam_session es
WHERE NOT EXISTS (SELECT 1 FROM exam e WHERE e.session_id = es.id)
  AND NOT EXISTS (SELECT 1 FROM exam_result er WHERE er.session_id = es.id);

DELETE es FROM exam_session es
JOIN tmp_empty_session t ON es.id = t.id;

COMMIT;

-- 结果核对：应为 0
SELECT 'remaining_empty_sessions' AS metric, COUNT(*) AS value
FROM exam_session es
WHERE NOT EXISTS (SELECT 1 FROM exam e WHERE e.session_id = es.id)
  AND NOT EXISTS (SELECT 1 FROM exam_result er WHERE er.session_id = es.id);
