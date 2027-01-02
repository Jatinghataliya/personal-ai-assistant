package com.personalassistant.llmgateway.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ChatCompletionRequest(
        @NotBlank @Size(max = 2000) String systemInstruction,
        @NotEmpty @Size(max = 100) List<@Valid ChatMessage> messages,
        @Min(1) Integer maxTokens) {
    public ChatCompletionRequest(String systemInstruction, List<ChatMessage> messages) {
        this(systemInstruction, messages, null);
    }

    public record ChatMessage(@NotBlank String role, @NotBlank @Size(max = 16000) String content) {
    }
}
