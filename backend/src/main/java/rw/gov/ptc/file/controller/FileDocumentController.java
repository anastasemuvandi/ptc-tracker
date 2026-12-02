package rw.gov.ptc.file.controller;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import rw.gov.ptc.file.entity.FileDocument;
import rw.gov.ptc.file.service.FileDocumentService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/files/{id}/documents")
public class FileDocumentController {

    private final FileDocumentService documents;

    public FileDocumentController(FileDocumentService documents) {
        this.documents = documents;
    }

    @GetMapping
    public List<Map<String, Object>> list(@PathVariable UUID id) {
        return documents.list(id);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FileDocument upload(@PathVariable UUID id, @RequestParam("file") MultipartFile file,
                               @RequestParam(value = "declarationConfirmed", defaultValue = "false") boolean declared)
            throws IOException {
        return documents.upload(id, file.getOriginalFilename(), file.getContentType(), file.getBytes(), declared);
    }

    @GetMapping("/{documentId}")
    public ResponseEntity<byte[]> download(@PathVariable UUID id, @PathVariable UUID documentId) {
        FileDocument d = documents.document(id, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(d.fileName, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(d.content);
    }

    @DeleteMapping("/{documentId}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, @PathVariable UUID documentId) {
        documents.delete(id, documentId);
        return ResponseEntity.noContent().build();
    }
}
