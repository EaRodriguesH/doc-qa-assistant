package com.portfolio.docqa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.docqa.llm.AnswerGenerator;
import com.portfolio.docqa.retrieval.TfIdfSimilarityEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:docqa_api_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "app.llm.provider=extractive"
})
class DocQaApiIntegrationTest {

    @TestConfiguration
    static class FakeLlmConfig {
        @Bean
        @Primary
        AnswerGenerator fakeDeterministicGenerator() {
            return (String question, List<TfIdfSimilarityEngine.ScoredChunk> evidence) -> {
                if (evidence.isEmpty()) {
                    return new AnswerGenerator.GenerationResult(false, null, "No evidence", "fake-deterministic");
                }
                return new AnswerGenerator.GenerationResult(
                        true,
                        "Based on indexed sources: " + evidence.get(0).content() + " [1]",
                        null,
                        "fake-deterministic"
                );
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void ingestsDocumentsAnswersWithCitationsRefusesUngroundedAndDeletesCleanly() throws Exception {
        String docJson = mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Travel Expense Policy",
                                  "sourceName": "travel-policy.md",
                                  "content": "Employees may claim up to 75 USD per day for meals during domestic business travel. Receipts must be submitted within 14 calendar days."
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.chunkCount").value(1))
                .andReturn().getResponse().getContentAsString();
        String docId = objectMapper.readTree(docJson).get("id").asText();

        // Multipart file upload
        MockMultipartFile file = new MockMultipartFile(
                "file", "mfa-guide.txt", "text/plain",
                "All engineers must enable hardware security keys or TOTP authenticator apps for MFA before accessing production.".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/documents/upload").file(file).param("title", "MFA Security Guide"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("MFA Security Guide"));

        // Grounded question returns answer + citation + fake-deterministic provider
        mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"What is the daily meal allowance for business travel?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(true))
                .andExpect(jsonPath("$.provider").value("fake-deterministic"))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("[1]")))
                .andExpect(jsonPath("$.citations[0].documentTitle").value("Travel Expense Policy"));

        // Ungrounded question is refused by retrieval gate without hallucinating
        mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"How many moons orbit Jupiter?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(false))
                .andExpect(jsonPath("$.answer").doesNotExist())
                .andExpect(jsonPath("$.refusalReason").isNotEmpty())
                .andExpect(jsonPath("$.citations").isEmpty());

        // Deleting document removes it from future answers
        mockMvc.perform(delete("/api/documents/" + docId))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"What is the daily meal allowance for business travel?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(false));
    }

    @Test
    void rejectsBinaryUploadsPathTraversalAndUnsupportedExtensionsWithout500() throws Exception {
        // Binary bytes (PNG header + NUL + invalid UTF-8)
        MockMultipartFile binaryFile = new MockMultipartFile(
                "file", "image.txt", "application/octet-stream",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x00, (byte) 0xFF, (byte) 0xFE});
        mockMvc.perform(multipart("/api/documents/upload").file(binaryFile))
                .andExpect(status().isUnsupportedMediaType());

        // Invalid UTF-8 without NUL byte
        MockMultipartFile badUtf8 = new MockMultipartFile(
                "file", "corrupt.md", "text/plain",
                new byte[]{(byte) 0xC3, (byte) 0x28, (byte) 0xA0, (byte) 0xA1});
        mockMvc.perform(multipart("/api/documents/upload").file(badUtf8))
                .andExpect(status().isUnsupportedMediaType());

        // Path traversal filename
        MockMultipartFile traversal = new MockMultipartFile(
                "file", "../../evil.sh", "text/plain",
                "echo pwned".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/documents/upload").file(traversal))
                .andExpect(status().isBadRequest());

        // Unsupported file extension
        MockMultipartFile badExt = new MockMultipartFile(
                "file", "payload.sh", "text/plain",
                "echo hi".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/documents/upload").file(badExt))
                .andExpect(status().isUnsupportedMediaType());
    }
}
