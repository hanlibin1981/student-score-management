package com.score.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.score.common.BusinessException;
import com.score.dto.ScoreImportConfirmRequest;
import com.score.dto.ScoreImportRowRequest;
import com.score.dto.ScoreImportSubjectRequest;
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
import com.score.vo.ImportImageResultVO;
import com.score.vo.ImportSubjectVO;
import com.score.vo.ScoreImportResultVO;
import com.score.vo.StudentCandidateVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ScoreImportService {

    private static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    private static final Map<String, String> COURSE_ALIASES = Map.of(
            "政治", "思想政治",
            "思政", "思想政治");

    private final ScoreImageAnalyzer analyzer;
    private final ExamSessionMapper sessionMapper;
    private final ExamMapper examMapper;
    private final CourseMapper courseMapper;
    private final StudentMapper studentMapper;
    private final ScoreMapper scoreMapper;
    private final ExamResultMapper examResultMapper;

    public ImportImageResultVO analyze(MultipartFile file, Long defaultSessionId) {
        String fileName = file == null || file.getOriginalFilename() == null
                ? "image" : file.getOriginalFilename();
        byte[] bytes = validateImage(file);
        String mimeType = detectMimeType(bytes);

        Optional<ParsedScoreSheet> parsedOptional = analyzer.analyze(bytes, mimeType);
        if (parsedOptional.isEmpty()) {
            return ImportImageResultVO.failure(fileName,
                    "未能识别图片中的成绩信息，请确认图片清晰后重试");
        }
        ParsedScoreSheet parsed = parsedOptional.get();

        ExamSession session = null;
        if (StringUtils.hasText(parsed.examName())) {
            session = sessionMapper.selectOne(new LambdaQueryWrapper<ExamSession>()
                    .eq(ExamSession::getName, parsed.examName().trim()));
        }
        if (session == null && defaultSessionId != null) {
            session = sessionMapper.selectById(defaultSessionId);
        }

        List<Student> candidates = StringUtils.hasText(parsed.studentName())
                ? studentMapper.selectList(new LambdaQueryWrapper<Student>()
                        .eq(Student::getName, parsed.studentName().trim()))
                : List.of();
        Long studentId = candidates.size() == 1 ? candidates.get(0).getId() : null;
        String studentName = studentId != null ? candidates.get(0).getName() : parsed.studentName();

        Map<String, CourseExam> courseIndex = session == null
                ? Map.of() : loadCourseIndex(session.getId());
        Map<String, Course> globalCourses = loadGlobalCourseIndex();

        List<ImportSubjectVO> subjects = new ArrayList<>();
        List<String> autoCreated = new ArrayList<>();
        BigDecimal importedSum = BigDecimal.ZERO;
        int importedCount = 0;
        for (ParsedSubject subject : parsed.subjects()) {
            CourseExam matched = courseIndex.get(normalizeCourseName(subject.courseName()));
            if (matched == null) {
                Course global = globalCourses.get(normalizeCourseName(subject.courseName()));
                Integer inferredFullScore = global == null ? 100 : inferFullScore(global.getId());
                autoCreated.add(subject.courseName());
                subjects.add(new ImportSubjectVO(subject.courseName(),
                        global == null ? null : global.getId(), null, inferredFullScore,
                        subject.score(), subject.classRank(), subject.gradeRank(),
                        false, true));
            } else {
                subjects.add(new ImportSubjectVO(subject.courseName(),
                        matched.course().getId(), matched.exam().getId(),
                        matched.exam().getFullScore(), subject.score(),
                        subject.classRank(), subject.gradeRank(), true, false));
            }
            if (subject.score() != null) {
                importedSum = importedSum.add(subject.score());
                importedCount++;
            }
        }

        List<String> warnings = new ArrayList<>();
        if (session == null) {
            warnings.add("未匹配到考试场次，请手动选择");
        }
        if (studentId == null) {
            warnings.add(candidates.isEmpty() ? "未匹配到学生，请手动选择"
                    : "存在同名学生，请手动选择");
        }
        if (!autoCreated.isEmpty()) {
            warnings.add("以下科目将自动创建并加入场次：" + String.join("、", autoCreated));
        }
        if (parsed.totalScore() == null) {
            warnings.add("图片未提供总分，导入时将使用各科之和");
        } else if (importedCount > 0 && parsed.totalScore().compareTo(importedSum) != 0) {
            warnings.add("总分与将导入科目之和不一致，请核对");
        }

        List<StudentCandidateVO> candidateVOs = candidates.stream()
                .map(student -> new StudentCandidateVO(student.getId(), student.getStudentNo(),
                        student.getName(), student.getClassName()))
                .toList();

        return new ImportImageResultVO(fileName, true, null, parsed.examName(),
                session == null ? null : session.getId(),
                session == null ? null : session.getName(),
                studentId, studentName, candidateVOs, subjects,
                parsed.totalScore(), parsed.classRank(), parsed.gradeRank(), warnings);
    }

    @Transactional
    public ScoreImportResultVO confirm(ScoreImportConfirmRequest request) {
        if (request.getRows() == null || request.getRows().isEmpty()) {
            throw new BusinessException("没有需要导入的成绩");
        }
        Set<String> pairs = new HashSet<>();
        Set<Long> sessionIds = new LinkedHashSet<>();
        int importedRows = 0;
        int importedScores = 0;

        for (ScoreImportRowRequest row : request.getRows()) {
            if (row.getSessionId() == null || row.getStudentId() == null) {
                throw new BusinessException("缺少场次或学生");
            }
            if (row.getSubjects() == null || row.getSubjects().isEmpty()) {
                throw new BusinessException("至少导入一科成绩");
            }
            String pairKey = row.getStudentId() + ":" + row.getSessionId();
            if (!pairs.add(pairKey)) {
                throw new BusinessException("存在重复的学生+场次");
            }
            ExamSession session = sessionMapper.selectById(row.getSessionId());
            if (session == null) {
                throw BusinessException.notFound("考试场次不存在");
            }
            if (studentMapper.selectById(row.getStudentId()) == null) {
                throw BusinessException.notFound("学生不存在");
            }
            Map<Long, Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                            .eq(Exam::getSessionId, session.getId()))
                    .stream()
                    .collect(Collectors.toMap(Exam::getCourseId, Function.identity()));

            Set<Long> seenCourses = new HashSet<>();
            BigDecimal sum = BigDecimal.ZERO;
            int rowScores = 0;
            for (ScoreImportSubjectRequest subject : row.getSubjects()) {
                if (subject.getCourseId() == null || subject.getScore() == null) {
                    throw new BusinessException("科目或分数不能为空");
                }
                if (!seenCourses.add(subject.getCourseId())) {
                    throw new BusinessException("同一科目重复");
                }
                Exam exam = exams.get(subject.getCourseId());
                if (exam == null) {
                    throw new BusinessException("科目不属于该考试场次");
                }
                if (subject.getScore().compareTo(BigDecimal.ZERO) < 0
                        || subject.getScore().compareTo(
                        BigDecimal.valueOf(exam.getFullScore())) > 0) {
                    throw new BusinessException("分数不能超过满分 " + exam.getFullScore());
                }
                upsertScore(row.getStudentId(), exam.getId(), subject);
                sum = sum.add(subject.getScore());
                rowScores++;
            }
            BigDecimal total = row.getTotalScore() != null ? row.getTotalScore()
                    : (rowScores > 0 ? sum : null);
            if (total == null) {
                throw new BusinessException("缺少总分");
            }
            upsertExamResult(row.getStudentId(), session.getId(), total,
                    row.getClassRank(), row.getGradeRank());
            importedRows++;
            importedScores += rowScores;
            sessionIds.add(session.getId());
        }
        return new ScoreImportResultVO(importedRows, importedScores,
                new ArrayList<>(sessionIds));
    }

    private void upsertScore(Long studentId, Long examId, ScoreImportSubjectRequest subject) {
        Score existing = scoreMapper.selectOne(new LambdaQueryWrapper<Score>()
                .eq(Score::getStudentId, studentId)
                .eq(Score::getExamId, examId));
        if (existing != null) {
            scoreMapper.update(null, new LambdaUpdateWrapper<Score>()
                    .eq(Score::getId, existing.getId())
                    .set(Score::getScore, subject.getScore())
                    .set(Score::getClassRank, subject.getClassRank())
                    .set(Score::getGradeRank, subject.getGradeRank())
                    .set(Score::getUpdatedAt, LocalDateTime.now()));
        } else {
            Score score = new Score();
            score.setStudentId(studentId);
            score.setExamId(examId);
            score.setScore(subject.getScore());
            score.setClassRank(subject.getClassRank());
            score.setGradeRank(subject.getGradeRank());
            score.setUpdatedAt(LocalDateTime.now());
            scoreMapper.insert(score);
        }
    }

    private void upsertExamResult(Long studentId, Long sessionId, BigDecimal total,
                                  Integer classRank, Integer gradeRank) {
        ExamResult existing = examResultMapper.selectOne(new LambdaQueryWrapper<ExamResult>()
                .eq(ExamResult::getStudentId, studentId)
                .eq(ExamResult::getSessionId, sessionId));
        if (existing != null) {
            examResultMapper.update(null, new LambdaUpdateWrapper<ExamResult>()
                    .eq(ExamResult::getId, existing.getId())
                    .set(ExamResult::getTotalScore, total)
                    .set(ExamResult::getClassRank, classRank)
                    .set(ExamResult::getGradeRank, gradeRank)
                    .set(ExamResult::getUpdatedAt, LocalDateTime.now()));
        } else {
            ExamResult result = new ExamResult();
            result.setStudentId(studentId);
            result.setSessionId(sessionId);
            result.setTotalScore(total);
            result.setClassRank(classRank);
            result.setGradeRank(gradeRank);
            result.setUpdatedAt(LocalDateTime.now());
            examResultMapper.insert(result);
        }
    }

    private Map<String, Course> loadGlobalCourseIndex() {
        Map<String, Course> index = new LinkedHashMap<>();
        for (Course course : courseMapper.selectList(new LambdaQueryWrapper<Course>()
                .orderByAsc(Course::getId))) {
            index.putIfAbsent(normalizeCourseName(course.getName()), course);
        }
        return index;
    }

    private Integer inferFullScore(Long courseId) {
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getCourseId, courseId)
                .orderByDesc(Exam::getId));
        return exams.isEmpty() || exams.get(0).getFullScore() == null
                ? 100 : exams.get(0).getFullScore();
    }

    private Map<String, CourseExam> loadCourseIndex(Long sessionId) {
        List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                .eq(Exam::getSessionId, sessionId));
        if (exams.isEmpty()) {
            return Map.of();
        }
        Map<Long, Course> courses = courseMapper.selectBatchIds(
                        exams.stream().map(Exam::getCourseId).distinct().toList())
                .stream().collect(Collectors.toMap(Course::getId, Function.identity()));
        Map<String, CourseExam> index = new LinkedHashMap<>();
        for (Exam exam : exams) {
            Course course = courses.get(exam.getCourseId());
            if (course != null) {
                index.put(normalizeCourseName(course.getName()), new CourseExam(course, exam));
            }
        }
        return index;
    }

    private String normalizeCourseName(String name) {
        if (name == null) {
            return "";
        }
        String base = name.replaceAll("[（(].*?[）)]", "")
                .replace("得分", "")
                .replaceAll("^[-－]+|[-－]+$", "")
                .replaceAll("\\s+", "")
                .trim();
        return COURSE_ALIASES.getOrDefault(base, base);
    }

    private byte[] validateImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请选择图片");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException("单张图片不能超过 10MB");
        }
        try {
            byte[] bytes = file.getBytes();
            detectMimeType(bytes);
            return bytes;
        } catch (IOException e) {
            throw new BusinessException("图片读取失败");
        }
    }

    private String detectMimeType(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N'
                && bytes[3] == 'G' && bytes[4] == 0x0D && bytes[5] == 0x0A
                && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "image/png";
        }
        if (bytes.length >= 12
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        throw new BusinessException("仅支持 JPG、PNG、WebP 图片");
    }

    private record CourseExam(Course course, Exam exam) {
    }
}
