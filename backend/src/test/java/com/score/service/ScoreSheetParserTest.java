package com.score.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ScoreSheetParserTest {

    private final ScoreSheetParser parser = new ScoreSheetParser(JsonMapper.builder().build());

    @Test
    void parsesEnglishKeys() {
        String json = """
                {"studentName":"测试学生","examName":"2026年12月月考",
                 "subjects":[{"courseName":"语文","score":88,"classRank":3,"gradeRank":12}],
                 "totalScore":259,"classRank":12,"gradeRank":45}""";
        ParsedScoreSheet sheet = parser.parse(json).orElseThrow();
        assertThat(sheet.studentName()).isEqualTo("测试学生");
        assertThat(sheet.examName()).isEqualTo("2026年12月月考");
        assertThat(sheet.totalScore()).isEqualByComparingTo("259");
        assertThat(sheet.subjects()).hasSize(1);
        assertThat(sheet.subjects().get(0).courseName()).isEqualTo("语文");
        assertThat(sheet.subjects().get(0).score()).isEqualByComparingTo("88");
    }

    @Test
    void parsesChineseKeysAndObjectSubjects() {
        String json = """
                {"姓名":"测试学生","考试名称":"2026年12月月考",
                 "各科分数":{"语文":88,"数学":"92分"},"总分":259,
                 "班级排名":12,"年级排名":45}""";
        ParsedScoreSheet sheet = parser.parse(json).orElseThrow();
        assertThat(sheet.studentName()).isEqualTo("测试学生");
        assertThat(sheet.subjects()).extracting(ParsedSubject::courseName)
                .containsExactly("语文", "数学");
        assertThat(sheet.subjects().get(1).score()).isEqualByComparingTo("92");
    }

    @Test
    void stripsCodeFenceAndNumbersWithUnits() {
        String json = """
                ```json
                {"studentName":"测试学生","subjects":[{"courseName":"英语","score":"79分"}]}
                ```""";
        ParsedScoreSheet sheet = parser.parse(json).orElseThrow();
        assertThat(sheet.subjects().get(0).score()).isEqualByComparingTo("79");
    }

    @Test
    void invalidJsonReturnsEmpty() {
        assertThat(parser.parse("not json")).isEmpty();
        assertThat(parser.parse(null)).isEmpty();
        assertThat(parser.parse("{\"studentName\":\"测试\"}")).isEmpty();
    }
}
