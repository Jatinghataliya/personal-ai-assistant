package com.personalassistant.communication.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public final class TurnRequests {
    private TurnRequests() { }

    public record BeginTurn(@NotBlank @Size(max = 8000) String content) { }
    public record CompleteTurn(UUID claimToken, @NotBlank @Size(max = 16000) String content) { }
    public record ReleaseTurn(UUID claimToken) { }
}
