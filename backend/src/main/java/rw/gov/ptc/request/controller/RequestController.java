package rw.gov.ptc.request.controller;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import rw.gov.ptc.request.dto.AcceptRequest;
import rw.gov.ptc.request.dto.MessageInput;
import rw.gov.ptc.request.dto.RequestInput;
import rw.gov.ptc.request.dto.ReturnRequest;
import rw.gov.ptc.request.dto.ScheduleRequest;
import rw.gov.ptc.request.dto.SubmitRequest;
import rw.gov.ptc.request.entity.PtcRequest;
import rw.gov.ptc.request.entity.RequestDocument;
import rw.gov.ptc.request.entity.RequestMessage;
import rw.gov.ptc.request.entity.RequestMinutes;
import rw.gov.ptc.request.service.RequestService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class RequestController {

    private final RequestService service;

    public RequestController(RequestService service) {
        this.service = service;
    }

    @GetMapping("/requests/mine")
    public List<Map<String, Object>> mine() {
        return service.mine();
    }

    @GetMapping("/requests/inbox")
    public List<Map<String, Object>> inbox(@RequestParam(required = false) String status) {
        return service.inbox(status);
    }

    @GetMapping("/requests/committees")
    public List<Map<String, Object>> committees() {
        return service.committees();
    }

    @GetMapping("/requests/extension-grounds")
    public List<String> grounds() {
        return service.grounds();
    }

    @PostMapping("/requests")
    public PtcRequest create(@RequestBody RequestInput req) {
        return service.create(req);
    }

    @GetMapping("/requests/{id}")
    public Map<String, Object> detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PutMapping("/requests/{id}")
    public PtcRequest update(@PathVariable UUID id, @RequestBody RequestInput req) {
        return service.update(id, req);
    }

    @PostMapping("/requests/{id}/submit")
    public PtcRequest submit(@PathVariable UUID id, @RequestBody SubmitRequest req) {
        return service.submit(id, req.declarationConfirmed());
    }

    @PostMapping("/requests/{id}/withdraw")
    public PtcRequest withdraw(@PathVariable UUID id) {
        return service.withdraw(id);
    }

    @PostMapping(value = "/requests/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public RequestDocument upload(@PathVariable UUID id, @RequestParam("file") MultipartFile file) throws IOException {
        return service.upload(id, file.getOriginalFilename(), file.getContentType(), file.getBytes());
    }

    @DeleteMapping("/requests/{id}/documents/{documentId}")
    public ResponseEntity<Void> deleteDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
        service.deleteDocument(id, documentId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/requests/{id}/documents/{documentId}")
    public ResponseEntity<byte[]> download(@PathVariable UUID id, @PathVariable UUID documentId) {
        RequestDocument d = service.document(id, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(d.fileName, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(d.content);
    }

    /** Officer: the signed minutes of the session that took the decision, before sending it. */
    @PostMapping(value = "/requests/{id}/minutes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public RequestMinutes uploadMinutes(@PathVariable UUID id, @RequestParam("file") MultipartFile file,
                                        @RequestParam(value = "declarationConfirmed", defaultValue = "false") boolean declared)
            throws IOException {
        return service.uploadMinutes(id, file.getOriginalFilename(), file.getContentType(), file.getBytes(), declared);
    }

    /** Officer: the system generates the minutes of recommendation and attaches them. */
    @PostMapping("/requests/{id}/minutes/generate")
    public RequestMinutes generateMinutes(@PathVariable UUID id) {
        return service.generateMinutes(id);
    }

    @DeleteMapping("/requests/{id}/minutes/{minutesId}")
    public ResponseEntity<Void> deleteMinutes(@PathVariable UUID id, @PathVariable UUID minutesId) {
        service.deleteMinutes(id, minutesId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/requests/{id}/minutes/{minutesId}")
    public ResponseEntity<byte[]> downloadMinutes(@PathVariable UUID id, @PathVariable UUID minutesId) {
        return minutesFile(service.minutes(id, minutesId));
    }

    /** The same signed minutes from the file page, for anyone who may read the file. */
    @GetMapping("/files/{fileId}/signed-minutes/{minutesId}")
    public ResponseEntity<byte[]> downloadFileMinutes(@PathVariable UUID fileId, @PathVariable UUID minutesId) {
        return minutesFile(service.minutesForFile(fileId, minutesId));
    }

    private static ResponseEntity<byte[]> minutesFile(RequestMinutes m) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(m.contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(m.fileName, StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(m.content);
    }

    @PostMapping("/requests/{id}/accept")
    public PtcRequest accept(@PathVariable UUID id, @RequestBody AcceptRequest req) {
        return service.accept(id, req);
    }

    @PostMapping("/requests/{id}/schedule")
    public PtcRequest schedule(@PathVariable UUID id, @RequestBody ScheduleRequest req) {
        return service.schedule(id, req);
    }

    @PostMapping("/requests/{id}/return")
    public PtcRequest returnToRequester(@PathVariable UUID id, @RequestBody ReturnRequest req) {
        return service.returnToRequester(id, req.reason());
    }

    @PostMapping("/requests/{id}/messages")
    public RequestMessage send(@PathVariable UUID id, @RequestBody MessageInput req) {
        return service.send(id, req);
    }

    @GetMapping("/files/{fileId}/request")
    public ResponseEntity<Map<String, Object>> forFile(@PathVariable UUID fileId) {
        Map<String, Object> r = service.forFile(fileId);
        return r == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(r);
    }
}
