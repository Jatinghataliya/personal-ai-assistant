package com.personalassistant.llmgateway.api;

public record ChatCompletionResponse(String content, String model, Integer promptTokens,
                                     Integer completionTokens, Integer totalTokens,
                                     int contextMessagesIncluded) {
}
