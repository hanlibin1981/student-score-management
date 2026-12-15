package com.score.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.score.common.BusinessException;
import com.score.dto.ExamRequest;
import com.score.entity.Course;
import com.score.entity.Exam;
import com.score.entity.ExamResult;
import com.score.entity.ExamSession;
import com.score.entity.Score;
import com.score.mapper.CourseMapper;
import com.score.mapper.ExamMapper;
import com.score.mapper.ExamResultMapper;
import com.score.mapper.ExamSessionMapper;
import com.score.mapper.ScoreMapper;
import com.score.security.SecurityUtils;
import com.score.vo.ExamDetailVO;
import com.score.vo.ExamSessionDetailVO;
import com.score.vo.ExamSessionOptionVO;
import com.score.vo.ExamVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ExamService {

    private final ExamMapper examMapper;
    private final ExamSessionMapper sessionMapper;
    private final ExamResultMapper examResultMapper;
    private final CourseMapper courseMapper;
    private final ScoreMapper scoreMapper;
    private final CourseService courseService;

    public List<ExamVO> listByCourse(Long courseId) {
        Course course = courseMapper.selectById(courseId);
        if (course == null) {
            throw BusinessException.notFound("课程不存在");
        }
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getCourseId, courseId));
        if (exams.isEmpty()) {
            return List.of();
        }
        Map<Long, ExamSession> sessions = sessionMapper.selectBatchIds(
                        exams.stream().map(Exam::getSessionId).distinct().toList())
                .stream().collect(Collectors.toMap(ExamSession::getId, Function.identity()));
        return exams.stream()
                .map(exam -> ExamVO.from(exam, sessions.get(exam.getSessionId())))
                .sorted(Comparator
                        .comparing(ExamVO::examDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ExamVO::id))
                .toList();
    }

    /**
     * 按考试场次返回下拉选项。教师只看到自己课程下有考试的场次。
     */
    public List<ExamSessionOptionVO> sessions() {
        List<ExamSession> all = sessionMapper.selectList(new LambdaQueryWrapper<ExamSession>()
                .orderByAsc(ExamSession::getExamDate)
                .orderByAsc(ExamSession::getId));
        if (SecurityUtils.isAdmin()) {
            return all.stream()
                    .map(session -> new ExamSessionOptionVO(session.getId(), session.getName(),
                            session.getExamDate()))
                    .toList();
        }
        Set<Long> ownCourseIds = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                        .eq(Course::getTeacherId, SecurityUtils.currentUserId()))
                .stream().map(Course::getId).collect(Collectors.toSet());
        if (ownCourseIds.isEmpty()) {
            return List.of();
        }
        Set<Long> sessionIds = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .in(Exam::getCourseId, ownCourseIds))
                .stream().map(Exam::getSessionId).collect(Collectors.toSet());
        return all.stream()
                .filter(session -> sessionIds.contains(session.getId()))
                .map(session -> new ExamSessionOptionVO(session.getId(), session.getName(),
                        session.getExamDate()))
                .toList();
    }

    @Transactional
    public ExamVO create(ExamRequest request) {
        courseService.requireAccessibleCourse(request.getCourseId());
        ExamSession session = resolveSession(request.getName(), request.getExamDate());
        long exists = examMapper.selectCount(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, session.getId())
                .eq(Exam::getCourseId, request.getCourseId()));
        if (exists > 0) {
            throw BusinessException.conflict("该场次下已存在该课程考试");
        }
        Exam exam = new Exam();
        exam.setSessionId(session.getId());
        exam.setCourseId(request.getCourseId());
        exam.setFullScore(request.getFullScore());
        examMapper.insert(exam);
        return ExamVO.from(exam, session);
    }

    @Transactional
    public ExamVO update(Long id, ExamRequest request) {
        Exam exam = requireExam(id);
        courseService.requireAccessibleCourse(exam.getCourseId());
        ExamSession session = resolveSession(request.getName(), request.getExamDate());
        long exists = examMapper.selectCount(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, session.getId())
                .eq(Exam::getCourseId, exam.getCourseId())
                .ne(Exam::getId, id));
        if (exists > 0) {
            throw BusinessException.conflict("该场次下已存在该课程考试");
        }
        Long oldSessionId = exam.getSessionId();
        Exam update = new Exam();
        update.setId(id);
        update.setSessionId(session.getId());
        update.setFullScore(request.getFullScore());
        examMapper.updateById(update);
        if (!Objects.equals(oldSessionId, session.getId())) {
            // 科目组成变化后，旧场次的总分/排名已失效
            examResultMapper.delete(new LambdaQueryWrapper<ExamResult>()
                    .eq(ExamResult::getSessionId, oldSessionId));
            cleanupIfEmpty(oldSessionId);
        }
        return ExamVO.from(examMapper.selectById(id), session);
    }

    @Transactional
    public void delete(Long id) {
        Exam exam = requireExam(id);
        courseService.requireAccessibleCourse(exam.getCourseId());
        scoreMapper.delete(new LambdaQueryWrapper<Score>().eq(Score::getExamId, id));
        examMapper.deleteById(id);
        cleanupIfEmpty(exam.getSessionId());
    }

    public ExamSessionDetailVO sessionDetail(Long id) {
        ExamSession session = sessionMapper.selectById(id);
        if (session == null) {
            throw BusinessException.notFound("考试场次不存在");
        }
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, id)
                .orderByAsc(Exam::getCourseId));
        Map<Long, Course> courses = exams.isEmpty() ? Map.of()
                : courseMapper.selectBatchIds(
                        exams.stream().map(Exam::getCourseId).distinct().toList())
                .stream().collect(Collectors.toMap(Course::getId, Function.identity()));
        List<ExamDetailVO> details = exams.stream()
                .filter(exam -> courses.containsKey(exam.getCourseId()))
                .map(exam -> new ExamDetailVO(exam.getId(), exam.getCourseId(),
                        courses.get(exam.getCourseId()).getName(), exam.getFullScore()))
                .toList();
        return new ExamSessionDetailVO(session.getId(), session.getName(),
                session.getExamDate(), details);
    }

    public Exam requireExam(Long id) {
        Exam exam = examMapper.selectById(id);
        if (exam == null) {
            throw BusinessException.notFound("考试不存在");
        }
        return exam;
    }

    private ExamSession resolveSession(String name, LocalDate date) {
        ExamSession existing = sessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                .eq(ExamSession::getName, name));
        if (existing == null) {
            ExamSession session = new ExamSession();
            session.setName(name);
            session.setExamDate(date);
            sessionMapper.insert(session);
            return session;
        }
        if (date != null && !date.equals(existing.getExamDate())) {
            ExamSession update = new ExamSession();
            update.setId(existing.getId());
            update.setExamDate(date);
            sessionMapper.updateById(update);
            existing.setExamDate(date);
        }
        return existing;
    }

    private void cleanupIfEmpty(Long sessionId) {
        long remaining = examMapper.selectCount(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId));
        if (remaining == 0) {
            examResultMapper.delete(new LambdaQueryWrapper<ExamResult>()
                    .eq(ExamResult::getSessionId, sessionId));
            sessionMapper.deleteById(sessionId);
        }
    }
}
