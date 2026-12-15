-- 一次性迁移：引入 exam_session / exam_result，删除 exam.name、exam.exam_date
-- 执行前必须备份：mysqldump -uroot --databases score_db > /tmp/score_db_backup.sql

USE score_db;

CREATE TABLE IF NOT EXISTS exam_session (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(50) NOT NULL UNIQUE,
    exam_date DATE,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_exam_session_date (exam_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO exam_session (name, exam_date)
SELECT e.name, MIN(e.exam_date)
FROM exam e
GROUP BY e.name
ON DUPLICATE KEY UPDATE exam_date = VALUES(exam_date);

ALTER TABLE exam ADD COLUMN session_id BIGINT NULL AFTER id;

UPDATE exam e
JOIN exam_session es ON es.name = e.name
SET e.session_id = es.id;

-- 迁移前置校验：以下查询必须返回 0
SELECT COUNT(*) AS unmapped_exams FROM exam WHERE session_id IS NULL;

ALTER TABLE exam DROP INDEX uk_exam_course_name;
ALTER TABLE exam DROP COLUMN name, DROP COLUMN exam_date;
ALTER TABLE exam MODIFY COLUMN session_id BIGINT NOT NULL;
ALTER TABLE exam ADD UNIQUE KEY uk_exam_session_course (session_id, course_id);

ALTER TABLE score ADD COLUMN class_rank INT NULL, ADD COLUMN grade_rank INT NULL;

ALTER TABLE student ADD COLUMN grade_name VARCHAR(20) NULL AFTER class_name;

CREATE TABLE IF NOT EXISTS exam_result (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    student_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    total_score DECIMAL(6,1) NOT NULL,
    class_rank INT,
    grade_rank INT,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_exam_result_student_session (student_id, session_id),
    KEY idx_exam_result_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

UPDATE student SET grade_name = '高三' WHERE class_name LIKE '高三%' AND grade_name IS NULL;
UPDATE student SET grade_name = '2026级' WHERE class_name = '软件工程2601' AND grade_name IS NULL;
