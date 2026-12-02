package rw.gov.ptc.file.service;

import rw.gov.ptc.file.entity.FileDocument;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Review documents of a file. Committee officers upload them, declaring that
 * they hold no bid documents, bidder submissions or prices; anyone who can
 * read the file can download them.
 */
public interface FileDocumentService {

    /** Metadata only, oldest first. */
    List<Map<String, Object>> list(UUID fileId);

    FileDocument upload(UUID fileId, String fileName, String contentType, byte[] content, boolean declarationConfirmed);

    FileDocument document(UUID fileId, UUID documentId);

    void delete(UUID fileId, UUID documentId);
}
