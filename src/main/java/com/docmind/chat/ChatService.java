package com.docmind.chat;

import lombok.RequiredArgsConstructor;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

/**
 * Orchestrates a single chat turn over the RAG engine and shapes it into the
 * Server-Sent Events stream the frontend consumes:
 *   1. one "sources" event (the retrieved excerpts),
 *   2. a run of "token" events (the streamed answer),
 *   3. a terminal "done" event.
 *
 * {@link RagService} stays focused on retrieval + generation; the SSE
 * envelope and event ordering are this service's responsibility.
 */
@Service
@RequiredArgsConstructor
public class ChatService {

    private final RagService ragService;

    public Flux<ServerSentEvent<Object>> streamChat(String question, UUID documentId) {
        RagService.RetrievalResult retrieval = ragService.retrieve(question, documentId);

        ServerSentEvent<Object> sourcesEvent = ServerSentEvent.builder()
                .event("sources")
                .data(retrieval.sources())
                .build();

        Flux<ServerSentEvent<Object>> tokens = ragService
                .streamAnswer(question, retrieval)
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
