package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.ExamSnapshotVO;
import com.score.vo.MyComparisonVO;
import com.score.vo.MyExamResultVO;
import com.score.vo.MySubjectScoreVO;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ComparisonService {

    public MyComparisonVO compare(MyExamResultVO base, MyExamResultVO target) {
        Map<Long, MySubjectScoreVO> baseSubjects = base.subjects().stream()
                .collect(Collectors.toMap(MySubjectScoreVO::courseId, Function.identity(),
                        (left, right) -> left));
        Map<Long, MySubjectScoreVO> targetSubjects = target.subjects().stream()
                .collect(Collectors.toMap(MySubjectScoreVO::courseId, Function.identity(),
                        (left, right) -> left));

        Set<Long> courseIds = new TreeSet<>(baseSubjects.keySet());
        courseIds.addAll(targetSubjects.keySet());

        List<ComparisonSubjectVO> subjects = new ArrayList<>();
        for (Long courseId : courseIds) {
            MySubjectScoreVO baseSubject = baseSubjects.get(courseId);
            MySubjectScoreVO targetSubject = targetSubjects.get(courseId);
            MySubjectScoreVO any = baseSubject != null ? baseSubject : targetSubject;
            BigDecimal baseRate = rate(baseSubject);
            BigDecimal targetRate = rate(targetSubject);
            subjects.add(new ComparisonSubjectVO(
                    courseId, any.courseName(),
                    baseSubject == null ? null : baseSubject.score(),
                    baseSubject == null ? null : baseSubject.fullScore(),
                    baseRate,
                    targetSubject == null ? null : targetSubject.score(),
                    targetSubject == null ? null : targetSubject.fullScore(),
                    targetRate,
                    subtract(targetRate, baseRate),
                    baseSubject == null ? null : baseSubject.classRank(),
                    targetSubject == null ? null : targetSubject.classRank(),
                    rankDelta(baseSubject == null ? null : baseSubject.classRank(),
                            targetSubject == null ? null : targetSubject.classRank()),
                    baseSubject == null ? null : baseSubject.gradeRank(),
                    targetSubject == null ? null : targetSubject.gradeRank(),
                    rankDelta(baseSubject == null ? null : baseSubject.gradeRank(),
                            targetSubject == null ? null : targetSubject.gradeRank())));
        }

        return new MyComparisonVO(
                ExamSnapshotVO.from(base),
                ExamSnapshotVO.from(target),
                subtract(target.totalScore(), base.totalScore()),
                rankDelta(base.classRank(), target.classRank()),
                rankDelta(base.gradeRank(), target.gradeRank()),
                subjects);
    }

    private BigDecimal rate(MySubjectScoreVO subject) {
        if (subject == null || subject.score() == null || subject.fullScore() == null
                || subject.fullScore() <= 0) {
            return null;
        }
        return subject.score().multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(subject.fullScore()), 1, RoundingMode.HALF_UP);
    }

    private BigDecimal subtract(BigDecimal target, BigDecimal base) {
        if (target == null || base == null) {
            return null;
        }
        return target.subtract(base).setScale(1, RoundingMode.HALF_UP);
    }

    private Integer rankDelta(Integer base, Integer target) {
        if (base == null || target == null) {
            return null;
        }
        return base - target;
    }
}
