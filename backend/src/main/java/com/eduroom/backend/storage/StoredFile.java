package com.eduroom.backend.storage;

/** Kết quả lưu tệp nhị phân vào kho lưu trữ (Local Disk hoặc S3-compatible). */
public record StoredFile(
        String storageKey,
        String fileName,
        String contentType,
        long sizeBytes
) {
}
