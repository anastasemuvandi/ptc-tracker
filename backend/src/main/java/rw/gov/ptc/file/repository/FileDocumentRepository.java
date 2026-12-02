package rw.gov.ptc.file.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.file.entity.FileDocument;

import java.util.UUID;

public interface FileDocumentRepository extends JpaRepository<FileDocument, UUID> {

    long countByFileId(UUID fileId);
}
