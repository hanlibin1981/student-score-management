-- ============================================================
-- 清理三门演示课程及其考试、成绩
--   高等数学 (CS101)
--   数据结构 (CS102)
--   大学英语 (EN101)
--
-- 执行：
--   mysql -uroot score_db < remove-demo-courses.sql
-- 或使用带备份和校验的包装脚本：
--   ./remove-demo-courses.sh
--
-- 不删除：
--   - exam_session：场次可能仍被其他课程使用，保留
--   - exam_result：场次级总分/排名可能是其他科目的权威数据，保留
--   - student / sys_user：学生和账号保留
--   - 其他课程、考试、成绩
-- ============================================================

START TRANSACTION;

CREATE TEMPORARY TABLE tmp_target_course (
    course_code VARCHAR(20)  NOT NULL,
    name        VARCHAR(100) NOT NULL,
    PRIMARY KEY (course_code, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO tmp_target_course (course_code, name) VALUES
    ('CS101', '高等数学'),
    ('CS102', '数据结构'),
    ('EN101', '大学英语');

CREATE TEMPORARY TABLE tmp_target_course_id (
    id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT INTO tmp_target_course_id (id)
SELECT c.id
FROM course c
JOIN tmp_target_course t
  ON c.course_code = t.course_code
 AND c.name = t.name;

CREATE TEMPORARY TABLE tmp_target_exam_id (
    id BIGINT NOT NULL PRIMARY KEY
) ENGINE=InnoDB;

INSERT INTO tmp_target_exam_id (id)
SELECT e.id
FROM exam e
JOIN tmp_target_course_id t ON e.course_id = t.id;

-- 先删成绩，再删考试，最后删课程
DELETE sc FROM score sc
JOIN tmp_target_exam_id t ON sc.exam_id = t.id;

DELETE e FROM exam e
JOIN tmp_target_exam_id t ON e.id = t.id;

DELETE c FROM course c
JOIN tmp_target_course_id t ON c.id = t.id;

COMMIT;

-- 结果核对：三项都应为 0
SELECT 'remaining_target_courses' AS metric, COUNT(*) AS value
FROM course c
JOIN tmp_target_course t
  ON c.course_code = t.course_code
 AND c.name = t.name
UNION ALL
SELECT 'remaining_target_exams', COUNT(*)
FROM exam e
JOIN tmp_target_course_id t ON e.course_id = t.id
UNION ALL
SELECT 'remaining_target_scores', COUNT(*)
FROM score sc
JOIN tmp_target_exam_id t ON sc.exam_id = t.id;
