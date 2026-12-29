package com.eduroom.backend.storage;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.config.BackendProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Lưu trữ tệp nhị phân trên đĩa cục bộ (mặc định khi {@code eduroom.storage.provider=local}).
 * Chặn tuyệt đối path traversal bằng chuẩn hóa đường dẫn tuyệt đối.
 */
@Service
@Primary
@ConditionalOnProperty(prefix = "eduroom.storage", name = "provider", havingValue = "local", matchIfMissing = true)
public class LocalDiskStorageService implements StorageService {

    private final Path rootDir;

    public LocalDiskStorageService(BackendProperties properties) {
        String configuredDir = properties.getStorage().getLocalDir();
        if (configuredDir == null || configuredDir.isBlank()) {
            configuredDir = "./data/uploads";
        }
        this.rootDir = Paths.get(configuredDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.rootDir);
        } catch (IOException e) {
            throw new IllegalStateException("Không tạo được thư mục lưu trữ cục bộ: " + this.rootDir, e);
        }
    }

    @Override
    public StoredFile store(MultipartFile file, String folder) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("EMPTY_FILE", "Tệp tải lên không được rỗng");
        }
        String displayName = StorageKeyUtils.cleanDisplayFileName(file.getOriginalFilename());
        StorageKeyUtils.validateUploadFileName(displayName);
        String contentType = StorageKeyUtils.resolveContentType(file.getContentType(), displayName);
        String storageKey = StorageKeyUtils.buildStorageKey(folder, displayName);
        Path target = resolveSafePath(storageKey);
        try {
            Files.createDirectories(target.getParent());
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
            long size = Files.size(target);
            return new StoredFile(storageKey, displayName, contentType, size);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_WRITE_FAILED",
                    "Không lưu được tệp lên ổ đĩa");
        }
    }

    @Override
    public StoredFile storeBytes(byte[] bytes, String fileName, String contentType, String folder) {
        if (bytes == null) {
            throw ApiException.badRequest("EMPTY_FILE", "Dữ liệu tệp không được null");
        }
        String displayName = StorageKeyUtils.cleanDisplayFileName(fileName);
        StorageKeyUtils.validateUploadFileName(displayName);
        String resolvedContentType = StorageKeyUtils.resolveContentType(contentType, displayName);
        String storageKey = StorageKeyUtils.buildStorageKey(folder, displayName);
        Path target = resolveSafePath(storageKey);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
            return new StoredFile(storageKey, displayName, resolvedContentType, bytes.length);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_WRITE_FAILED",
                    "Không lưu được tệp lên ổ đĩa");
        }
    }

    @Override
    public Resource loadAsResource(String storageKey) {
        Path target = resolveSafePath(storageKey);
        if (!Files.exists(target) || !Files.isRegularFile(target)) {
            throw ApiException.notFound("File", storageKey);
        }
        return new FileSystemResource(target);
    }

    @Override
    public boolean exists(String storageKey) {
        Path target = resolveSafePath(storageKey);
        return Files.exists(target) && Files.isRegularFile(target);
    }

    @Override
    public void delete(String storageKey) {
        Path target = resolveSafePath(storageKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_DELETE_FAILED",
                    "Không xóa được tệp khỏi ổ đĩa");
        }
    }

    private Path resolveSafePath(String storageKey) {
        String normalizedKey = StorageKeyUtils.validateAndNormalizeKey(storageKey);
        Path resolved = rootDir.resolve(normalizedKey).normalize();
        if (!resolved.startsWith(rootDir)) {
            throw ApiException.badRequest("INVALID_STORAGE_KEY", "Đường dẫn tệp vượt ngoài thư mục cho phép");
        }
        return resolved;
    }
}
