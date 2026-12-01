package com.portfolio.docqa.llm;

import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "ollama")
public class OllamaAnswerGenerator implements AnswerGenerator {

    private static final String REFUSAL_TOKEN = "INSUFFICIENT_EVIDENCE";

    private final RestClient restClient;
    private final String model;

    public OllamaAnswerGenerator(@Value("${app.llm.ollama.base-url:http://127.0.0.1:11434}") String baseUrl,
                                 @Value("${app.llm.ollama.model:llama3.1:8b}") String model,
                                 @Value("${app.llm.ollama.timeout-seconds:30}") int timeoutSeconds) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
        this.model = model;
    }

    @Override
    public GenerationResult generate(String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence) {
        if (evidence == null || evidence.isEmpty()) {
            return new GenerationResult(false, null, "No supporting passages found.", "ollama:" + model);
        }

        StringBuilder context = new StringBuilder();
        for (int i = 0; i < evidence.size(); i++) {
            TfIdfSimilarityEngine.ScoredChunk c = evidence.get(i);
            context.append("[").append(i + 1).append("] (")
                    .append(c.documentTitle()).append(" #").append(c.chunkIndex()).append("): ")
                    .append(c.content()).append("\n");
        }

        String systemPrompt = """
                You are a grounded document Q&A assistant.
                Answer ONLY using the numbered excerpts below and cite sources inline like [1] or [2].
                If the excerpts do not contain enough information to answer, reply strictly with: INSUFFICIENT_EVIDENCE
                Do not invent facts, numbers, or policies.
                """;
        String userPrompt = "Excerpts:\n" + context + "\nQuestion: " + question;

        Map<String, Object> body = Map.of(
                "model", model,
                "stream", false,
                "options", Map.of("temperature", 0.0),
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)
                )
        );

        OllamaChatResponse response = restClient.post()
                .uri("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(OllamaChatResponse.class);

        String content = (response != null && response.message() != null && response.message().content() != null)
                ? response.message().content().trim()
                : "";

        if (content.isEmpty() || content.toUpperCase().contains(REFUSAL_TOKEN)) {
            return new GenerationResult(
                    false,
                    null,
                    "Local model determined the retrieved passages do not answer the question.",
                    "ollama:" + model
            );
        }
        return new GenerationResult(true, content, null, "ollama:" + model);
    }

    public record OllamaChatResponse(OllamaMessage message) {
    }

    public record OllamaMessage(String role, String content) {
    }
}
