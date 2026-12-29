package com.eduroom.backend.storage;

import org.springframework.core.io.Resource;
import org.springframework.web.multipart.MultipartFile;

/** Cổng lưu trữ tệp nhị phân dùng chung cho tài liệu, bài nộp, minh chứng, bảng trắng và bản ghi hình. */
public interface StorageService {

    StoredFile store(MultipartFile file, String folder);

    StoredFile storeBytes(byte[] bytes, String fileName, String contentType, String folder);

    Resource loadAsResource(String storageKey);

    boolean exists(String storageKey);

    void delete(String storageKey);
}
