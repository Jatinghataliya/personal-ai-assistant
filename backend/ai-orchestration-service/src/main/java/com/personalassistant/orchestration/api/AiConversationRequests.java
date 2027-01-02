package com.personalassistant.orchestration.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class AiConversationRequests {
    private AiConversationRequests() { }

    public record GenerateMessage(@NotBlank @Size(max = 8000) String content) { }
}
