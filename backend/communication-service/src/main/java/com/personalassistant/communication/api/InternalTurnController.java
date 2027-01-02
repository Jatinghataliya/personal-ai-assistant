package com.personalassistant.communication.api;

import com.personalassistant.communication.domain.Message;
import com.personalassistant.communication.domain.TurnClaim;
import com.personalassistant.communication.service.ConversationApplicationService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/conversation-turns")
public class InternalTurnController {
    private final ConversationApplicationService conversations;

    public InternalTurnController(ConversationApplicationService conversations) {
        this.conversations = conversations;
    }

    @PostMapping("/{turnId}/claim")
    public TurnClaim claim(@PathVariable("turnId") UUID turnId) {
        return conversations.claimTurn(turnId);
    }

    @PostMapping("/{turnId}/complete")
    public Message complete(@PathVariable("turnId") UUID turnId, @Valid @RequestBody TurnRequests.CompleteTurn request) {
        return conversations.completeTurn(turnId, request.claimToken(), request.content());
    }

    @PostMapping("/{turnId}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void release(@PathVariable("turnId") UUID turnId, @RequestBody TurnRequests.ReleaseTurn request) {
        conversations.releaseTurn(turnId, request.claimToken());
    }
}
