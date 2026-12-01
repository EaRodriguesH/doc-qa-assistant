package com.portfolio.docqa.web;

import com.portfolio.docqa.service.DocumentQaService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
    @ResponseStatus(HttpStatus.CREATED)
    public DocQaDtos.DocumentResponse ingestJson(@Valid @RequestBody DocQaDtos.IngestDocumentRequest request) {
        return service.ingest(request.title(), request.sourceName(), request.content());
    }

    @PostMapping(value = "/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocQaDtos.DocumentResponse uploadTextFile(@RequestParam("file") MultipartFile file,
                                                     @RequestParam(value = "title", required = false) String title) throws IOException {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file is empty");
        }
        String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "uploaded.txt";
        String effectiveTitle = (title != null && !title.isBlank()) ? title : fileName;
        String text = new String(file.getBytes(), StandardCharsets.UTF_8);
        return service.ingest(effectiveTitle, fileName, text);
    }

    @GetMapping("/documents")
    public List<DocQaDtos.DocumentResponse> listDocuments() {
        return service.listDocuments();
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(@PathVariable UUID id) {
        service.deleteDocument(id);
    }

    @PostMapping("/search")
    public List<DocQaDtos.CitationResponse> search(@Valid @RequestBody DocQaDtos.SearchRequest request) {
        return service.search(request.query(), request.topK(), request.minScore());
    }

    @PostMapping("/qa/ask")
    public DocQaDtos.AskResponse ask(@Valid @RequestBody DocQaDtos.AskRequest request) {
        return service.ask(request.question(), request.topK(), request.minScore());
    }
}
