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

    @Test
    void rejectsNulAndControlCharsWith400AcrossJsonAndUploadEndpointsWhileAllowingWhitespace() throws Exception {
        // Valid document with \n, \r, \t must still succeed
        String createdJson = mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Whitespace Friendly Guide",
                                  "sourceName": "guide.md",
                                  "content": "Line one\\r\\n\\tIndented line two with enough words for chunking."
                                }
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String docId = objectMapper.readTree(createdJson).get("id").asText();

        // POST /api/documents with NUL in content, title, sourceName, and BEL control char
        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"content\":\"abc\\u0000def ghi jkl mno pqr stu\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.content").exists());

        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"bad\\u0000title\",\"content\":\"valid content text here\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());

        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"ok\",\"sourceName\":\"src\\u0000.md\",\"content\":\"valid content text here\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.sourceName").exists());

        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"ok\",\"content\":\"bell\\u0007control char\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.content").exists());

        // POST /api/documents/async with NUL in content
        mockMvc.perform(post("/api/documents/async")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"ok\",\"content\":\"async\\u0000payload\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.content").exists());

        // PUT /api/documents/{id} with NUL in title, sourceName, and content
        mockMvc.perform(put("/api/documents/" + docId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"bad\\u0000\",\"content\":\"updated valid content\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());

        mockMvc.perform(put("/api/documents/" + docId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"ok\",\"sourceName\":\"bad\\u0001.md\",\"content\":\"updated valid content\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.sourceName").exists());

        mockMvc.perform(put("/api/documents/" + docId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"ok\",\"content\":\"updated\\u0000content\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.content").exists());

        // POST /api/qa/ask with NUL in question
        mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"what\\u0000 is it\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.question").exists());

        // POST /api/search with NUL in query
        mockMvc.perform(post("/api/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"search\\u0000term\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.query").exists());

        // POST /api/documents/upload with NUL in title param
        MockMultipartFile validFile = new MockMultipartFile(
                "file", "clean.txt", "text/plain",
                "Valid plain text content for upload test.".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/documents/upload").file(validFile).param("title", "bad\u0000title"))
                .andExpect(status().isBadRequest());
    }
}
