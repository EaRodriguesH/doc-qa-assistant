package com.portfolio.docqa.web;

import com.portfolio.docqa.domain.DocumentStatus;
import com.portfolio.docqa.service.DocumentQaService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class DocQaController {

    private final DocumentQaService service;

    public DocQaController(DocumentQaService service) {
        this.service = service;
    }

    @PostMapping("/documents")
    public ResponseEntity<DocQaDtos.DocumentResponse> ingestJson(@Valid @RequestBody DocQaDtos.IngestDocumentRequest request) {
        DocQaDtos.DocumentResponse res = service.ingest(request.title(), request.sourceName(), request.content());
        return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.CREATED).body(res);
    }

    @PostMapping("/documents/async")
    public ResponseEntity<DocQaDtos.DocumentResponse> ingestAsync(@Valid @RequestBody DocQaDtos.IngestDocumentRequest request) {
        DocQaDtos.DocumentResponse res = service.ingestAsync(request.title(), request.sourceName(), request.content());
        return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.ACCEPTED).body(res);
    }

    @PostMapping(value = "/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocQaDtos.DocumentResponse> uploadTextFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "async", defaultValue = "false") boolean async) throws IOException {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file is empty");
        }
        String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "uploaded.txt";
        String effectiveTitle = (title != null && !title.isBlank()) ? title : fileName;
        String text = new String(file.getBytes(), StandardCharsets.UTF_8);
        if (async) {
            DocQaDtos.DocumentResponse res = service.ingestAsync(effectiveTitle, fileName, text);
            return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.ACCEPTED).body(res);
        }
        DocQaDtos.DocumentResponse res = service.ingest(effectiveTitle, fileName, text);
        return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.CREATED).body(res);
    }

    @GetMapping("/documents")
    public Page<DocQaDtos.DocumentResponse> listDocuments(
            @RequestParam(required = false) DocumentStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.listDocuments(status, page, size);
    }

    @GetMapping("/documents/{id}")
    public DocQaDtos.DocumentDetailResponse getDocument(@PathVariable UUID id) {
        return service.getDocument(id);
    }

    @PutMapping("/documents/{id}")
    public DocQaDtos.DocumentResponse updateDocument(@PathVariable UUID id,
                                                     @Valid @RequestBody DocQaDtos.UpdateDocumentRequest request) {
        return service.updateDocument(id, request.title(), request.sourceName(), request.content());
    }

    @PostMapping("/documents/{id}/reindex")
    public DocQaDtos.DocumentResponse reindexDocument(@PathVariable UUID id) {
        return service.reindexDocument(id);
    }

    @PostMapping("/documents/reindex-all")
    public DocQaDtos.ReindexSummaryResponse reindexAll() {
        return service.reindexAll();
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(@PathVariable UUID id) {
        service.deleteDocument(id);
    }

    @PostMapping("/search")
    public List<DocQaDtos.CitationResponse> search(@Valid @RequestBody DocQaDtos.SearchRequest request) {
        return service.search(request.query(), request.topK(), request.minScore(), request.strategy());
    }

    @PostMapping("/qa/ask")
    public DocQaDtos.AskResponse ask(@Valid @RequestBody DocQaDtos.AskRequest request) {
        return service.ask(request.question(), request.topK(), request.minScore(), request.strategy());
    }

    @GetMapping("/qa/history")
    public Page<DocQaDtos.QaHistoryResponse> listHistory(
            @RequestParam(required = false) Boolean answered,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.listHistory(answered, page, size);
    }

    @GetMapping("/qa/history/{id}")
    public DocQaDtos.QaHistoryResponse getHistoryEntry(@PathVariable UUID id) {
        return service.getHistoryEntry(id);
    }
}
