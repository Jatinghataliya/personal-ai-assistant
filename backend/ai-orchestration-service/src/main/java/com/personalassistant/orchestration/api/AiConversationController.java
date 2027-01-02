package com.personalassistant.orchestration.api;

import com.personalassistant.orchestration.service.AiConversationService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ai/conversations")
public class AiConversationController {
    private final AiConversationService conversations;

    public AiConversationController(AiConversationService conversations) {
        this.conversations = conversations;
    }

    @PostMapping("/{conversationId}/messages")
    public AiConversationResponse send(@AuthenticationPrincipal Jwt user,
                                       @PathVariable("conversationId") UUID conversationId,
                                       @RequestHeader("Idempotency-Key") UUID idempotencyKey,
                                       @Valid @RequestBody AiConversationRequests.GenerateMessage request) {
        return conversations.send(user.getTokenValue(), conversationId, idempotencyKey, request.content());
    }
}
