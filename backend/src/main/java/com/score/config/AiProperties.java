package com.score.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai")
public class AiProperties {
    private String baseUrl = "https://ark.cn-beijing.volces.com/api/v3";
    private String apiKey = "";
    private String model = "deepseek-v4-1-flash-261017";
    private int timeoutSeconds = 60;
    private int maxTokens = 600;
    private int cacheMinutes = 10;

    public boolean configured() {
        return apiKey != null && !apiKey.isBlank();
    }
}
