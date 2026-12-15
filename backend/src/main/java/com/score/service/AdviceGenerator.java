package com.score.service;

import com.score.vo.MyComparisonVO;

import java.util.List;
import java.util.Optional;

public interface AdviceGenerator {
    Optional<List<String>> generate(MyComparisonVO comparison);
}
