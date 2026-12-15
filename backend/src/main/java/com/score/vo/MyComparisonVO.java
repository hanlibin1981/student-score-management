package com.score.vo;

import java.math.BigDecimal;
import java.util.List;

public record MyComparisonVO(ExamSnapshotVO base, ExamSnapshotVO target,
                             BigDecimal totalDelta, Integer classRankDelta,
                             Integer gradeRankDelta, List<ComparisonSubjectVO> subjects) {
}
