package com.score.service;

import com.score.config.AiProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArkScoreImageAnalyzerTest {

    @Test
    void sendsImageAndParsesResult() {
        AiProperties properties = new AiProperties();
        properties.setApiKey("test-key");
        ArkChatClient client = mock(ArkChatClient.class);
        String json = """
                {"studentName":"测试学生","subjects":[{"courseName":"语文","score":88}]}""";
        when(client.complete(any(), anyInt(), eq(true))).thenReturn(Optional.of(json));

        ArkScoreImageAnalyzer analyzer = new ArkScoreImageAnalyzer(
                properties, client, new ScoreSheetParser(JsonMapper.builder().build()));
        Optional<ParsedScoreSheet> result = analyzer.analyze(
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47}, "image/png");

        assertThat(result).isPresent();
        assertThat(result.get().studentName()).isEqualTo("测试学生");
        assertThat(result.get().subjects().get(0).score()).isEqualByComparingTo("88");
    }
}
