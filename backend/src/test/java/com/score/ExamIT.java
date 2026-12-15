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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ExamIT extends BaseIntegrationTest {

    private Long courseId(String name) {
        return courseMapper.selectOne(new LambdaQueryWrapper<Course>().eq(Course::getName, name)).getId();
    }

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

    private Exam examOf(String courseName, String sessionName) {
        return examMapper.selectOne(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getCourseId, courseId(courseName))
                .eq(Exam::getSessionId, session(sessionName).getId()));
    }

    @Test
    void teacherCreatesExamOnOwnCourse() throws Exception {
        String body = """
                {"courseId":%d,"name":"补考","examDate":"2027-03-01","fullScore":100}"""
                .formatted(courseId("高等数学"));
        mockMvc.perform(post("/api/exams").header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("补考"))
                .andExpect(jsonPath("$.data.sessionId").isNumber());
    }

    @Test
    void teacherCannotCreateExamOnOthersCourse() throws Exception {
        String body = """
                {"courseId":%d,"name":"越权考试","fullScore":100}"""
                .formatted(courseId("高等数学"));
        mockMvc.perform(post("/api/exams").header("Authorization", "Bearer " + teacher2Token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权操作该课程"));
    }

    @Test
    void duplicateExamNameRejected() throws Exception {
        String body = """
                {"courseId":%d,"name":"期中考试","fullScore":100}"""
                .formatted(courseId("高等数学"));
        mockMvc.perform(post("/api/exams").header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict());
    }

    @Test
    void studentCannotCreateExam() throws Exception {
        String body = """
                {"courseId":%d,"name":"学生考试","fullScore":100}"""
                .formatted(courseId("高等数学"));
        mockMvc.perform(post("/api/exams").header("Authorization", "Bearer " + studentToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void sessionsListDistinctExamNamesOrderedByDate() throws Exception {
        mockMvc.perform(get("/api/exams/sessions")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].id").isNumber())
                .andExpect(jsonPath("$.data[0].name").value("第一次月考"))
                .andExpect(jsonPath("$.data[1].name").value("期中考试"))
                .andExpect(jsonPath("$.data[2].name").value("期末考试"));
    }

    @Test
    void teacherSessionsExcludeOtherTeachersCourses() throws Exception {
        Exam exam = new Exam();
        exam.setSessionId(session("英语口语加试").getId());
        exam.setCourseId(courseId("大学英语"));
        exam.setFullScore(100);
        examMapper.insert(exam);

        mockMvc.perform(get("/api/exams/sessions")
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name == '英语口语加试')]").isEmpty());

        mockMvc.perform(get("/api/exams/sessions")
                        .header("Authorization", "Bearer " + teacher2Token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name == '英语口语加试')]").isNotEmpty());
    }

    @Test
    void studentCannotListExamSessions() throws Exception {
        mockMvc.perform(get("/api/exams/sessions")
                        .header("Authorization", "Bearer " + studentToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void deleteExamCascadesScores() throws Exception {
        Exam exam = examOf("高等数学", "期中考试");
        mockMvc.perform(delete("/api/exams/" + exam.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk());
        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getExamId, exam.getId()))).isZero();
    }

    @Test
    void creatingExamReusesExistingSession() throws Exception {
        long before = examSessionMapper.selectCount(null);
        String body = """
                {"courseId":%d,"name":"补考","examDate":"2027-03-01","fullScore":100}"""
                .formatted(courseId("高等数学"));
        mockMvc.perform(post("/api/exams").header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("补考"));

        String second = """
                {"courseId":%d,"name":"补考","examDate":"2027-03-01","fullScore":120}"""
                .formatted(courseId("数据结构"));
        mockMvc.perform(post("/api/exams").header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON).content(second))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(session("补考").getId()));

        assertThat(examSessionMapper.selectCount(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "补考"))).isEqualTo(1);
        assertThat(examSessionMapper.selectCount(null)).isEqualTo(before + 1);
    }

    @Test
    void deletingLastExamCleansUpSessionAndResult() throws Exception {
        ExamSession extra = session("临时场次");
        Exam exam = new Exam();
        exam.setSessionId(extra.getId());
        exam.setCourseId(courseId("高等数学"));
        exam.setFullScore(100);
        examMapper.insert(exam);

        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));
        ExamResult result = new ExamResult();
        result.setStudentId(student.getId());
        result.setSessionId(extra.getId());
        result.setTotalScore(new BigDecimal("100"));
        examResultMapper.insert(result);

        mockMvc.perform(delete("/api/exams/" + exam.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk());

        assertThat(examSessionMapper.selectById(extra.getId())).isNull();
        assertThat(examResultMapper.selectCount(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getSessionId, extra.getId()))).isZero();
    }

    @Test
    void sessionDetailReturnsExams() throws Exception {
        ExamSession session = session("期中考试");
        mockMvc.perform(get("/api/exams/sessions/" + session.getId())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("期中考试"))
                .andExpect(jsonPath("$.data.exams.length()").value(3))
                .andExpect(jsonPath("$.data.exams[0].courseName").value("高等数学"))
                .andExpect(jsonPath("$.data.exams[0].fullScore").value(100));
    }

    @Test
    void unknownSessionDetailReturnsNotFound() throws Exception {
        mockMvc.perform(get("/api/exams/sessions/999999")
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("考试场次不存在"));
    }
}
