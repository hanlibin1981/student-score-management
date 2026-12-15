package com.score.vo;

import java.util.List;

public record ScoreImportResultVO(int importedRows, int importedScores, List<Long> sessionIds) {
}
