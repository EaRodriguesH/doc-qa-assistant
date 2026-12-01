package com.portfolio.docqa;

import com.portfolio.docqa.llm.AnswerGenerator;
import com.portfolio.docqa.llm.OllamaAnswerGenerator;
import com.portfolio.docqa.llm.OllamaUnavailableException;
import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OllamaAnswerGeneratorContractTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private List<TfIdfSimilarityEngine.ScoredChunk> sampleEvidence() {
        return List.of(
                new TfIdfSimilarityEngine.ScoredChunk(
                        UUID.randomUUID(), "Backup Policy", "backup.md", 0, 0.72,
                        "Database snapshots are retained for 30 days in encrypted storage.")
        );
    }

    @Test
    void parsesGroundedResponseAndRefusalFromLocalMockOllamaEndpoint() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String reply = reqBody.contains("ungrounded")
                    ? "{\"message\":{\"role\":\"assistant\",\"content\":\"INSUFFICIENT_EVIDENCE\"}}"
                    : "{\"message\":{\"role\":\"assistant\",\"content\":\"Snapshots are kept for 30 days [1].\"}}";
            byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        OllamaAnswerGenerator generator = new OllamaAnswerGenerator(baseUrl, "llama3.1:8b", 10, false);

        AnswerGenerator.GenerationResult grounded = generator.generate("How long are snapshots kept?", sampleEvidence());
        assertThat(grounded.answered()).isTrue();
        assertThat(grounded.answer()).contains("30 days [1]");
        assertThat(grounded.providerName()).isEqualTo("ollama:llama3.1:8b");
        assertThat(grounded.fallbackUsed()).isFalse();

        AnswerGenerator.GenerationResult refused = generator.generate("ungrounded question", sampleEvidence());
        assertThat(refused.answered()).isFalse();
        assertThat(refused.refusalReason()).isNotBlank();
    }

    @Test
    void treatsNaturalLanguageRefusalWithoutCitationAsRefused() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] bytes = "{\"message\":{\"role\":\"assistant\",\"content\":\"I can't answer that based on the provided excerpts.\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        OllamaAnswerGenerator generator = new OllamaAnswerGenerator(baseUrl, "llama3.1:8b", 10, false);

        AnswerGenerator.GenerationResult res = generator.generate("What is the CEO salary?", sampleEvidence());
        assertThat(res.answered()).isFalse();
        assertThat(res.refusalReason()).isNotBlank();
    }

    @Test
    void throwsOllamaUnavailableExceptionOnHttp500WhenFallbackDisabled() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            byte[] bytes = "{\"error\":\"model not loaded\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        OllamaAnswerGenerator generator = new OllamaAnswerGenerator(baseUrl, "llama3.1:8b", 5, false);

        assertThatThrownBy(() -> generator.generate("How long are snapshots kept?", sampleEvidence()))
                .isInstanceOf(OllamaUnavailableException.class)
                .hasMessageContaining("Ollama request failed");
    }

    @Test
    void throwsOllamaUnavailableExceptionWhenEndpointIsUnreachable() throws Exception {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        OllamaAnswerGenerator generator = new OllamaAnswerGenerator("http://127.0.0.1:" + unusedPort, "llama3.1:8b", 2, false);

        assertThatThrownBy(() -> generator.generate("How long are snapshots kept?", sampleEvidence()))
                .isInstanceOf(OllamaUnavailableException.class);
    }

    @Test
    void fallsBackToExtractiveWhenConfiguredAndOllamaFails() throws Exception {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }
        OllamaAnswerGenerator generator = new OllamaAnswerGenerator("http://127.0.0.1:" + unusedPort, "llama3.1:8b", 2, true);

        AnswerGenerator.GenerationResult result = generator.generate("How long are snapshots kept?", sampleEvidence());
        assertThat(result.answered()).isTrue();
        assertThat(result.fallbackUsed()).isTrue();
        assertThat(result.providerName()).isEqualTo("extractive-fallback");
        assertThat(result.answer()).contains("30 days").contains("[1]");
    }
}
