package com.eduroom.backend.storage;

import com.eduroom.backend.common.ApiException;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Tiện ích chuẩn hóa khóa lưu trữ, chống leo thư mục (path traversal) và đoán MIME type. */
public final class StorageKeyUtils {

    private static final Map<String, String> EXT_CONTENT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("webm", "video/webm"),
            Map.entry("mp3", "audio/mpeg"),
            Map.entry("wav", "audio/wav"),
            Map.entry("ogg", "audio/ogg"),
            Map.entry("txt", "text/plain;charset=UTF-8"),
            Map.entry("csv", "text/csv;charset=UTF-8"),
            Map.entry("json", "application/json"),
            Map.entry("edb", "application/json"),
            Map.entry("zip", "application/zip"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation")
    );

    /**
     * Phần mở rộng được phép tải lên (chặn file thực thi/script lạ).
     * Lưu ý: không có allowlist nội dung thật/MIME sniffing — đây là lớp chặn theo tên tệp;
     * quét virus thực sự vẫn là hạng mục hạ tầng khi lên prod.
     */
    private static final java.util.Set<String> ALLOWED_UPLOAD_EXTENSIONS = java.util.Set.of(
            "pdf", "png", "jpg", "jpeg", "gif", "webp",
            "mp4", "webm", "mp3", "wav", "ogg",
            "txt", "csv", "json", "edb", "zip",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx");

    private StorageKeyUtils() {
    }

    /** Kiểm tra phần mở rộng của tên tệp tải lên thuộc allowlist, không đạt thì báo 400. */
    public static void validateUploadFileName(String displayFileName) {
        String ext = "";
        if (displayFileName != null) {
            int dot = displayFileName.lastIndexOf('.');
            if (dot >= 0 && dot < displayFileName.length() - 1) {
                ext = displayFileName.substring(dot + 1).toLowerCase(Locale.ROOT);
            }
        }
        if (!ALLOWED_UPLOAD_EXTENSIONS.contains(ext)) {
            throw ApiException.badRequest("FILE_TYPE_NOT_ALLOWED",
                    "Định dạng tệp không được phép tải lên (đuôi '." + ext + "'). "
                            + "Chỉ chấp nhận: pdf, ảnh, video/audio phổ biến, txt/csv/json, zip, tài liệu Office.");
        }
    }

    static String sanitizeFolder(String folder) {
        if (folder == null || folder.isBlank()) {
            return "general";
        }
        String normalized = folder.trim().replace('\\', '/');
        String[] rawSegments = normalized.split("/");
        StringBuilder sb = new StringBuilder();
        for (String seg : rawSegments) {
            String trimmed = seg.trim();
            if (trimmed.isEmpty() || ".".equals(trimmed) || "..".equals(trimmed)) {
                if ("..".equals(trimmed)) {
                    throw ApiException.badRequest("INVALID_STORAGE_FOLDER", "Thư mục lưu trữ không hợp lệ");
                }
                continue;
            }
            String clean = trimmed.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (clean.isEmpty() || ".".equals(clean) || "..".equals(clean)) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('/');
            }
            sb.append(clean);
        }
        return sb.isEmpty() ? "general" : sb.toString();
    }

    static String cleanDisplayFileName(String rawFileName) {
        if (rawFileName == null || rawFileName.isBlank()) {
            return "file.bin";
        }
        String normalized = rawFileName.trim().replace('\\', '/');
        int slashIdx = normalized.lastIndexOf('/');
        String base = slashIdx >= 0 ? normalized.substring(slashIdx + 1) : normalized;
        base = base.replace("\0", "").trim();
        if (base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            return "file.bin";
        }
        return base;
    }

    static String buildStorageKey(String folder, String displayFileName) {
        String cleanFolder = sanitizeFolder(folder);
        String safeName = displayFileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeName.isBlank() || ".".equals(safeName) || "..".equals(safeName)) {
            safeName = "file.bin";
        }
        return cleanFolder + "/" + UUID.randomUUID() + "-" + safeName;
    }

    static String validateAndNormalizeKey(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw ApiException.badRequest("INVALID_STORAGE_KEY", "Khóa tệp không được để trống");
        }
        String key = storageKey.trim().replace('\\', '/');
        if (key.contains("\0") || key.startsWith("/") || key.contains(":")) {
            throw ApiException.badRequest("INVALID_STORAGE_KEY", "Khóa tệp không hợp lệ");
        }
        String[] parts = key.split("/");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                throw ApiException.badRequest("INVALID_STORAGE_KEY", "Khóa tệp chứa đường dẫn không hợp lệ");
            }
            if (!sb.isEmpty()) {
                sb.append('/');
            }
            sb.append(part);
        }
        return sb.toString();
    }

    public static String extractFileNameFromKey(String storageKey) {
        String normalized = validateAndNormalizeKey(storageKey);
        String fileName = Paths.get(normalized).getFileName().toString();
        // Khóa có dạng <uuid>-<filename>: tách phần tên gốc sau UUID 36 ký tự nếu khớp
        if (fileName.length() > 37 && fileName.charAt(36) == '-') {
            String maybeUuid = fileName.substring(0, 36);
            if (maybeUuid.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
                return fileName.substring(37);
            }
        }
        return fileName;
    }

    public static String resolveContentType(String providedContentType, String fileName) {
        if (providedContentType != null && !providedContentType.isBlank()
                && !"application/octet-stream".equalsIgnoreCase(providedContentType.trim())) {
            return providedContentType.trim();
        }
        if (fileName != null) {
            int dot = fileName.lastIndexOf('.');
            if (dot >= 0 && dot < fileName.length() - 1) {
                String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
                String mapped = EXT_CONTENT_TYPES.get(ext);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        return "application/octet-stream";
    }
}
