package com.score.vo;

import java.time.Instant;
import java.util.List;

public record StudyAdviceVO(String source, List<String> suggestions,
                            Instant generatedAt, boolean cached, String note) {
}
