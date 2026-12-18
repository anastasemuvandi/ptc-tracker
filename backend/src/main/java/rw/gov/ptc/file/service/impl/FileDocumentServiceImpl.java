package rw.gov.ptc.file.service.impl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import rw.gov.ptc.audit.service.AuditService;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Rows;
import rw.gov.ptc.common.Uploads;
import rw.gov.ptc.config.component.ConfigKeys;
import rw.gov.ptc.config.dto.ConfigSnapshot;
import rw.gov.ptc.config.service.ConfigService;
import rw.gov.ptc.file.entity.FileDocument;
import rw.gov.ptc.file.entity.ProcFile;
import rw.gov.ptc.file.repository.FileDocumentRepository;
import rw.gov.ptc.file.service.FileDocumentService;
import rw.gov.ptc.file.service.FileService;
import rw.gov.ptc.request.component.DocumentSignatures;
import rw.gov.ptc.security.Access;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class FileDocumentServiceImpl implements FileDocumentService {

    private final FileDocumentRepository documents;
    private final FileService files;
    private final ConfigService config;
    private final AuditService audit;
    private final Access access;
    private final JdbcTemplate jdbc;

    public FileDocumentServiceImpl(FileDocumentRepository documents, FileService files, ConfigService config,
                                   AuditService audit, Access access, JdbcTemplate jdbc) {
        this.documents = documents;
        this.files = files;
        this.config = config;
        this.audit = audit;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> list(UUID fileId) {
        ProcFile f = files.get(fileId);
        return Rows.camel(jdbc.queryForList("""
                SELECT d.id, d.file_name, d.content_type, d.size_bytes, d.uploaded_at, u.full_name AS uploaded_by_name
                  FROM file_document d LEFT JOIN app_user u ON u.id = d.uploaded_by
                 WHERE d.file_id = ? ORDER BY d.uploaded_at
                """, f.id));
    }

    /** An officer of the file's committee, while the file is open. */
    private ProcFile editable(UUID fileId) {
        ProcFile f = files.get(fileId);
        access.requireActingChair(f.committeeId);
        if (f.closedAt != null) {
            throw ApiException.rule("file.closed", "This file is closed");
        }
        return f;
    }

    @Override
    @Transactional
    public FileDocument upload(UUID fileId, String fileName, String contentType, byte[] content,
                               boolean declarationConfirmed) {
        ProcFile f = editable(fileId);
        if (!declarationConfirmed) {
            throw ApiException.badRequest("file_document.declaration_required",
                    "Confirm that the document holds no bid documents, bidder submissions or prices");
        }
        ConfigSnapshot cfg = config.snapshot();
        int max = cfg.getInt(ConfigKeys.FILE_MAX_DOCUMENTS);
        if (documents.countByFileId(f.id) >= max) {
            throw ApiException.rule("file_document.too_many", "A file takes at most " + max + " documents",
                    Map.of("max", max));
        }
        if (content == null || content.length == 0) {
            throw ApiException.badRequest("request.document_empty", "The document is empty");
        }
        long maxBytes = cfg.get(ConfigKeys.REQUEST_MAX_DOCUMENT_BYTES).asLong();
        if (content.length > maxBytes) {
            throw ApiException.rule("request.document_too_large", "The document is too large",
                    Map.of("maxMb", maxBytes / (1024 * 1024)));
        }
        List<String> types = cfg.getStrings(ConfigKeys.REQUEST_DOCUMENT_TYPES);
        if (contentType == null || !types.contains(contentType) || !DocumentSignatures.matches(contentType, content)) {
            throw ApiException.rule("request.document_type", "Attach PDF, Word, Excel or image documents only");
        }
        FileDocument d = new FileDocument();
        d.fileId = f.id;
        d.fileName = Uploads.safeName(fileName);
        d.contentType = contentType;
        d.sizeBytes = content.length;
        d.sha256 = Uploads.sha256(content);
        d.content = content;
        d.declaredAt = Instant.now();
        d.uploadedBy = access.userId();
        documents.saveAndFlush(d);
        audit.record("UPLOAD_DOCUMENT", "file_document", d.id, null,
                Map.of("fileId", f.id, "fileName", d.fileName, "sizeBytes", d.sizeBytes, "sha256", d.sha256));
        return d;
    }

    @Override
    public FileDocument document(UUID fileId, UUID documentId) {
        ProcFile f = files.get(fileId);
        return documents.findById(documentId).filter(x -> x.fileId.equals(f.id))
                .orElseThrow(() -> ApiException.notFound("Document"));
    }

    @Override
    @Transactional
    public void delete(UUID fileId, UUID documentId) {
        ProcFile f = editable(fileId);
        FileDocument d = documents.findById(documentId).filter(x -> x.fileId.equals(f.id))
                .orElseThrow(() -> ApiException.notFound("Document"));
        documents.delete(d);
        audit.record("DELETE", "file_document", d.id,
                Map.of("fileId", f.id, "fileName", d.fileName, "sha256", d.sha256), null);
    }
}
