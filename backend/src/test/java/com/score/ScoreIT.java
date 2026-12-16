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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

    private List<Long> sessionExamIds(Long sessionId) {
        return examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .eq(Exam::getSessionId, sessionId))
                .stream().map(Exam::getId).toList();
    }

    private Exam createExam(String courseName, Long sessionId) {
        Exam exam = new Exam();
        exam.setSessionId(sessionId);
        exam.setCourseId(courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, courseName)).getId());
        exam.setFullScore(100);
        examMapper.insert(exam);
        return exam;
    }

    private ExamResult examResult(Long studentId, Long sessionId, String total) {
        ExamResult result = new ExamResult();
        result.setStudentId(studentId);
        result.setSessionId(sessionId);
        result.setTotalScore(new BigDecimal(total));
        result.setClassRank(10);
        result.setGradeRank(11);
        return result;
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
    void adminDeletesAllScoresOfStudentInSession() throws Exception {
        Student student = student("2026001");
        Student other = student("2026002");
        List<Long> examIds = sessionExamIds(midtermId());

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(examIds.size()))
                .andExpect(jsonPath("$.data.totalRemoved").value(false));

        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, examIds))).isZero();
        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, other.getId())
                .in(Score::getExamId, examIds))).isEqualTo(examIds.size());
    }

    @Test
    void adminDeleteAlsoRemovesExamResult() throws Exception {
        Student student = student("2026001");
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(3))
                .andExpect(jsonPath("$.data.totalRemoved").value(true));

        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()))).isZero();
    }

    @Test
    void teacherDeleteOnlyRemovesOwnCourseScores() throws Exception {
        Student student = student("2026001");
        Exam english = exam("大学英语", "期中考试");
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(2))
                .andExpect(jsonPath("$.data.totalRemoved").value(false));

        assertThat(scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, english.getId()))).isNotNull();
        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, sessionExamIds(midtermId())))).isEqualTo(1);
        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()))).isEqualTo(1);
    }

    @Test
    void studentCannotDeleteStudentSessionScores() throws Exception {
        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deleteUnknownSessionReturnsNotFound() throws Exception {
        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        999999L, student("2026001").getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("考试场次不存在"));
    }

    @Test
    void adminDeleteWithoutScoresReturnsNotFound() throws Exception {
        ExamSession fresh = new ExamSession();
        fresh.setName("无成绩场次");
        examSessionMapper.insert(fresh);

        Exam newExam = new Exam();
        newExam.setSessionId(fresh.getId());
        newExam.setCourseId(courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "大学英语")).getId());
        newExam.setFullScore(100);
        examMapper.insert(newExam);

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        fresh.getId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("该学生在本场次没有成绩"));
    }

    @Test
    void adminDeleteOnSessionWithoutExamsReturnsNotFound() throws Exception {
        ExamSession empty = new ExamSession();
        empty.setName("空场次");
        examSessionMapper.insert(empty);

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        empty.getId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("该学生在本场次没有成绩"));
    }

    @Test
    void teacherCannotDeleteSessionWithNoAccessibleCourse() throws Exception {
        ExamSession englishOnly = new ExamSession();
        englishOnly.setName("英语单独场次");
        examSessionMapper.insert(englishOnly);

        Exam englishExam = new Exam();
        englishExam.setSessionId(englishOnly.getId());
        englishExam.setCourseId(courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "大学英语")).getId());
        englishExam.setFullScore(100);
        examMapper.insert(englishExam);

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        englishOnly.getId(), student("2026001").getId())
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权删除该学生成绩"));
    }

    @Test
    void adminDeleteTotalOnlyRow() throws Exception {
        Student student = student("2026001");
        List<Long> examIds = sessionExamIds(midtermId());
        scoreMapper.delete(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, examIds));
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(delete("/api/scores/session/{sessionId}/student/{studentId}",
                        midtermId(), student.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scoreCount").value(0))
                .andExpect(jsonPath("$.data.totalRemoved").value(true));

        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()))).isZero();
    }

    @Test
    void sessionWithoutRecordsReturnsEmptyRows() throws Exception {
        ExamSession fresh = session("名单验证空场次");
        createExam("大学英语", fresh.getId());

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(fresh.getId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exams.length()").value(1))
                .andExpect(jsonPath("$.data.rows.length()").value(0));
    }

    @Test
    void sessionListsStudentAfterScoreSaved() throws Exception {
        ExamSession fresh = session("名单验证录入场次");
        Exam newExam = createExam("大学英语", fresh.getId());
        Student student = student("2026001");

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), newExam.getId(), "80")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(fresh.getId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(1))
                .andExpect(jsonPath("$.data.rows[0].studentNo").value("2026001"));
    }

    @Test
    void sessionIncludesTotalOnlyStudentForAdmin() throws Exception {
        Student student = student("2026001");
        scoreMapper.delete(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, sessionExamIds(midtermId())));
        examResultMapper.insert(examResult(student.getId(), midtermId(), "444.5"));

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(8))
                .andExpect(jsonPath("$.data.rows[0].studentNo").value("2026001"))
                .andExpect(jsonPath("$.data.rows[0].totalScore").value(444.5));
    }

    @Test
    void teacherRosterExcludesStudentsWithoutOwnCourseScores() throws Exception {
        Student student = student("2026001");
        scoreMapper.delete(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .in(Score::getExamId, List.of(
                        exam("高等数学", "期中考试").getId(),
                        exam("数据结构", "期中考试").getId())));

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(7));

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(8));
    }

    @Test
    void batchSaveStoresSubjectRanks() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[{"studentId":%d,"examId":%d,"score":95,
                                "classRank":2,"gradeRank":8}]}"""
                                .formatted(student.getId(), exam.getId())))
                .andExpect(status().isOk());

        Score saved = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(saved.getClassRank()).isEqualTo(2);
        assertThat(saved.getGradeRank()).isEqualTo(8);
    }

    @Test
    void batchSaveClearsSubjectRanksWhenNull() throws Exception {
        Exam exam = exam("高等数学", "期中考试");
        Student student = student("2026001");
        Score existing = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        existing.setClassRank(3);
        existing.setGradeRank(9);
        scoreMapper.updateById(existing);

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(batchBody(student.getId(), exam.getId(), "91")))
                .andExpect(status().isOk());

        Score saved = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(saved.getClassRank()).isNull();
        assertThat(saved.getGradeRank()).isNull();
    }

    @Test
    void adminBatchSavesTotalAndRanks() throws Exception {
        Student student = student("2026001");

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":%d,"sessionId":%d,
                                "totalScore":444.5,"classRank":10,"gradeRank":11}]}"""
                                .formatted(student.getId(), midtermId())))
                .andExpect(status().isOk());

        ExamResult result = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()));
        assertThat(result.getTotalScore()).isEqualByComparingTo("444.5");
        assertThat(result.getClassRank()).isEqualTo(10);

        mockMvc.perform(get("/api/scores/session").param("sessionId", String.valueOf(midtermId()))
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].totalScore").value(444.5))
                .andExpect(jsonPath("$.data.rows[0].classRank").value(10));
    }

    @Test
    void resultTotalFallsBackToScoreSum() throws Exception {
        Student student = student("2026001");
        BigDecimal sum = scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                        .eq(Score::getStudentId, student.getId())
                        .in(Score::getExamId, sessionExamIds(midtermId())))
                .stream().map(Score::getScore).reduce(BigDecimal.ZERO, BigDecimal::add);

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":%d,"sessionId":%d,
                                "classRank":10}]}"""
                                .formatted(student.getId(), midtermId())))
                .andExpect(status().isOk());

        ExamResult result = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, midtermId()));
        assertThat(result.getTotalScore()).isEqualByComparingTo(sum);
    }

    @Test
    void teacherCannotSaveResults() throws Exception {
        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":1,"sessionId":%d,
                                "totalScore":400}]}"""
                                .formatted(midtermId())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权修改总分与排名"));
    }

    @Test
    void resultWithoutTotalOrScoresRejected() throws Exception {
        ExamSession fresh = session("总分缺失场次");
        createExam("大学英语", fresh.getId());

        mockMvc.perform(post("/api/scores/batch")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"items":[],"results":[{"studentId":%d,"sessionId":%d,
                                "classRank":5}]}"""
                                .formatted(student("2026001").getId(), fresh.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("缺少总分"));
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
    void courseTotalUsesRawScores() throws Exception {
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

        // 原始分算术平均：(55 + 72 + 89 + 45) / 4 = 65.25 → 65.3
        mockMvc.perform(get("/api/scores/my").header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].totalScore").value(65.3));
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
