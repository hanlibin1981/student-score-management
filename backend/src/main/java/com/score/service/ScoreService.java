package com.score.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.score.common.BusinessException;
import com.score.dto.ScoreBatchRequest;
import com.score.dto.ScoreItem;
import com.score.dto.ScoreResultItem;
import com.score.entity.Course;
import com.score.entity.Exam;
import com.score.entity.ExamResult;
import com.score.entity.ExamSession;
import com.score.entity.Score;
import com.score.entity.Student;
import com.score.mapper.CourseMapper;
import com.score.mapper.ExamMapper;
import com.score.mapper.ExamResultMapper;
import com.score.mapper.ExamSessionMapper;
import com.score.mapper.ScoreMapper;
import com.score.mapper.StudentMapper;
import com.score.security.SecurityUtils;
import com.score.util.StatsCalculator;
import com.score.vo.ExamScoreRowVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.MyCourseVO;
import com.score.vo.MyExamResultVO;
import com.score.vo.MySubjectScoreVO;
import com.score.vo.ScoreDeleteResultVO;
import com.score.vo.SessionExamVO;
import com.score.vo.SessionScoreRowVO;
import com.score.vo.SessionScoreVO;
import com.score.vo.StudentCourseTotalVO;
import com.score.vo.StudentTotalVO;
import com.score.vo.StudyAdviceVO;
import com.score.vo.SubjectRankVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ScoreService {

    private final ScoreMapper scoreMapper;
    private final ExamMapper examMapper;
    private final ExamSessionMapper sessionMapper;
    private final ExamResultMapper examResultMapper;
    private final StudentMapper studentMapper;
    private final CourseMapper courseMapper;
    private final CourseService courseService;
    private final ComparisonService comparisonService;
    private final StudyAdviceService studyAdviceService;

    public List<ExamScoreRowVO> listByExam(Long examId, String className) {
        Exam exam = examMapper.selectById(examId);
        if (exam == null) {
            throw BusinessException.notFound("考试不存在");
        }
        courseService.requireAccessibleCourse(exam.getCourseId());
        return scoreMapper.selectExamScoreRows(examId, className);
    }

    /**
     * 按场次返回每名学生一行、各课程成绩横向排列的矩阵。
     * 管理员可看到场次总分与排名；教师只看到自己课程，且不返回场次级汇总。
     */
    public SessionScoreVO sessionScores(Long sessionId, String className) {
        ExamSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw BusinessException.notFound("考试场次不存在");
        }
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId)
                .orderByAsc(Exam::getCourseId)
                .orderByAsc(Exam::getId));
        if (exams.isEmpty()) {
            return new SessionScoreVO(session.getId(), session.getName(), session.getExamDate(),
                    List.of(), List.of());
        }

        Map<Long, Course> courses = coursesOf(exams);
        boolean admin = SecurityUtils.isAdmin();
        List<Exam> accessibleExams = accessibleExams(exams, courses);
        if (accessibleExams.isEmpty()) {
            return new SessionScoreVO(session.getId(), session.getName(), session.getExamDate(),
                    List.of(), List.of());
        }

        List<SessionExamVO> examColumns = accessibleExams.stream()
                .map(exam -> new SessionExamVO(exam.getId(), exam.getCourseId(),
                        courses.get(exam.getCourseId()).getName(), session.getExamDate(),
                        exam.getFullScore()))
                .toList();
        Set<Long> examIds = accessibleExams.stream()
                .map(Exam::getId)
                .collect(Collectors.toSet());

        Map<Long, Map<Long, BigDecimal>> scoresByStudent = new HashMap<>();
        Map<Long, Map<Long, SubjectRankVO>> ranksByStudent = new HashMap<>();
        for (Score score : scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                .in(Score::getExamId, examIds))) {
            scoresByStudent.computeIfAbsent(score.getStudentId(), key -> new HashMap<>())
                    .put(score.getExamId(), score.getScore());
            if (score.getClassRank() != null || score.getGradeRank() != null) {
                ranksByStudent.computeIfAbsent(score.getStudentId(), key -> new HashMap<>())
                        .put(score.getExamId(),
                                new SubjectRankVO(score.getClassRank(), score.getGradeRank()));
            }
        }

        Map<Long, ExamResult> results = new HashMap<>();
        if (admin) {
            examResultMapper.selectList(new LambdaQueryWrapper<ExamResult>()
                            .eq(ExamResult::getSessionId, sessionId))
                    .forEach(result -> results.put(result.getStudentId(), result));
        }

        Set<Long> participantIds = new LinkedHashSet<>(scoresByStudent.keySet());
        participantIds.addAll(results.keySet());
        List<Student> students = participantIds.isEmpty() ? List.of()
                : studentMapper.selectList(new LambdaQueryWrapper<Student>()
                        .in(Student::getId, participantIds)
                        .eq(StringUtils.hasText(className), Student::getClassName, className)
                        .orderByAsc(Student::getStudentNo));

        List<SessionScoreRowVO> rows = students.stream()
                .map(student -> {
                    Map<Long, BigDecimal> scores =
                            scoresByStudent.getOrDefault(student.getId(), Map.of());
                    ExamResult result = results.get(student.getId());
                    BigDecimal total = admin ? resolveTotal(scores, result) : null;
                    return new SessionScoreRowVO(student.getId(), student.getStudentNo(),
                            student.getName(), student.getClassName(), scores,
                            ranksByStudent.getOrDefault(student.getId(), Map.of()), total,
                            admin && result != null ? result.getClassRank() : null,
                            admin && result != null ? result.getGradeRank() : null);
                })
                .toList();

        return new SessionScoreVO(session.getId(), session.getName(), session.getExamDate(),
                examColumns, rows);
    }

    private Map<Long, Course> coursesOf(List<Exam> exams) {
        List<Long> courseIds = exams.stream().map(Exam::getCourseId).distinct().toList();
        if (courseIds.isEmpty()) {
            return Map.of();
        }
        return courseMapper.selectBatchIds(courseIds).stream()
                .collect(Collectors.toMap(Course::getId, Function.identity()));
    }

    private List<Exam> accessibleExams(List<Exam> exams, Map<Long, Course> courses) {
        boolean admin = SecurityUtils.isAdmin();
        Long currentUserId = admin ? null : SecurityUtils.currentUserId();
        return exams.stream()
                .filter(exam -> courses.containsKey(exam.getCourseId()))
                .filter(exam -> admin || Objects.equals(
                        courses.get(exam.getCourseId()).getTeacherId(), currentUserId))
                .toList();
    }

    /**
     * 学生本人的历次考试场次，含总分、班级排名、年级排名与各科明细。
     */
    public List<MyExamResultVO> mySessions() {
        return mySessions(currentStudent());
    }

    private List<MyExamResultVO> mySessions(Student student) {
        List<Score> scores = scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, student.getId()));
        Map<Long, Score> scoreByExam = scores.stream()
                .collect(Collectors.toMap(Score::getExamId, Function.identity()));

        Set<Long> sessionIds = new LinkedHashSet<>();
        if (!scoreByExam.isEmpty()) {
            examMapper.selectBatchIds(scoreByExam.keySet()).stream()
                    .map(Exam::getSessionId)
                    .forEach(sessionIds::add);
        }
        List<ExamResult> results = examResultMapper.selectList(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, student.getId()));
        results.stream().map(ExamResult::getSessionId).forEach(sessionIds::add);
        if (sessionIds.isEmpty()) {
            return List.of();
        }

        Map<Long, ExamSession> sessions = sessionMapper.selectBatchIds(sessionIds).stream()
                .collect(Collectors.toMap(ExamSession::getId, Function.identity()));
        Map<Long, ExamResult> resultBySession = results.stream()
                .collect(Collectors.toMap(ExamResult::getSessionId, Function.identity()));
        Map<Long, List<Exam>> examsBySession = examMapper.selectList(
                        new LambdaQueryWrapper<Exam>().in(Exam::getSessionId, sessionIds))
                .stream().collect(Collectors.groupingBy(Exam::getSessionId));
        Map<Long, Course> courses = courseMapper.selectBatchIds(
                        examsBySession.values().stream().flatMap(List::stream)
                                .map(Exam::getCourseId).distinct().toList())
                .stream().collect(Collectors.toMap(Course::getId, Function.identity()));

        return sessionIds.stream()
                .map(sessions::get)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(ExamSession::getExamDate,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(session -> {
                    ExamResult result = resultBySession.get(session.getId());
                    List<MySubjectScoreVO> subjects =
                            examsBySession.getOrDefault(session.getId(), List.of()).stream()
                                    .filter(exam -> courses.containsKey(exam.getCourseId()))
                                    .map(exam -> {
                                        Course course = courses.get(exam.getCourseId());
                                        Score score = scoreByExam.get(exam.getId());
                                        return new MySubjectScoreVO(course.getId(), course.getName(),
                                                score == null ? null : score.getScore(),
                                                exam.getFullScore(),
                                                score == null ? null : score.getClassRank(),
                                                score == null ? null : score.getGradeRank());
                                    })
                                    .sorted(Comparator.comparing(MySubjectScoreVO::courseId))
                                    .toList();
                    boolean hasScore = subjects.stream()
                            .anyMatch(subject -> subject.score() != null);
                    BigDecimal total = result != null && result.getTotalScore() != null
                            ? result.getTotalScore()
                            : subjects.stream().map(MySubjectScoreVO::score)
                                    .filter(Objects::nonNull)
                                    .reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new MyExamResultVO(session.getId(), session.getName(),
                            session.getExamDate(), hasScore ? total : null,
                            result == null ? null : result.getClassRank(),
                            result == null ? null : result.getGradeRank(), subjects);
                })
                .toList();
    }

    public MyComparisonVO myComparison(Long baseSessionId, Long targetSessionId) {
        Student student = currentStudent();
        return myComparison(student, baseSessionId, targetSessionId);
    }

    public StudyAdviceVO myAdvice(Long baseSessionId, Long targetSessionId) {
        Student student = currentStudent();
        MyComparisonVO comparison = myComparison(student, baseSessionId, targetSessionId);
        return studyAdviceService.advice(student.getId(), comparison);
    }

    private MyComparisonVO myComparison(Student student, Long baseSessionId, Long targetSessionId) {
        if (baseSessionId == null || targetSessionId == null) {
            throw new BusinessException("请选择两场考试");
        }
        if (baseSessionId.equals(targetSessionId)) {
            throw new BusinessException("请选择两场不同的考试");
        }
        List<MyExamResultVO> sessions = mySessions(student);
        MyExamResultVO base = findSession(sessions, baseSessionId);
        MyExamResultVO target = findSession(sessions, targetSessionId);
        return comparisonService.compare(base, target);
    }

    private MyExamResultVO findSession(List<MyExamResultVO> sessions, Long sessionId) {
        return sessions.stream()
                .filter(session -> session.sessionId().equals(sessionId))
                .findFirst()
                .orElseThrow(() -> BusinessException.notFound("考试场次不存在或不属于当前学生"));
    }

    private BigDecimal resolveTotal(Map<Long, BigDecimal> scores, ExamResult result) {
        if (result != null && result.getTotalScore() != null) {
            return result.getTotalScore();
        }
        if (scores.isEmpty()) {
            return null;
        }
        return scores.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Transactional
    public int saveBatch(ScoreBatchRequest request) {
        List<ScoreItem> items = request.getItems() == null ? List.of() : request.getItems();
        boolean hasResults = request.getResults() != null && !request.getResults().isEmpty();
        if (items.isEmpty() && !hasResults) {
            throw new BusinessException("没有需要保存的成绩");
        }
        Map<Long, Exam> exams = new HashMap<>();
        for (ScoreItem item : items) {
            Exam exam = exams.get(item.getExamId());
            if (exam == null) {
                exam = examMapper.selectById(item.getExamId());
                if (exam == null) {
                    throw BusinessException.notFound("考试不存在");
                }
                exams.put(exam.getId(), exam);
            }
            courseService.requireAccessibleCourse(exam.getCourseId());

            if (item.getScore().compareTo(BigDecimal.valueOf(exam.getFullScore())) > 0) {
                throw new BusinessException("分数不能超过满分 " + exam.getFullScore());
            }
            if (studentMapper.selectById(item.getStudentId()) == null) {
                throw BusinessException.notFound("学生不存在");
            }

            Score existing = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                    .eq(Score::getStudentId, item.getStudentId())
                    .eq(Score::getExamId, item.getExamId()));
            if (existing != null) {
                scoreMapper.update(null, new LambdaUpdateWrapper<Score>()
                        .eq(Score::getId, existing.getId())
                        .set(Score::getScore, item.getScore())
                        .set(Score::getClassRank, item.getClassRank())
                        .set(Score::getGradeRank, item.getGradeRank())
                        .set(Score::getUpdatedAt, LocalDateTime.now()));
            } else {
                Score score = new Score();
                score.setStudentId(item.getStudentId());
                score.setExamId(item.getExamId());
                score.setScore(item.getScore());
                score.setClassRank(item.getClassRank());
                score.setGradeRank(item.getGradeRank());
                score.setUpdatedAt(LocalDateTime.now());
                scoreMapper.insert(score);
            }
        }
        saveResults(request.getResults());
        return items.size();
    }

    private void saveResults(List<ScoreResultItem> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        if (!SecurityUtils.isAdmin()) {
            throw BusinessException.forbidden("无权修改总分与排名");
        }
        for (ScoreResultItem item : results) {
            if (sessionMapper.selectById(item.getSessionId()) == null) {
                throw BusinessException.notFound("考试场次不存在");
            }
            if (studentMapper.selectById(item.getStudentId()) == null) {
                throw BusinessException.notFound("学生不存在");
            }
            BigDecimal total = item.getTotalScore() != null ? item.getTotalScore()
                    : sumStudentSessionScores(item.getStudentId(), item.getSessionId());
            if (total == null) {
                throw new BusinessException("缺少总分");
            }
            ExamResult existing = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                    .eq(ExamResult::getStudentId, item.getStudentId())
                    .eq(ExamResult::getSessionId, item.getSessionId()));
            if (existing == null) {
                ExamResult result = new ExamResult();
                result.setStudentId(item.getStudentId());
                result.setSessionId(item.getSessionId());
                result.setTotalScore(total);
                result.setClassRank(item.getClassRank());
                result.setGradeRank(item.getGradeRank());
                result.setCreatedAt(LocalDateTime.now());
                result.setUpdatedAt(LocalDateTime.now());
                examResultMapper.insert(result);
            } else {
                examResultMapper.update(null, new LambdaUpdateWrapper<ExamResult>()
                        .eq(ExamResult::getId, existing.getId())
                        .set(ExamResult::getTotalScore, total)
                        .set(ExamResult::getClassRank, item.getClassRank())
                        .set(ExamResult::getGradeRank, item.getGradeRank())
                        .set(ExamResult::getUpdatedAt, LocalDateTime.now()));
            }
        }
    }

    private BigDecimal sumStudentSessionScores(Long studentId, Long sessionId) {
        List<Long> examIds = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .eq(Exam::getSessionId, sessionId))
                .stream().map(Exam::getId).toList();
        if (examIds.isEmpty()) {
            return null;
        }
        List<Score> scores = scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, studentId)
                .in(Score::getExamId, examIds));
        if (scores.isEmpty()) {
            return null;
        }
        return scores.stream().map(Score::getScore)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public void delete(Long id) {
        Score score = scoreMapper.selectById(id);
        if (score == null) {
            throw BusinessException.notFound("成绩不存在");
        }
        Exam exam = examMapper.selectById(score.getExamId());
        if (exam != null) {
            courseService.requireAccessibleCourse(exam.getCourseId());
        }
        scoreMapper.deleteById(id);
    }

    /**
     * 删除某学生在某场次的成绩。管理员删除全部科目成绩与场次总分记录；
     * 教师只删除自己任教课程的科目成绩，不触碰 exam_result。
     */
    @Transactional
    public ScoreDeleteResultVO deleteStudentSessionScores(Long sessionId, Long studentId) {
        ExamSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw BusinessException.notFound("考试场次不存在");
        }
        if (studentMapper.selectById(studentId) == null) {
            throw BusinessException.notFound("学生不存在");
        }

        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId));
        List<Exam> accessible = accessibleExams(exams, coursesOf(exams));
        boolean admin = SecurityUtils.isAdmin();
        if (!admin && accessible.isEmpty() && !exams.isEmpty()) {
            throw BusinessException.forbidden("无权删除该学生成绩");
        }

        int scoreCount = 0;
        if (!accessible.isEmpty()) {
            scoreCount = scoreMapper.delete(new LambdaQueryWrapper<Score>()
                    .eq(Score::getStudentId, studentId)
                    .in(Score::getExamId,
                            accessible.stream().map(Exam::getId).toList()));
        }
        boolean totalRemoved = admin && examResultMapper.delete(
                new LambdaQueryWrapper<ExamResult>()
                        .eq(ExamResult::getStudentId, studentId)
                        .eq(ExamResult::getSessionId, sessionId)) > 0;

        if (scoreCount == 0 && !totalRemoved) {
            throw BusinessException.notFound("该学生在本场次没有成绩");
        }
        return new ScoreDeleteResultVO(scoreCount, totalRemoved);
    }

    public List<MyCourseVO> myCourses() {
        Student student = currentStudent();
        List<StudentCourseTotalVO> totals = scoreMapper.selectStudentCourseTotals(student.getId());
        List<MyCourseVO> result = new ArrayList<>();
        for (StudentCourseTotalVO item : totals) {
            List<BigDecimal> allTotals = scoreMapper.selectCourseTotals(item.getCourseId())
                    .stream().map(StudentTotalVO::getTotal).toList();
            long rank = StatsCalculator.rank(item.getTotal(), allTotals);
            result.add(new MyCourseVO(item.getCourseId(), item.getCourseName(), item.getTotal(),
                    rank, allTotals.size()));
        }
        return result;
    }

    private Student currentStudent() {
        Student student = studentMapper.selectOne(new LambdaQueryWrapper<Student>()
                .eq(Student::getUserId, SecurityUtils.currentUserId()));
        if (student == null) {
            throw BusinessException.notFound("当前账号未绑定学生档案");
        }
        return student;
    }
}
