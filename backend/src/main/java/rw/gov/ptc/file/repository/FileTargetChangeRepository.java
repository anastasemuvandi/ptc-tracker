package rw.gov.ptc.file.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import rw.gov.ptc.file.entity.FileTargetChange;

import java.util.UUID;

public interface FileTargetChangeRepository extends JpaRepository<FileTargetChange, UUID> {
}
