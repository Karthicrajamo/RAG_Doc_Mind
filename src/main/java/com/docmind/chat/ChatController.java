package com.docmind.chat;

import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.UUID;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    public record ChatRequest(@NotBlank String question, UUID documentId) {}

    /**
     * Streams the answer as Server-Sent Events.
     * First event: "sources" (JSON list of retrieved excerpts).
     * Then: "token" events with the answer text.
     * Finally: "done".
     */
    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> chat(@RequestBody ChatRequest request) {
        return chatService.streamChat(request.question(), request.documentId());
    }
}
