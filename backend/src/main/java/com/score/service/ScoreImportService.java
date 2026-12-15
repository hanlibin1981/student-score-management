package com.score.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.score.common.BusinessException;
import com.score.entity.Course;
import com.score.entity.Exam;
import com.score.entity.ExamSession;
import com.score.entity.Student;
import com.score.mapper.CourseMapper;
import com.score.mapper.ExamMapper;
import com.score.mapper.ExamSessionMapper;
import com.score.mapper.StudentMapper;
import com.score.vo.ImportImageResultVO;
import com.score.vo.ImportSubjectVO;
import com.score.vo.StudentCandidateVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

        List<ImportSubjectVO> subjects = new ArrayList<>();
        List<String> unmatched = new ArrayList<>();
        BigDecimal matchedSum = BigDecimal.ZERO;
        int matchedCount = 0;
        for (ParsedSubject subject : parsed.subjects()) {
            CourseExam matched = courseIndex.get(normalizeCourseName(subject.courseName()));
            if (matched == null) {
                unmatched.add(subject.courseName());
                subjects.add(new ImportSubjectVO(subject.courseName(), null, null, null,
                        subject.score(), subject.classRank(), subject.gradeRank(), false));
            } else {
                subjects.add(new ImportSubjectVO(subject.courseName(),
                        matched.course().getId(), matched.exam().getId(),
                        matched.exam().getFullScore(), subject.score(),
                        subject.classRank(), subject.gradeRank(), true));
                if (subject.score() != null) {
                    matchedSum = matchedSum.add(subject.score());
                    matchedCount++;
                }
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
        if (!unmatched.isEmpty()) {
            warnings.add("以下科目未在场次中找到：" + String.join("、", unmatched));
        }
        if (parsed.totalScore() == null) {
            warnings.add("图片未提供总分，导入时将使用各科之和");
        } else if (matchedCount > 0 && parsed.totalScore().compareTo(matchedSum) != 0) {
            warnings.add("总分与已匹配科目之和不一致，请核对");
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
