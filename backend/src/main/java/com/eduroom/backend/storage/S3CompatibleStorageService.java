package com.eduroom.backend.storage;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.config.BackendProperties;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Bộ lưu trữ S3-compatible (AWS S3, Cloudflare R2, MinIO, Viettel/FPT Cloud)
 * ký chuẩn AWS Signature Version 4 trực tiếp bằng Java 21 {@link HttpClient}.
 */
@Service
@ConditionalOnProperty(prefix = "eduroom.storage", name = "provider", havingValue = "s3")
public class S3CompatibleStorageService implements StorageService {

    private static final DateTimeFormatter AMZ_DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final BackendProperties properties;
    private final HttpClient httpClient;

    public S3CompatibleStorageService(BackendProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public StoredFile store(MultipartFile file, String folder) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("EMPTY_FILE", "Tệp tải lên không được rỗng");
        }
        try {
            return storeBytes(file.getBytes(), file.getOriginalFilename(), file.getContentType(), folder);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_READ_FAILED",
                    "Không đọc được nội dung tệp tải lên");
        }
    }

    @Override
    public StoredFile storeBytes(byte[] bytes, String fileName, String contentType, String folder) {
        if (bytes == null) {
            throw ApiException.badRequest("EMPTY_FILE", "Dữ liệu tệp không được null");
        }
        S3Config cfg = requireValidConfig();
        String displayName = StorageKeyUtils.cleanDisplayFileName(fileName);
        StorageKeyUtils.validateUploadFileName(displayName);
        String resolvedContentType = StorageKeyUtils.resolveContentType(contentType, displayName);
        String storageKey = StorageKeyUtils.buildStorageKey(folder, displayName);

        HttpRequest request = buildSignedRequest(cfg, "PUT", storageKey, bytes, resolvedContentType, Instant.now());
        HttpResponse<byte[]> response = send(request);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "S3_UPLOAD_FAILED",
                    "Tải tệp lên S3 thất bại (HTTP " + response.statusCode() + ")");
        }
        return new StoredFile(storageKey, displayName, resolvedContentType, bytes.length);
    }

    @Override
    public Resource loadAsResource(String storageKey) {
        S3Config cfg = requireValidConfig();
        String normalizedKey = StorageKeyUtils.validateAndNormalizeKey(storageKey);
        HttpRequest request = buildSignedRequest(cfg, "GET", normalizedKey, new byte[0], null, Instant.now());
        HttpResponse<byte[]> response = send(request);
        if (response.statusCode() == 404) {
            throw ApiException.notFound("File", normalizedKey);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "S3_DOWNLOAD_FAILED",
                    "Tải tệp từ S3 thất bại (HTTP " + response.statusCode() + ")");
        }
        String fileName = StorageKeyUtils.extractFileNameFromKey(normalizedKey);
        return new ByteArrayResource(response.body()) {
            @Override
            public String getFilename() {
                return fileName;
            }
        };
    }

    @Override
    public boolean exists(String storageKey) {
        S3Config cfg = requireValidConfig();
        String normalizedKey = StorageKeyUtils.validateAndNormalizeKey(storageKey);
        HttpRequest request = buildSignedRequest(cfg, "HEAD", normalizedKey, new byte[0], null, Instant.now());
        HttpResponse<byte[]> response = send(request);
        return response.statusCode() >= 200 && response.statusCode() < 300;
    }

    @Override
    public void delete(String storageKey) {
        S3Config cfg = requireValidConfig();
        String normalizedKey = StorageKeyUtils.validateAndNormalizeKey(storageKey);
        HttpRequest request = buildSignedRequest(cfg, "DELETE", normalizedKey, new byte[0], null, Instant.now());
        HttpResponse<byte[]> response = send(request);
        if (response.statusCode() != 404 && (response.statusCode() < 200 || response.statusCode() >= 300)) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "S3_DELETE_FAILED",
                    "Xóa tệp trên S3 thất bại (HTTP " + response.statusCode() + ")");
        }
    }

    HttpRequest buildSignedRequest(String method, String storageKey, byte[] payload,
                                   String contentType, Instant now) {
        return buildSignedRequest(requireValidConfig(), method, storageKey, payload, contentType, now);
    }

    private HttpRequest buildSignedRequest(S3Config cfg, String method, String storageKey,
                                           byte[] payload, String contentType, Instant now) {
        String encodedKey = encodeS3Path(storageKey);
        String canonicalUri = cfg.basePath + "/" + encodeSegment(cfg.bucket) + "/" + encodedKey;
        URI targetUri = URI.create(cfg.origin + canonicalUri);

        String hostHeader = targetUri.getPort() > 0
                ? targetUri.getHost() + ":" + targetUri.getPort()
                : targetUri.getHost();
        String amzDate = AMZ_DATE_FORMAT.format(now);
        String dateStamp = DATE_STAMP_FORMAT.format(now);
        String payloadHash = sha256Hex(payload);

        String canonicalHeaders = "host:" + hostHeader + "\n"
                + "x-amz-content-sha256:" + payloadHash + "\n"
                + "x-amz-date:" + amzDate + "\n";
        String signedHeaders = "host;x-amz-content-sha256;x-amz-date";

        String canonicalRequest = method + "\n"
                + canonicalUri + "\n"
                + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadHash;

        String credentialScope = dateStamp + "/" + cfg.region + "/s3/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n"
                + amzDate + "\n"
                + credentialScope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        byte[] signingKey = deriveSigningKey(cfg.secretKey, dateStamp, cfg.region, "s3");
        String signature = HexFormat.of().formatHex(hmacSha256(signingKey, stringToSign));
        String authorization = "AWS4-HMAC-SHA256 Credential=" + cfg.accessKey + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;

        HttpRequest.BodyPublisher bodyPublisher = "PUT".equals(method)
                ? HttpRequest.BodyPublishers.ofByteArray(payload)
                : HttpRequest.BodyPublishers.noBody();

        HttpRequest.Builder builder = HttpRequest.newBuilder(targetUri)
                .timeout(Duration.ofSeconds(30))
                .method(method, bodyPublisher)
                .header("x-amz-date", amzDate)
                .header("x-amz-content-sha256", payloadHash)
                .header("Authorization", authorization);
        if (contentType != null && !contentType.isBlank()) {
            builder.header("Content-Type", contentType);
        }
        return builder.build();
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.BAD_GATEWAY, "S3_INTERRUPTED", "Kết nối S3 bị gián đoạn");
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "S3_IO_ERROR",
                    "Không kết nối được tới dịch vụ lưu trữ S3: " + e.getMessage());
        }
    }

    private S3Config requireValidConfig() {
        BackendProperties.Storage s = properties.getStorage();
        if (isBlank(s.getS3Endpoint()) || isBlank(s.getS3Bucket())
                || isBlank(s.getS3AccessKey()) || isBlank(s.getS3SecretKey())) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "S3_CREDENTIALS_MISSING",
                    "Chưa cấu hình đầy đủ thông tin S3 (s3Endpoint, s3Bucket, s3AccessKey, s3SecretKey)");
        }
        URI endpointUri;
        try {
            endpointUri = URI.create(s.getS3Endpoint().trim());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("S3_INVALID_ENDPOINT", "Địa chỉ S3 endpoint không hợp lệ");
        }
        if (endpointUri.getScheme() == null || endpointUri.getHost() == null) {
            throw ApiException.badRequest("S3_INVALID_ENDPOINT", "Địa chỉ S3 endpoint phải gồm http/https và host");
        }
        String origin = endpointUri.getScheme() + "://" + endpointUri.getHost()
                + (endpointUri.getPort() > 0 ? ":" + endpointUri.getPort() : "");
        String rawPath = endpointUri.getPath() == null ? "" : endpointUri.getPath().trim();
        while (rawPath.endsWith("/")) {
            rawPath = rawPath.substring(0, rawPath.length() - 1);
        }
        String region = isBlank(s.getS3Region()) ? "us-east-1" : s.getS3Region().trim();
        return new S3Config(origin, rawPath, region, s.getS3Bucket().trim(),
                s.getS3AccessKey().trim(), s.getS3SecretKey().trim());
    }

    private static boolean isBlank(String v) {
        return v == null || v.isBlank();
    }

    private static String encodeS3Path(String key) {
        String[] parts = key.split("/");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!sb.isEmpty()) {
                sb.append('/');
            }
            sb.append(encodeSegment(part));
        }
        return sb.toString();
    }

    private static String encodeSegment(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("Không băm được SHA-256", e);
        }
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("Không ký được HMAC-SHA256", e);
        }
    }

    private static byte[] deriveSigningKey(String secretKey, String dateStamp, String region, String service) {
        byte[] kSecret = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate = hmacSha256(kSecret, dateStamp);
        byte[] kRegion = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, service);
        return hmacSha256(kService, "aws4_request");
    }

    private record S3Config(String origin, String basePath, String region,
                            String bucket, String accessKey, String secretKey) {
    }
}
