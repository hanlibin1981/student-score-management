package com.score;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.score.entity.Course;
import com.score.entity.Exam;
import com.score.entity.ExamResult;
import com.score.entity.ExamSession;
import com.score.entity.Score;
import com.score.entity.Student;
import com.score.support.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ScoreIT extends BaseIntegrationTest {

    private ExamSession session(String name) {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, name));
        if (session != null) {
            return session;
        }
        session = new ExamSession();
        session.setName(name);
        examSessionMapper.insert(session);
        return session;
    }

    private Exam exam(String courseName, String sessionName) {
        Long courseId = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, courseName)).getId();
        return examMapper.selectOne(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getCourseId, courseId)
                .eq(Exam::getSessionId, session(sessionName).getId()));
    }

    private Student student(String studentNo) {
        return studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, studentNo));
    }

    private String batchBody(Long studentId, Long examId, String score) {
        return """
                {"items":[{"studentId":%d,"examId":%d,"score":%s}]}"""
                .formatted(studentId, examId, score);
    }

    private Long midtermId() {
        return session("期中考试").getId();
    }

    @Test
    void examScoresIncludeAllStudents() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        mockMvc.perform(get("/api/scores").param("examId", String.valueOf(exam.getId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(8))
                .andExpect(jsonPath("$.data[0].studentNo").value("2026001"));
    }

    @Test
    void sessionMatrixPutsAllSubjectsInOneRow() throws Exception {
        Exam math = exam("高等数学", "期中考试");
        Exam data = exam("数据结构", "期中考试");
        Exam english = exam("大学英语", "期中考试");

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(midtermId()))
                .andExpect(jsonPath("$.data.examName").value("期中考试"))
                .andExpect(jsonPath("$.data.exams.length()").value(3))
                .andExpect(jsonPath("$.data.exams[0].courseName").value("高等数学"))
                .andExpect(jsonPath("$.data.rows.length()").value(8))
                .andExpect(jsonPath("$.data.rows[0].studentNo").value("2026001"))
                .andExpect(jsonPath("$.data.rows[0].scores['" + math.getId() + "']").value(72))
                .andExpect(jsonPath("$.data.rows[0].scores['" + data.getId() + "']").value(85))
                .andExpect(jsonPath("$.data.rows[0].scores['" + english.getId() + "']").value(57));
    }

    @Test
    void sessionForTeacherOnlyContainsOwnCourses() throws Exception {
        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exams.length()").value(2))
                .andExpect(jsonPath("$.data.exams[0].courseName").value("高等数学"))
                .andExpect(jsonPath("$.data.exams[1].courseName").value("数据结构"));

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + teacher2Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exams.length()").value(1))
                .andExpect(jsonPath("$.data.exams[0].courseName").value("大学英语"));
    }

    @Test
    void sessionFiltersStudentsByClass() throws Exception {
        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .param("className", "软件工程2601")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(8))
                .andExpect(jsonPath("$.data.exams.length()").value(3));

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .param("className", "不存在的班级")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(0))
                .andExpect(jsonPath("$.data.exams.length()").value(3));
    }

    @Test
    void unknownSessionReturnsNotFound() throws Exception {
        mockMvc.perform(get("/api/scores/session").param("sessionId", "999999")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("考试场次不存在"));
    }

    @Test
    void studentCannotReadSessionMatrix() throws Exception {
        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void sessionMatrixIncludesTotalAndRanks() throws Exception {
        Exam math = exam("高等数学", "期中考试");
        Student student = student("2026001");
        Score score = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, math.getId()));
        score.setClassRank(31);
        score.setGradeRank(201);
        scoreMapper.updateById(score);

        ExamResult result = new ExamResult();
        result.setStudentId(student.getId());
        result.setSessionId(midtermId());
        result.setTotalScore(new BigDecimal("444.5"));
        result.setClassRank(10);
        result.setGradeRank(11);
        examResultMapper.insert(result);

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].totalScore").value(444.5))
                .andExpect(jsonPath("$.data.rows[0].classRank").value(10))
                .andExpect(jsonPath("$.data.rows[0].gradeRank").value(11))
                .andExpect(jsonPath("$.data.rows[0].ranks['" + math.getId() + "'].classRank").value(31))
                .andExpect(jsonPath("$.data.rows[0].ranks['" + math.getId() + "'].gradeRank").value(201));
    }

    @Test
    void totalFallsBackToSumWhenNoResult() throws Exception {
        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].studentNo").value("2026001"))
                .andExpect(jsonPath("$.data.rows[0].totalScore").isNumber())
                .andExpect(jsonPath("$.data.rows[0].classRank").value(nullValue()));
    }

    @Test
    void teacherSessionHidesTotalAndRanks() throws Exception {
        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].totalScore").value(nullValue()))
                .andExpect(jsonPath("$.data.rows[0].classRank").value(nullValue()));
    }

    @Test
    void studentMySessionsReturnsSubjectsAndRanks() throws Exception {
        Student student = student("2026001");
        ExamResult result = new ExamResult();
        result.setStudentId(student.getId());
        result.setSessionId(session("期末考试").getId());
        result.setTotalScore(new BigDecimal("444.5"));
        result.setClassRank(10);
        result.setGradeRank(11);
        examResultMapper.insert(result);

        mockMvc.perform(get("/api/scores/my/sessions")
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].examName").value("期末考试"))
                .andExpect(jsonPath("$.data[0].totalScore").value(444.5))
                .andExpect(jsonPath("$.data[0].classRank").value(10))
                .andExpect(jsonPath("$.data[0].gradeRank").value(11))
                .andExpect(jsonPath("$.data[0].subjects.length()").value(3));
    }

    @Test
    void batchSaveUpdatesExistingScore() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");
        String token = "Bearer " + adminToken();

        mockMvc.perform(post("/api/scores/batch").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), exam.getId(), "99")))
                .andExpect(status().isOk());

        Score saved = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(saved.getScore()).isEqualByComparingTo("99");

        mockMvc.perform(post("/api/scores/batch").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), exam.getId(), "88")))
                .andExpect(status().isOk());

        Score updated = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(updated.getScore()).isEqualByComparingTo("88");
    }

    @Test
    void scoreAboveFullScoreRejected() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");
        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), exam.getId(), "101")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("分数不能超过满分 100"));
    }

    @Test
    void negativeScoreRejected() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");
        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), exam.getId(), "-1")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void studentCannotReadExamScores() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        mockMvc.perform(get("/api/scores").param("examId", String.valueOf(exam.getId()))
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void teacherCannotReadOtherTeachersExamScores() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        mockMvc.perform(get("/api/scores").param("examId", String.valueOf(exam.getId()))
                        .header("Authorization", "Bearer " + teacher2Token()))
                .andExpect(status().isForbidden());
    }

    @Test
    void studentMyCoursesReturnsTotalsWithRank() throws Exception {
        mockMvc.perform(get("/api/scores/my").header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].rank").isNumber())
                .andExpect(jsonPath("$.data[0].studentCount").value(8));
    }

    @Test
    void courseTotalIsNormalizedByFullScore() throws Exception {
        Course math = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "高等数学"));
        Exam extra = new Exam();
        extra.setSessionId(session("补考").getId());
        extra.setCourseId(math.getId());
        extra.setFullScore(50);
        examMapper.insert(extra);

        Student student = student("2026001");
        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), extra.getId(), "45")))
                .andExpect(status().isOk());

        // 三次 100 分制成绩 55/72/89 + 一次 50 分制 45（折算 90），平均 76.5
        mockMvc.perform(get("/api/scores/my").header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].totalScore").value(76.5));
    }

    @Test
    void studentCanCompareTwoSessions() throws Exception {
        ExamSession base = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "第一次月考"));
        ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));

        mockMvc.perform(get("/api/scores/my/comparison")
                        .param("baseSessionId", String.valueOf(base.getId()))
                        .param("targetSessionId", String.valueOf(target.getId()))
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.base.examName").value("第一次月考"))
                .andExpect(jsonPath("$.data.target.examName").value("期中考试"))
                .andExpect(jsonPath("$.data.subjects.length()").value(3))
                .andExpect(jsonPath("$.data.totalDelta").value(10.0))
                .andExpect(jsonPath("$.data.classRankDelta").value(nullValue()));
    }

    @Test
    void comparisonRejectsSameSession() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        mockMvc.perform(get("/api/scores/my/comparison")
                        .param("baseSessionId", String.valueOf(session.getId()))
                        .param("targetSessionId", String.valueOf(session.getId()))
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请选择两场不同的考试"));
    }

    @Test
    void comparisonRejectsUnknownSession() throws Exception {
        ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        mockMvc.perform(get("/api/scores/my/comparison")
                        .param("baseSessionId", "999999")
                        .param("targetSessionId", String.valueOf(target.getId()))
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("考试场次不存在或不属于当前学生"));
    }

    @Test
    void adminCannotReadStudentComparison() throws Exception {
        ExamSession base = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "第一次月考"));
        ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        mockMvc.perform(get("/api/scores/my/comparison")
                        .param("baseSessionId", String.valueOf(base.getId()))
                        .param("targetSessionId", String.valueOf(target.getId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void adviceFallsBackToRulesWhenAiNotConfigured() throws Exception {
        ExamSession base = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "第一次月考"));
        ExamSession target = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));

        String body = """
                {"baseSessionId":%d,"targetSessionId":%d}"""
                .formatted(base.getId(), target.getId());

        mockMvc.perform(post("/api/scores/my/advice")
                        .header("Authorization", "Bearer " + studentToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.source").value("RULE"))
                .andExpect(jsonPath("$.data.suggestions.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.data.note").value("未配置 AI，已使用规则建议"));
    }
}
