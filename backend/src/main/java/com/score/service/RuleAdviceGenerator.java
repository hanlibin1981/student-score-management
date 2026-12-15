package com.score.service;

import com.score.vo.ComparisonSubjectVO;
import com.score.vo.MyComparisonVO;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class RuleAdviceGenerator {

    private static final BigDecimal FIVE = new BigDecimal("5");
    private static final BigDecimal SIXTY = new BigDecimal("60");

    public List<String> generate(MyComparisonVO comparison) {
        List<String> suggestions = new ArrayList<>();
        Set<Long> mentioned = new HashSet<>();

        comparison.subjects().stream()
                .filter(subject -> subject.rateDelta() != null
                        && subject.rateDelta().compareTo(FIVE.negate()) <= 0)
                .sorted(Comparator.comparing(ComparisonSubjectVO::rateDelta))
                .forEach(subject -> add(suggestions, mentioned, subject.courseId(),
                        decline(subject)));

        comparison.subjects().stream()
                .filter(subject -> subject.targetRate() != null
                        && subject.targetRate().compareTo(SIXTY) < 0)
                .sorted(Comparator.comparing(ComparisonSubjectVO::targetRate))
                .forEach(subject -> add(suggestions, mentioned, subject.courseId(),
                        weak(subject)));

        if (suggestions.size() < 3
                && (dropped(comparison.classRankDelta()) || dropped(comparison.gradeRankDelta()))) {
            suggestions.add("整体排名下滑，建议调整作息与复习节奏。");
        }

        comparison.subjects().stream()
                .filter(subject -> subject.rateDelta() != null
                        && subject.rateDelta().compareTo(FIVE) >= 0)
                .sorted(Comparator.comparing(ComparisonSubjectVO::rateDelta).reversed())
                .forEach(subject -> add(suggestions, mentioned, subject.courseId(),
                        improve(subject)));

        if (suggestions.isEmpty()) {
            suggestions.add("两次成绩整体稳定，建议保持节奏并关注薄弱科目。");
        }
        return suggestions.stream().limit(3).toList();
    }

    private void add(List<String> suggestions, Set<Long> mentioned, Long courseId, String text) {
        if (suggestions.size() < 3 && mentioned.add(courseId)) {
            suggestions.add(text);
        }
    }

    private boolean dropped(Integer delta) {
        return delta != null && delta <= -5;
    }

    private String decline(ComparisonSubjectVO subject) {
        return String.format("%s得分率下降 %.1f 个百分点（%.1f%% → %.1f%%），建议优先复盘错题、回归基础概念。",
                subject.courseName(), subject.rateDelta().abs().doubleValue(),
                subject.baseRate().doubleValue(), subject.targetRate().doubleValue());
    }

    private String weak(ComparisonSubjectVO subject) {
        return String.format("%s得分率 %.1f%%，基础较薄弱，建议每天固定时间补基础。",
                subject.courseName(), subject.targetRate().doubleValue());
    }

    private String improve(ComparisonSubjectVO subject) {
        return String.format("%s得分率提升 %.1f 个百分点（%.1f%% → %.1f%%），保持当前方法。",
                subject.courseName(), subject.rateDelta().doubleValue(),
                subject.baseRate().doubleValue(), subject.targetRate().doubleValue());
    }
}
