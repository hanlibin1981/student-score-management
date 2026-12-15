package com.score.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.score.common.BusinessException;
import com.score.common.Role;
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
import com.score.vo.CourseComparisonVO;
import com.score.vo.DistributionItemVO;
import com.score.vo.FailingStudentVO;
import com.score.vo.OverallStatsVO;
import com.score.vo.OverviewVO;
import com.score.vo.SessionSummaryRowVO;
import com.score.vo.SessionSummaryStatsVO;
import com.score.vo.SessionSummaryVO;
import com.score.vo.TrendPointVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AnalysisService {

    private static final String[] RANGES = {"90-100", "80-89", "70-79", "60-69", "<60"};

    private final StudentMapper studentMapper;
    private final CourseMapper courseMapper;
    private final ExamMapper examMapper;
    private final ExamSessionMapper sessionMapper;
    private final ExamResultMapper examResultMapper;
    private final ScoreMapper scoreMapper;
    private final CourseService courseService;

    public OverviewVO overview() {
        Long teacherId = scopeTeacherId();
        long studentCount = studentMapper.selectCount(null);
        long courseCount = teacherId == null
                ? courseMapper.selectCount(null)
                : courseMapper.selectCount(new LambdaQueryWrapper<Course>()
                        .eq(Course::getTeacherId, teacherId));

        OverallStatsVO stats = scoreMapper.selectOverallStats(teacherId);
        BigDecimal avgScore = stats == null || stats.getAvgScore() == null
                ? BigDecimal.ZERO : stats.getAvgScore();
        BigDecimal passRate = stats == null || stats.getPassRate() == null
                ? BigDecimal.ZERO : stats.getPassRate();
        return new OverviewVO(studentCount, courseCount, avgScore, passRate);
    }

    public List<DistributionItemVO> distribution(Long examId) {
        Exam exam = requireAccessibleExam(examId);
        Map<String, Integer> counts = scoreMapper.selectDistribution(exam.getId()).stream()
                .collect(Collectors.toMap(DistributionItemVO::getName, DistributionItemVO::getCount));
        return Arrays.stream(RANGES)
                .map(range -> {
                    DistributionItemVO item = new DistributionItemVO();
                    item.setName(range);
                    item.setCount(counts.getOrDefault(range, 0));
                    return item;
                })
                .toList();
    }

    public List<FailingStudentVO> failing(Long examId, BigDecimal threshold) {
        requireAccessibleExam(examId);
        return scoreMapper.selectFailing(examId, threshold);
    }

    public List<CourseComparisonVO> courseComparison() {
        return scoreMapper.selectCourseComparison(scopeTeacherId());
    }

    /**
     * 场次总分与排名汇总。总分优先取导入值，缺失时用各科之和兜底；排名只取导入值。
     */
    public SessionSummaryVO sessionSummary(Long sessionId, String className) {
        ExamSession session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw BusinessException.notFound("考试场次不存在");
        }
        List<Student> students = studentMapper.selectList(new LambdaQueryWrapper<Student>()
                .eq(StringUtils.hasText(className), Student::getClassName, className)
                .orderByAsc(Student::getStudentNo));
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId));

        Map<Long, BigDecimal> computed = new HashMap<>();
        if (!exams.isEmpty()) {
            scoreMapper.selectList(new LambdaQueryWrapper<Score>()
                            .in(Score::getExamId, exams.stream().map(Exam::getId).toList()))
                    .forEach(score -> computed.merge(score.getStudentId(), score.getScore(),
                            BigDecimal::add));
        }
        Map<Long, ExamResult> results = new HashMap<>();
        if (!students.isEmpty()) {
            examResultMapper.selectList(new LambdaQueryWrapper<ExamResult>()
                            .eq(ExamResult::getSessionId, sessionId)
                            .in(ExamResult::getStudentId,
                                    students.stream().map(Student::getId).toList()))
                    .forEach(result -> results.put(result.getStudentId(), result));
        }

        List<SessionSummaryRowVO> rows = students.stream()
                .map(student -> {
                    ExamResult result = results.get(student.getId());
                    BigDecimal total = result != null && result.getTotalScore() != null
                            ? result.getTotalScore() : computed.get(student.getId());
                    return new SessionSummaryRowVO(student.getStudentNo(), student.getName(),
                            student.getClassName(), total,
                            result == null ? null : result.getClassRank(),
                            result == null ? null : result.getGradeRank());
                })
                .sorted(Comparator
                        .comparing(SessionSummaryRowVO::classRank,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(SessionSummaryRowVO::studentNo))
                .toList();

        List<BigDecimal> totals = rows.stream().map(SessionSummaryRowVO::totalScore)
                .filter(Objects::nonNull).toList();
        BigDecimal avg = totals.isEmpty() ? null
                : totals.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                        .divide(BigDecimal.valueOf(totals.size()), 1, RoundingMode.HALF_UP);
        BigDecimal max = totals.isEmpty() ? null : Collections.max(totals);
        BigDecimal min = totals.isEmpty() ? null : Collections.min(totals);
        return new SessionSummaryVO(session.getId(), session.getName(), session.getExamDate(),
                new SessionSummaryStatsVO(totals.size(), avg, max, min), rows);
    }

    public List<TrendPointVO> trend(Long studentId, Long courseId) {
        if (courseId == null) {
            throw new BusinessException("请选择课程");
        }
        Long resolvedStudentId;
        if (Role.STUDENT.equals(SecurityUtils.current().role())) {
            resolvedStudentId = currentStudent().getId();
        } else {
            if (studentId == null) {
                throw new BusinessException("请选择学生");
            }
            courseService.requireAccessibleCourse(courseId);
            resolvedStudentId = studentId;
        }
        return scoreMapper.selectTrend(resolvedStudentId, courseId);
    }

    private Exam requireAccessibleExam(Long examId) {
        Exam exam = examMapper.selectById(examId);
        if (exam == null) {
            throw BusinessException.notFound("考试不存在");
        }
        courseService.requireAccessibleCourse(exam.getCourseId());
        return exam;
    }

    private Long scopeTeacherId() {
        return Role.TEACHER.equals(SecurityUtils.current().role())
                ? SecurityUtils.currentUserId() : null;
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
