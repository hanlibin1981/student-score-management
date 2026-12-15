package com.score;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.score.entity.Course;
import com.score.entity.Exam;
import com.score.entity.ExamResult;
import com.score.entity.ExamSession;
import com.score.entity.Score;
import com.score.entity.Student;
import com.score.service.ParsedScoreSheet;
import com.score.service.ParsedSubject;
import com.score.service.ScoreImageAnalyzer;
import com.score.support.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ScoreImportIT extends BaseIntegrationTest {

    @MockitoBean
    private ScoreImageAnalyzer analyzer;

    private MockMultipartFile png() {
        return new MockMultipartFile("file", "score.png", "image/png",
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
    }

    @Test
    void analyzesImageAndMatchesSessionStudentCourse() throws Exception {
        ParsedScoreSheet sheet = new ParsedScoreSheet("张伟", "期中考试",
                List.of(new ParsedSubject("高等数学", new BigDecimal("99"), 1, 2)),
                new BigDecimal("99"), 1, 2);
        when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));

        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));

        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.success").value(true))
                .andExpect(jsonPath("$.data.sessionId").value(session.getId()))
                .andExpect(jsonPath("$.data.studentId").value(student.getId()))
                .andExpect(jsonPath("$.data.subjects[0].courseName").value("高等数学"))
                .andExpect(jsonPath("$.data.subjects[0].matched").value(true));
    }

    @Test
    void matchesCourseNameWithParenthesesAndSuffix() throws Exception {
        ParsedScoreSheet sheet = new ParsedScoreSheet("张伟", "期中考试",
                List.of(new ParsedSubject("高等数学（一年级）-得分", new BigDecimal("88"),
                        null, null)), new BigDecimal("88"), null, null);
        when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));

        Course math = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "高等数学"));

        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subjects[0].matched").value(true))
                .andExpect(jsonPath("$.data.subjects[0].courseId").value(math.getId()));
    }

    @Test
    void analyzeMarksMissingSubjectForAutoCreateWithExistingCourseAndFullScore() throws Exception {
        Course chinese = new Course();
        chinese.setCourseCode("CHN201");
        chinese.setName("语文");
        courseMapper.insert(chinese);
        ExamSession first = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "第一次月考"));
        Exam chineseExam = new Exam();
        chineseExam.setSessionId(first.getId());
        chineseExam.setCourseId(chinese.getId());
        chineseExam.setFullScore(150);
        examMapper.insert(chineseExam);

        ParsedScoreSheet sheet = new ParsedScoreSheet("张伟", "期中考试",
                List.of(new ParsedSubject("语文", new BigDecimal("99"), 31, 201)),
                new BigDecimal("99"), 12, 45);
        when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));

        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subjects[0].matched").value(false))
                .andExpect(jsonPath("$.data.subjects[0].autoCreate").value(true))
                .andExpect(jsonPath("$.data.subjects[0].courseId").value(chinese.getId()))
                .andExpect(jsonPath("$.data.subjects[0].fullScore").value(150));
    }

    @Test
    void analyzeMarksUnknownSubjectWithDefaultFullScore() throws Exception {
        ParsedScoreSheet sheet = new ParsedScoreSheet("张伟", "期中考试",
                List.of(new ParsedSubject("物理", new BigDecimal("80"), null, null)),
                new BigDecimal("80"), null, null);
        when(analyzer.analyze(any(), eq("image/png"))).thenReturn(Optional.of(sheet));

        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subjects[0].autoCreate").value(true))
                .andExpect(jsonPath("$.data.subjects[0].courseId").value(nullValue()))
                .andExpect(jsonPath("$.data.subjects[0].fullScore").value(100));
    }

    @Test
    void invalidFileRejected() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "x.png", "image/png",
                "abc".getBytes());
        mockMvc.perform(multipart("/api/scores/import/analyze").file(file)
                        .header("Authorization", "Bearer " + adminToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("仅支持 JPG、PNG、WebP 图片"));
    }

    @Test
    void teacherCannotAnalyze() throws Exception {
        mockMvc.perform(multipart("/api/scores/import/analyze").file(png())
                        .header("Authorization", "Bearer " + teacher1Token()))
                .andExpect(status().isForbidden());
    }

    @Test
    void confirmWritesScoreAndExamResult() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));
        Course course = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "高等数学"));
        Exam exam = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, session.getId())
                .eq(Exam::getCourseId, course.getId()));

        String body = """
                {"rows":[{"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseId":%d,"score":99,"classRank":1,"gradeRank":2}],
                 "totalScore":99,"classRank":1,"gradeRank":2}]}"""
                .formatted(session.getId(), student.getId(), course.getId());

        mockMvc.perform(post("/api/scores/import/confirm")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.importedRows").value(1))
                .andExpect(jsonPath("$.data.importedScores").value(1));

        Score score = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId())
                .eq(Score::getExamId, exam.getId()));
        assertThat(score.getScore()).isEqualByComparingTo("99");
        assertThat(score.getClassRank()).isEqualTo(1);
        assertThat(score.getGradeRank()).isEqualTo(2);

        ExamResult result = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId())
                .eq(ExamResult::getSessionId, session.getId()));
        assertThat(result.getTotalScore()).isEqualByComparingTo("99");
        assertThat(result.getClassRank()).isEqualTo(1);
        assertThat(result.getGradeRank()).isEqualTo(2);
    }

    @Test
    void confirmImportsMultipleRows() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student first = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));
        Student second = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026002"));
        Course course = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "高等数学"));

        String row1 = """
                {"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseId":%d,"score":99}],"totalScore":99}"""
                .formatted(session.getId(), first.getId(), course.getId());
        String row2 = """
                {"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseId":%d,"score":88}],"totalScore":88}"""
                .formatted(session.getId(), second.getId(), course.getId());
        String body = "{\"rows\":[" + row1 + "," + row2 + "]}";

        mockMvc.perform(post("/api/scores/import/confirm")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.importedRows").value(2))
                .andExpect(jsonPath("$.data.importedScores").value(2));

        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, first.getId()))).isGreaterThan(0);
        assertThat(scoreMapper.selectCount(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, second.getId()))).isGreaterThan(0);
    }

    @Test
    void confirmCreatesExamForExistingCourse() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));
        Course chinese = new Course();
        chinese.setCourseCode("CHN201");
        chinese.setName("语文");
        courseMapper.insert(chinese);

        String body = """
                {"rows":[{"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseId":%d,"courseName":"语文","score":99,"fullScore":150}],
                 "totalScore":99}]}"""
                .formatted(session.getId(), student.getId(), chinese.getId());

        mockMvc.perform(post("/api/scores/import/confirm")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdCourses").value(0))
                .andExpect(jsonPath("$.data.createdExams").value(1));

        Exam exam = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, session.getId())
                .eq(Exam::getCourseId, chinese.getId()));
        assertThat(exam).isNotNull();
        assertThat(exam.getFullScore()).isEqualTo(150);
    }

    @Test
    void confirmCreatesCourseAndExamForUnknownSubject() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));

        String body = """
                {"rows":[{"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseName":"物理","score":80,"fullScore":100}],
                 "totalScore":80}]}"""
                .formatted(session.getId(), student.getId());

        mockMvc.perform(post("/api/scores/import/confirm")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdCourses").value(1))
                .andExpect(jsonPath("$.data.createdExams").value(1));

        Course physics = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "物理"));
        assertThat(physics).isNotNull();
        assertThat(physics.getCourseCode()).startsWith("AUTO_");
        Exam exam = examMapper.selectOne(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, session.getId())
                .eq(Exam::getCourseId, physics.getId()));
        assertThat(exam).isNotNull();
    }

    @Test
    void confirmRejectsDuplicateStudentSession() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));
        Course course = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "高等数学"));
        String row = """
                {"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseId":%d,"score":99}],"totalScore":99}"""
                .formatted(session.getId(), student.getId(), course.getId());
        String body = "{\"rows\":[" + row + "," + row + "]}";

        mockMvc.perform(post("/api/scores/import/confirm")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("存在重复的学生+场次"));
    }

    @Test
    void teacherCannotConfirm() throws Exception {
        ExamSession session = examSessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, "期中考试"));
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getStudentNo, "2026001"));
        Course course = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                .eq(Course::getName, "高等数学"));
        String body = """
                {"rows":[{"sessionId":%d,"studentId":%d,
                 "subjects":[{"courseId":%d,"score":99}],"totalScore":99}]}"""
                .formatted(session.getId(), student.getId(), course.getId());
        mockMvc.perform(post("/api/scores/import/confirm")
                        .header("Authorization", "Bearer " + teacher1Token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
    }
}
