package com.personalassistant.communication.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class ConversationRequests {
    private ConversationRequests() {
    }

    public record CreateConversation(@NotBlank @Size(max = 200) String title) {
    }

    public record RenameConversation(@NotBlank @Size(max = 200) String title) {
    }

    public record CreateMessage(@NotBlank @Size(max = 16000) String content) {
    }
}
