-- ============================================================
-- 成绩导入模板（场次 + 总分 + 两级排名）
--
-- 用法：
--   1. 复制本文件到 scripts/score-import/imports/<考试>-<学生>.sql
--   2. 替换所有尖括号占位符
--   3. 在 tmp_score_import 中按“一门课一行”填写分数、满分、班次、级次
--   4. 执行 scripts/score-import/run-import.sh <你的文件>
--
-- 幂等键：
--   student.student_no
--   course.course_code
--   exam_session.name
--   exam(session_id, course_id)
--   score(student_id, exam_id)
--   exam_result(student_id, session_id)
-- ============================================================

USE score_db;

-- ---------- 学生 ----------
SET @student_no   = '<学号>';
SET @student_name = '<姓名>';
SET @class_name   = '<班级>';
SET @grade_name   = '<年级，如：高三>';

-- ---------- 考试场次 ----------
-- 同名场次的所有科目必须使用完全相同的 @exam_name。
SET @exam_name = '<考试名称，如：2026年11月月考>';
SET @exam_date = '<考试日期 YYYY-MM-DD>';
SET @semester  = '<学期，如：2026-2027-1>';

-- ---------- 总分与总排名（成绩单“总分-得分/班次/级次”） ----------
SET @total_score       = <总分>;
SET @total_class_rank  = <总分班级排名>;
SET @total_grade_rank  = <总分年级排名>;

-- 默认密码 123456 的 BCrypt 哈希，与系统“开通学生账号”行为一致
SET @default_password_hash = '$2a$10$PRXbIdxLsGd/ICXyT7Jo7uG.Rv6XyDUFMksdoXrXyAkKuxGbDnjOW';

START TRANSACTION;

-- ---------- 唯一数据源：每门课一行 ----------
-- course_code：课程幂等键，首次确定后不要改。
-- full_score ：该科满分，分析页按 score/full_score 折算百分比。
-- score      ：原始得分。
-- class_rank / grade_rank：成绩单上的单科班次/级次，没有可填 NULL。
CREATE TEMPORARY TABLE IF NOT EXISTS tmp_score_import (
    course_code VARCHAR(20)  NOT NULL PRIMARY KEY,
    course_name VARCHAR(100) NOT NULL,
    full_score  INT          NOT NULL,
    score       DECIMAL(5,1) NOT NULL,
    class_rank  INT          NULL,
    grade_rank  INT          NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
DELETE FROM tmp_score_import;

INSERT INTO tmp_score_import
    (course_code, course_name, full_score, score, class_rank, grade_rank)
VALUES
  ('<课程代码1>', '<课程名1>', <满分1>, <分数1>, <班次1>, <级次1>),
  ('<课程代码2>', '<课程名2>', <满分2>, <分数2>, <班次2>, <级次2>);

-- ---------- 1. 学生档案 ----------
-- 已存在时不覆盖 class_name，避免把页面上手工修正的班级改回去。
INSERT INTO student (student_no, name, class_name, grade_name)
VALUES (@student_no, @student_name, @class_name, @grade_name)
ON DUPLICATE KEY UPDATE name = VALUES(name), grade_name = VALUES(grade_name);

-- ---------- 2. 学生登录账号（不存在才创建） ----------
INSERT INTO sys_user (username, password, real_name, role, enabled)
SELECT @student_no, @default_password_hash, @student_name, 'STUDENT', 1
WHERE NOT EXISTS (SELECT 1 FROM sys_user WHERE username = @student_no);

UPDATE student
SET user_id = (SELECT id FROM sys_user WHERE username = @student_no)
WHERE student_no = @student_no
  AND user_id IS NULL;

-- ---------- 3. 课程 ----------
INSERT INTO course (course_code, name, semester)
SELECT t.course_code, t.course_name, @semester
FROM tmp_score_import t
ON DUPLICATE KEY UPDATE name = VALUES(name), semester = VALUES(semester);

-- ---------- 4. 考试场次 ----------
INSERT INTO exam_session (name, exam_date)
VALUES (@exam_name, @exam_date)
ON DUPLICATE KEY UPDATE exam_date = VALUES(exam_date);
SET @session_id = (SELECT id FROM exam_session WHERE name = @exam_name);

-- ---------- 5. 考试与满分 ----------
INSERT INTO exam (session_id, course_id, full_score)
SELECT @session_id, c.id, t.full_score
FROM tmp_score_import t
JOIN course c ON c.course_code = t.course_code
ON DUPLICATE KEY UPDATE full_score = VALUES(full_score);

-- ---------- 6. 单科成绩与排名 ----------
INSERT INTO score (student_id, exam_id, score, class_rank, grade_rank)
SELECT s.id, e.id, t.score, t.class_rank, t.grade_rank
FROM tmp_score_import t
JOIN course c ON c.course_code = t.course_code
JOIN exam e ON e.course_id = c.id AND e.session_id = @session_id
JOIN student s ON s.student_no = @student_no
ON DUPLICATE KEY UPDATE score = VALUES(score),
                        class_rank = VALUES(class_rank),
                        grade_rank = VALUES(grade_rank),
                        updated_at = CURRENT_TIMESTAMP;

-- ---------- 7. 场次总分与总排名 ----------
INSERT INTO exam_result (student_id, session_id, total_score, class_rank, grade_rank)
SELECT s.id, @session_id, @total_score, @total_class_rank, @total_grade_rank
FROM student s
WHERE s.student_no = @student_no
ON DUPLICATE KEY UPDATE total_score = VALUES(total_score),
                        class_rank = VALUES(class_rank),
                        grade_rank = VALUES(grade_rank),
                        updated_at = CURRENT_TIMESTAMP;

COMMIT;

-- ---------- 核对（应与成绩单一致） ----------
SELECT s.student_no, s.name, s.class_name, s.grade_name, u.username, u.role
FROM student s
LEFT JOIN sys_user u ON s.user_id = u.id
WHERE s.student_no = @student_no;

SELECT c.name AS course, e.full_score, sc.score, sc.class_rank, sc.grade_rank,
       ROUND(sc.score * 100.0 / e.full_score, 1) AS score_percent
FROM score sc
JOIN exam e ON sc.exam_id = e.id
JOIN exam_session es ON e.session_id = es.id
JOIN course c ON e.course_id = c.id
JOIN student s ON sc.student_id = s.id
WHERE s.student_no = @student_no AND es.name = @exam_name
ORDER BY c.id;

SELECT er.total_score, er.class_rank, er.grade_rank
FROM exam_result er
JOIN exam_session es ON er.session_id = es.id
JOIN student s ON er.student_id = s.id
WHERE s.student_no = @student_no AND es.name = @exam_name;

SELECT SUM(sc.score) AS total_score
FROM score sc
JOIN exam e ON sc.exam_id = e.id
JOIN exam_session es ON e.session_id = es.id
JOIN student s ON sc.student_id = s.id
WHERE s.student_no = @student_no AND es.name = @exam_name;
