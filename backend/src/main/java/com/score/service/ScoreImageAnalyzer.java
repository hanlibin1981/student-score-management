package com.score.service;

import java.util.Optional;

public interface ScoreImageAnalyzer {
    Optional<ParsedScoreSheet> analyze(byte[] image, String mimeType);
}
