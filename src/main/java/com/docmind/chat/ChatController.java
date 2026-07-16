package com.docmind.chat;

import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final RagService ragService;

    public record ChatRequest(@NotBlank String question, UUID documentId) {}

    /**
     * Streams the answer as Server-Sent Events.
     * First event: "sources" (JSON list of retrieved excerpts).
     * Then: "token" events with the answer text.
     * Finally: "done".
     */
    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Object>> chat(@RequestBody ChatRequest request) {
        RagService.RetrievalResult retrieval =
                ragService.retrieve(request.question(), request.documentId());

        ServerSentEvent<Object> sourcesEvent = ServerSentEvent.builder()
                .event("sources")
                .data(retrieval.sources())
                .build();

        Flux<ServerSentEvent<Object>> tokens = ragService
                .streamAnswer(request.question(), retrieval)
                .map(token -> ServerSentEvent.builder()
                        .event("token")
                        .data((Object) token)
                        .build());

        ServerSentEvent<Object> done = ServerSentEvent.builder()
                .event("done")
                .data(List.of())
                .build();

        return Flux.concat(Flux.just(sourcesEvent), tokens, Flux.just(done));
    }
}
