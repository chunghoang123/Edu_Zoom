package com.eduroom.backend.storage;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UploadedFileRepository extends JpaRepository<UploadedFile, Long> {

    Optional<UploadedFile> findByStorageKeyAndDeletedAtIsNull(String storageKey);
}
