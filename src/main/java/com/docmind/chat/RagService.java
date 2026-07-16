package com.docmind.chat;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The RAG "read path":
 *   question -> embed -> similarity search in pgvector -> build grounded
 *   prompt with numbered sources -> stream the model's answer.
 */
@Service
@Slf4j
public class RagService {

    private static final String SYSTEM_PROMPT = """
            You are DocMind, an assistant that answers questions strictly using
            the provided document excerpts.

            Rules:
            - Only use information from the CONTEXT below. If the answer is not
              in the context, say you couldn't find it in the documents.
            - Cite sources inline using [n] notation matching the excerpt numbers.
            - Be concise and accurate.

            CONTEXT:
            %s
            """;

    private final ChatClient chatClient;
    private final VectorStore vectorStore;
    private final int topK;
    private final double similarityThreshold;

    public RagService(ChatClient.Builder chatClientBuilder,
                      VectorStore vectorStore,
                      @Value("${docmind.rag.top-k}") int topK,
                      @Value("${docmind.rag.similarity-threshold}") double similarityThreshold) {
        this.chatClient = chatClientBuilder.build();
        this.vectorStore = vectorStore;
        this.topK = topK;
        this.similarityThreshold = similarityThreshold;
    }

    public record Source(int index, String filename, String snippet) {}
    public record RetrievalResult(List<Document> chunks, List<Source> sources) {}

    /** Retrieve the most relevant chunks, optionally scoped to one document. */
    public RetrievalResult retrieve(String question, UUID documentId) {
        var searchBuilder = SearchRequest.builder()
                .query(question)
                .topK(topK)
                .similarityThreshold(similarityThreshold);

        if (documentId != null) {
            var filter = new FilterExpressionBuilder()
                    .eq("documentId", documentId.toString())
                    .build();
            searchBuilder.filterExpression(filter);
        }

        List<Document> chunks = vectorStore.similaritySearch(searchBuilder.build());
        log.debug("Retrieved {} chunks for question: {}", chunks.size(), question);

        List<Source> sources = java.util.stream.IntStream.range(0, chunks.size())
                .mapToObj(i -> {
                    Document d = chunks.get(i);
                    String text = d.getText() == null ? "" : d.getText();
                    return new Source(
                            i + 1,
                            String.valueOf(d.getMetadata().getOrDefault("filename", "unknown")),
                            text.length() > 200 ? text.substring(0, 200) + "…" : text);
                })
                .toList();

        return new RetrievalResult(chunks, sources);
    }

    /** Stream a grounded answer token-by-token. */
    public Flux<String> streamAnswer(String question, RetrievalResult retrieval) {
        if (retrieval.chunks().isEmpty()) {
            return Flux.just("I couldn't find anything relevant in your documents. " +
                    "Try uploading a document first or rephrasing your question.");
        }

        String context = buildContext(retrieval.chunks());

        return chatClient.prompt()
                .system(SYSTEM_PROMPT.formatted(context))
                .user(question)
                .stream()
                .content();
    }

    private String buildContext(List<Document> chunks) {
        return java.util.stream.IntStream.range(0, chunks.size())
                .mapToObj(i -> "[%d] (from %s)\n%s".formatted(
                        i + 1,
                        chunks.get(i).getMetadata().getOrDefault("filename", "unknown"),
                        chunks.get(i).getText()))
                .collect(Collectors.joining("\n\n---\n\n"));
    }
}
