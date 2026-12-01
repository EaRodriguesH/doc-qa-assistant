package com.portfolio.docqa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.docqa.domain.DocumentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:docqa_lifecycle_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "app.llm.provider=extractive"
})
class DocumentLifecycleAndAsyncIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void supportsFullLifecycleDeduplicationUpdateConflictReindexAndDelete() throws Exception {
        String payload = """
                {
                  "title": "On-Call Escalation Policy",
                  "sourceName": "oncall.md",
                  "content": "Primary on-call engineers acknowledge alerts within 10 minutes. Secondary escalation triggers after 15 minutes."
                }
                """;

        // 1. Create
        String first = mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.deduplicated").value(false))
                .andReturn().getResponse().getContentAsString();
        String docId = objectMapper.readTree(first).get("id").asText();

        // 2. Deduplicate identical document
        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(docId))
                .andExpect(jsonPath("$.deduplicated").value(true));

        // 3. Detail includes chunks
        mockMvc.perform(get("/api/documents/" + docId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document.id").value(docId))
                .andExpect(jsonPath("$.chunks[0].chunkIndex").value(0));

        // 4. Update content increments version and refreshes chunks
        mockMvc.perform(put("/api/documents/" + docId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "On-Call Escalation Policy v2",
                                  "sourceName": "oncall-v2.md",
                                  "content": "Primary on-call engineers acknowledge critical alerts within 5 minutes. Secondary escalation triggers after 10 minutes."
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.status").value("READY"));

        // 5. Another document cannot be updated to collide with docId's hash -> 409
        String other = mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Other Guide","sourceName":"other.md","content":"Unique standalone content for conflict check."}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String otherId = objectMapper.readTree(other).get("id").asText();

        mockMvc.perform(put("/api/documents/" + otherId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "On-Call Escalation Policy v2",
                                  "sourceName": "oncall-v2.md",
                                  "content": "Primary on-call engineers acknowledge critical alerts within 5 minutes. Secondary escalation triggers after 10 minutes."
                                }
                                """))
                .andExpect(status().isConflict());

        // 6. Reindex single and all
        mockMvc.perform(post("/api/documents/" + docId + "/reindex"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        mockMvc.perform(post("/api/documents/reindex-all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reindexedDocuments").value(org.hamcrest.Matchers.greaterThanOrEqualTo(2)));

        // 7. Delete
        mockMvc.perform(delete("/api/documents/" + otherId))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/documents/" + otherId))
                .andExpect(status().isNotFound());
    }

    @Test
    void asyncIngestionTransitionsFromPendingToReadyAndBecomesSearchable() throws Exception {
        String uniqueToken = "Zirconium-" + UUID.randomUUID().toString().substring(0, 8);
        String body = """
                {
                  "title": "Async Ingestion Spec %s",
                  "sourceName": "async.md",
                  "content": "The %s storage cluster replicates data across three availability zones with synchronous quorum writes."
                }
                """.formatted(uniqueToken, uniqueToken);

        String accepted = mockMvc.perform(post("/api/documents/async")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        String docId = objectMapper.readTree(accepted).get("id").asText();

        DocumentStatus finalStatus = DocumentStatus.PENDING;
        Instant deadline = Instant.now().plusSeconds(10);
        while (Instant.now().isBefore(deadline)) {
            String detailJson = mockMvc.perform(get("/api/documents/" + docId))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            finalStatus = DocumentStatus.valueOf(objectMapper.readTree(detailJson).get("document").get("status").asText());
            if (finalStatus == DocumentStatus.READY || finalStatus == DocumentStatus.FAILED) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(finalStatus).isEqualTo(DocumentStatus.READY);

        mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"How does the " + uniqueToken + " storage cluster replicate data?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(true))
                .andExpect(jsonPath("$.citations[0].documentId").value(docId));
    }

    @Test
    void persistsQaHistoryWithCitationsAndSupportsFiltering() throws Exception {
        mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Badge Replacement Rules",
                                  "sourceName": "badges.md",
                                  "content": "Lost office badges must be reported to physical security within 2 hours for immediate deactivation."
                                }
                                """))
                .andExpect(status().isCreated());

        String askOk = mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"How soon must a lost office badge be reported to physical security?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(true))
                .andExpect(jsonPath("$.historyId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String okHistoryId = objectMapper.readTree(askOk).get("historyId").asText();

        String askRefused = mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"What is the orbital velocity of Neptune?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(false))
                .andReturn().getResponse().getContentAsString();
        String refusedHistoryId = objectMapper.readTree(askRefused).get("historyId").asText();

        // Fetch single history entry with persisted citations
        mockMvc.perform(get("/api/qa/history/" + okHistoryId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answered").value(true))
                .andExpect(jsonPath("$.citations[0].documentTitle").value("Badge Replacement Rules"));

        // Filter history by answered=false
        String refusedList = mockMvc.perform(get("/api/qa/history?answered=false&page=0&size=20"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode content = objectMapper.readTree(refusedList).get("content");
        assertThat(content.toString()).contains(refusedHistoryId);
    }

    @Test
    void rejectsInvalidStrategyAndPaginationBounds() throws Exception {
        mockMvc.perform(post("/api/qa/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Test?\",\"strategy\":\"nonexistent\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Request"));

        mockMvc.perform(get("/api/documents?page=-1&size=20"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void enforcesOptimisticLockingViaIfMatchAndHandlesConcurrentUpdatesCleanly() throws Exception {
        String created = mockMvc.perform(post("/api/documents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Optimistic Doc","sourceName":"opt.md","content":"Initial version one content for optimistic lock test."}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("ETag", "\"1\""))
                .andReturn().getResponse().getContentAsString();
        String docId = objectMapper.readTree(created).get("id").asText();

        // Stale If-Match -> 409 Conflict
        mockMvc.perform(put("/api/documents/" + docId)
                        .header("If-Match", "\"99\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Optimistic Doc","sourceName":"opt.md","content":"Stale write attempt."}
                                """))
                .andExpect(status().isConflict());

        // Matching If-Match -> 200 OK and ETag increments to "2"
        mockMvc.perform(put("/api/documents/" + docId)
                        .header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Optimistic Doc","sourceName":"opt.md","content":"Updated version two content."}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.version").value(2));

        // Concurrent PUTs with same If-Match "2" -> exactly one 200 and the rest 409 (0x500)
        int threads = 4;
        var pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        try {
            java.util.List<java.util.concurrent.Callable<Integer>> tasks = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                tasks.add(() -> mockMvc.perform(put("/api/documents/" + docId)
                                .header("If-Match", "\"2\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"title\":\"Optimistic Doc\",\"sourceName\":\"opt.md\",\"content\":\"Concurrent update " + idx + " payload.\"}"))
                        .andReturn().getResponse().getStatus());
            }
            var futures = pool.invokeAll(tasks);
            java.util.List<Integer> codes = new java.util.ArrayList<>();
            for (var f : futures) {
                codes.add(f.get());
            }
            assertThat(codes).allSatisfy(c -> assertThat(c).isIn(200, 409));
            assertThat(codes.stream().filter(c -> c == 200).count()).isEqualTo(1);
            assertThat(codes.stream().filter(c -> c == 409).count()).isEqualTo(threads - 1);
        } finally {
            pool.shutdownNow();
        }
    }
}
