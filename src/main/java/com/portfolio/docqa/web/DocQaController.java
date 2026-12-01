package com.portfolio.docqa.web;

import com.portfolio.docqa.domain.DocumentStatus;
import com.portfolio.docqa.service.DocumentQaService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class DocQaController {

    private static final int MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".txt", ".md", ".markdown", ".csv");

    private final DocumentQaService service;

    public DocQaController(DocumentQaService service) {
        this.service = service;
    }

    @PostMapping("/documents")
    public ResponseEntity<DocQaDtos.DocumentResponse> ingestJson(@Valid @RequestBody DocQaDtos.IngestDocumentRequest request) {
        DocQaDtos.DocumentResponse res = service.ingest(request.title(), request.sourceName(), request.content());
        return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.CREATED)
                .eTag("\"" + res.version() + "\"")
                .body(res);
    }

    @PostMapping("/documents/async")
    public ResponseEntity<DocQaDtos.DocumentResponse> ingestAsync(@Valid @RequestBody DocQaDtos.IngestDocumentRequest request) {
        DocQaDtos.DocumentResponse res = service.ingestAsync(request.title(), request.sourceName(), request.content());
        return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                .eTag("\"" + res.version() + "\"")
                .body(res);
    }

    @PostMapping(value = "/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocQaDtos.DocumentResponse> uploadTextFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "async", defaultValue = "false") boolean async) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file is empty");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Uploaded file exceeds 2 MB limit");
        }

        String safeFileName = validateFileName(file.getOriginalFilename());
        validateContentType(file.getContentType());

        byte[] bytes = file.getBytes();
        String text = decodeStrictUtf8Text(bytes);
        if (NoControlCharsValidator.containsDisallowedControlChars(title)) {
            throw new IllegalArgumentException("title must not contain NUL or control characters (except \\n, \\r, \\t)");
        }
        String effectiveTitle = (title != null && !title.isBlank()) ? title.trim() : safeFileName;

        if (async) {
            DocQaDtos.DocumentResponse res = service.ingestAsync(effectiveTitle, safeFileName, text);
            return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.ACCEPTED)
                    .eTag("\"" + res.version() + "\"")
                    .body(res);
        }
        DocQaDtos.DocumentResponse res = service.ingest(effectiveTitle, safeFileName, text);
        return ResponseEntity.status(res.deduplicated() ? HttpStatus.OK : HttpStatus.CREATED)
                .eTag("\"" + res.version() + "\"")
                .body(res);
    }

    @GetMapping("/documents")
    public Page<DocQaDtos.DocumentResponse> listDocuments(
            @RequestParam(required = false) DocumentStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return service.listDocuments(status, page, size);
    }

    @GetMapping("/documents/{id}")
    public ResponseEntity<DocQaDtos.DocumentDetailResponse> getDocument(@PathVariable UUID id) {
        DocQaDtos.DocumentDetailResponse detail = service.getDocument(id);
        return ResponseEntity.ok()
                .eTag("\"" + detail.document().version() + "\"")
                .body(detail);
    }

    @PutMapping("/documents/{id}")
    public ResponseEntity<DocQaDtos.DocumentResponse> updateDocument(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @Valid @RequestBody DocQaDtos.UpdateDocumentRequest request) {
        Integer expectedVersion = parseIfMatchVersion(ifMatch);
        DocQaDtos.DocumentResponse res = service.updateDocument(
                id, request.title(), request.sourceName(), request.content(), expectedVersion);
        return ResponseEntity.ok()
                .eTag("\"" + res.version() + "\"")
                .body(res);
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

    private String validateFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Uploaded file must have a valid filename");
        }
        String trimmed = rawName.trim();
        if (trimmed.length() > 180 || trimmed.contains("..") || trimmed.contains("/") || trimmed.contains("\\")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid filename: path traversal or separators are not allowed");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid filename: control characters are not allowed");
            }
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        boolean validExt = ALLOWED_EXTENSIONS.stream().anyMatch(lower::endsWith);
        if (!validExt) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Unsupported file extension. Allowed extensions: " + ALLOWED_EXTENSIONS);
        }
        return trimmed;
    }

    private void validateContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return;
        }
        String lower = contentType.toLowerCase(Locale.ROOT);
        boolean allowed = lower.startsWith("text/")
                || lower.startsWith("application/octet-stream")
                || lower.startsWith("application/markdown")
                || lower.startsWith("application/x-markdown");
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Unsupported Content-Type '" + contentType + "'. Expected UTF-8 plain text or Markdown.");
        }
    }

    private String decodeStrictUtf8Text(byte[] bytes) {
        for (byte b : bytes) {
            if (b == 0) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                        "Binary file detected (NUL byte found); only UTF-8 plain text/Markdown files are supported.");
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Uploaded file is not valid UTF-8 text.");
        }
    }

    private Integer parseIfMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String cleaned = ifMatch.trim();
        if (cleaned.startsWith("W/")) {
            cleaned = cleaned.substring(2).trim();
        }
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        try {
            int parsed = Integer.parseInt(cleaned);
            if (parsed < 1) {
                throw new IllegalArgumentException("If-Match version must be a positive integer");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid If-Match header: expected integer version ETag");
        }
    }
}
