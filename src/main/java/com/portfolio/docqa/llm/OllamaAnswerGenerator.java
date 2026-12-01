package com.portfolio.docqa.llm;

import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "ollama")
public class OllamaAnswerGenerator implements AnswerGenerator {

    private static final Logger log = LoggerFactory.getLogger(OllamaAnswerGenerator.class);
    private static final String REFUSAL_TOKEN = "INSUFFICIENT_EVIDENCE";

    private final RestClient restClient;
    private final String model;
    private final boolean fallbackToExtractive;
    private final ExtractiveAnswerGenerator extractiveFallback;

    public OllamaAnswerGenerator(@Value("${app.llm.ollama.base-url:http://127.0.0.1:11434}") String baseUrl,
                                 @Value("${app.llm.ollama.model:llama3.1:8b}") String model,
                                 @Value("${app.llm.ollama.timeout-seconds:30}") int timeoutSeconds,
                                 @Value("${app.llm.ollama.fallback-to-extractive:false}") boolean fallbackToExtractive) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(Math.min(5, Math.max(1, timeoutSeconds))));
        factory.setReadTimeout(Duration.ofSeconds(Math.max(1, timeoutSeconds)));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
        this.model = model;
        this.fallbackToExtractive = fallbackToExtractive;
        this.extractiveFallback = new ExtractiveAnswerGenerator();
    }

    @Override
    public GenerationResult generate(String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence) {
        if (evidence == null || evidence.isEmpty()) {
            return new GenerationResult(false, null, "No supporting passages found.", "ollama:" + model, false);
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

        OllamaChatResponse response;
        try {
            response = restClient.post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(OllamaChatResponse.class);
        } catch (RestClientException ex) {
            return handleOllamaFailure("Ollama request failed for model " + model + ": " + ex.getMessage(), ex, question, evidence);
        }

        if (response == null || response.message() == null || response.message().content() == null) {
            return handleOllamaFailure("Ollama returned an empty or malformed response for model " + model, null, question, evidence);
        }

        String content = response.message().content().trim();
        if (content.isEmpty() || isRefusalResponse(content)) {
            return new GenerationResult(
                    false,
                    null,
                    "Local model determined the retrieved passages do not answer the question.",
                    "ollama:" + model,
                    false
            );
        }
        return new GenerationResult(true, content, null, "ollama:" + model, false);
    }

    private boolean isRefusalResponse(String content) {
        String upper = content.toUpperCase();
        if (upper.contains(REFUSAL_TOKEN)) {
            return true;
        }
        // If the model did not cite any excerpt ([1], [2], ...) and replied with a refusal phrase, treat as refusal
        boolean hasCitation = content.matches("(?s).*\\[\\d+\\].*");
        if (hasCitation) {
            return false;
        }
        String lower = content.toLowerCase();
        return lower.contains("i can't answer")
                || lower.contains("i cannot answer")
                || lower.contains("not enough information")
                || lower.contains("insufficient information")
                || lower.contains("no information provided")
                || lower.contains("cannot be answered from the provided");
    }

    private GenerationResult handleOllamaFailure(String message, Throwable cause,
                                                 String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence) {
        if (fallbackToExtractive) {
            log.warn("{} — falling back to extractive generator", message);
            GenerationResult fb = extractiveFallback.generate(question, evidence);
            return new GenerationResult(fb.answered(), fb.answer(), fb.refusalReason(), "extractive-fallback", true);
        }
        throw new OllamaUnavailableException(message, cause);
    }

    public record OllamaChatResponse(OllamaMessage message) {
    }

    public record OllamaMessage(String role, String content) {
    }
}
