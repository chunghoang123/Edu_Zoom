package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.config.BackendProperties;
import com.eduroom.backend.security.AppUserPrincipal;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.Deflater;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Dịch vụ Agora cho phòng học trực tuyến:
 * - Cấp token RTC chuẩn Agora AccessToken2 (007) khi có App Certificate,
 *   hoặc token HMAC-SHA256 fallback khi chạy dev không có Certificate.
 * - Điều phối Agora Cloud Recording REST API (acquire / start / stop) khi có Customer ID/Secret,
 *   hoặc fallback về trạng thái DB trong môi trường dev.
 */
@Service
public class AgoraService {

    public static final String DEV_PLACEHOLDER_APP_ID = "dev-agora-app-id";
    private static final Logger log = LoggerFactory.getLogger(AgoraService.class);
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String ACCESS_TOKEN2_VERSION = "007";
    private static final short SERVICE_TYPE_RTC = 1;
    private static final short PRIVILEGE_JOIN_CHANNEL = 1;
    private static final short PRIVILEGE_PUBLISH_AUDIO = 2;
    private static final short PRIVILEGE_PUBLISH_VIDEO = 3;
    private static final short PRIVILEGE_PUBLISH_DATA = 4;
    private static final String CLOUD_RECORDING_UID = "999999";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final BackendProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Environment environment;

    public AgoraService(BackendProperties properties, ObjectMapper objectMapper, Environment environment) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.environment = environment;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public AgoraTokenDto createToken(long sessionId, String channelName, AppUserPrincipal me) {
        String appId = resolveAppIdOrDevFallback();
        int ttlSeconds = (int) Math.max(60L, properties.getAgora().getTokenTtlSeconds());
        int issueTs = (int) Instant.now().getEpochSecond();
        long expireAt = issueTs + (long) ttlSeconds;

        String certificate = properties.getAgora().getAppCertificate();
        String uid = String.valueOf(me.userId());
        boolean realAgoraToken = isRealAppIdConfigured(appId) && certificate != null && !certificate.isBlank();
        if (!realAgoraToken && isProdProfile()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_NOT_CONFIGURED",
                    "Chưa cấu hình Agora App ID/App Certificate cho môi trường production");
        }
        String token = realAgoraToken
                ? buildAccessToken2(appId, certificate.trim(), channelName, uid, issueTs, ttlSeconds)
                : buildDevFallbackToken(appId, channelName, uid, expireAt);

        return new AgoraTokenDto(sessionId, channelName, token, appId, expireAt, !realAgoraToken);
    }

    public boolean isCloudRecordingConfigured() {
        BackendProperties.Agora agora = properties.getAgora();
        return isRealAppIdConfigured(agora.getAppId())
                && agora.getCustomerId() != null && !agora.getCustomerId().isBlank()
                && agora.getCustomerSecret() != null && !agora.getCustomerSecret().isBlank();
    }

    public CloudRecordingStartResult startCloudRecording(long sessionId, String channelName) {
        if (!isCloudRecordingConfigured()) {
            if (isProdProfile()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_NOT_CONFIGURED",
                        "Chưa cấu hình Agora Cloud Recording (Customer ID/Secret) cho môi trường production");
            }
            String devResourceId = "dev-res-" + sessionId;
            String devRecordingId = "dev-rec-" + sessionId + "-" + Instant.now().toEpochMilli();
            return new CloudRecordingStartResult(devResourceId, devRecordingId, "RECORDING_DEV", true);
        }

        String appId = requireAppId();
        String baseUrl = trimTrailingSlash(properties.getAgora().getRecordingBaseUrl());
        String authHeader = basicAuthHeader();

        try {
            // 1. acquire
            Map<String, Object> acquireBody = Map.of(
                    "cname", channelName,
                    "uid", CLOUD_RECORDING_UID,
                    "clientRequest", Map.of("resourceExpiredHour", 24, "scene", 0)
            );
            JsonNode acquireRes = postJson(
                    baseUrl + "/" + appId + "/cloud_recording/acquire",
                    authHeader,
                    acquireBody);
            String resourceId = acquireRes.path("resourceId").asString("");
            if (resourceId.isBlank()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_RECORDING_ERROR",
                        "Agora acquire không trả về resourceId");
            }

            // 2. start
            String recordingToken = buildRecorderToken(appId, channelName);
            Map<String, Object> clientRequest = new LinkedHashMap<>();
            if (recordingToken != null && !recordingToken.isBlank()) {
                clientRequest.put("token", recordingToken);
            }
            clientRequest.put("recordingConfig", Map.of(
                    "maxIdleTime", 30,
                    "streamTypes", 2,
                    "channelType", 0
            ));
            BackendProperties.Agora cfg = properties.getAgora();
            if (cfg.getStorageBucket() != null && !cfg.getStorageBucket().isBlank()) {
                clientRequest.put("storageConfig", Map.of(
                        "vendor", cfg.getStorageVendor(),
                        "region", cfg.getStorageRegion(),
                        "bucket", cfg.getStorageBucket().trim(),
                        "accessKey", cfg.getStorageAccessKey() == null ? "" : cfg.getStorageAccessKey().trim(),
                        "secretKey", cfg.getStorageSecretKey() == null ? "" : cfg.getStorageSecretKey().trim()
                ));
            }
            Map<String, Object> startBody = Map.of(
                    "cname", channelName,
                    "uid", CLOUD_RECORDING_UID,
                    "clientRequest", clientRequest
            );
            JsonNode startRes = postJson(
                    baseUrl + "/" + appId + "/cloud_recording/resourceid/" + resourceId + "/mode/mix/start",
                    authHeader,
                    startBody);
            String sid = startRes.path("sid").asString("");
            if (sid.isBlank()) {
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_RECORDING_ERROR",
                        "Agora start không trả về sid");
            }
            return new CloudRecordingStartResult(resourceId, sid, "RECORDING", false);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Lỗi gọi Agora Cloud Recording start cho sessionId={}: {}", sessionId, e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_RECORDING_ERROR",
                    "Không thể bắt đầu Agora Cloud Recording: " + e.getMessage());
        }
    }

    public CloudRecordingStopResult stopCloudRecording(String channelName, String resourceId, String recordingId) {
        if (!isCloudRecordingConfigured()
                || resourceId == null || resourceId.isBlank() || resourceId.startsWith("dev-res-")
                || recordingId == null || recordingId.isBlank()) {
            return new CloudRecordingStopResult(recordingId, "STOPPED", true);
        }

        String appId = requireAppId();
        String baseUrl = trimTrailingSlash(properties.getAgora().getRecordingBaseUrl());
        String authHeader = basicAuthHeader();

        try {
            Map<String, Object> stopBody = Map.of(
                    "cname", channelName,
                    "uid", CLOUD_RECORDING_UID,
                    "clientRequest", Map.of()
            );
            postJson(
                    baseUrl + "/" + appId + "/cloud_recording/resourceid/" + resourceId
                            + "/sid/" + recordingId + "/mode/mix/stop",
                    authHeader,
                    stopBody);
            return new CloudRecordingStopResult(recordingId, "STOPPED", false);
        } catch (Exception e) {
            log.warn("Lỗi gọi Agora Cloud Recording stop cho sid={}: {}", recordingId, e.getMessage());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_RECORDING_ERROR",
                    "Không thể dừng Agora Cloud Recording: " + e.getMessage());
        }
    }

    private boolean isProdProfile() {
        return environment != null && environment.acceptsProfiles(Profiles.of("prod"));
    }

    private String buildRecorderToken(String appId, String channelName) {
        String cert = properties.getAgora().getAppCertificate();
        if (cert == null || cert.isBlank()) {
            return null;
        }
        int ttl = (int) Math.max(60L, properties.getAgora().getTokenTtlSeconds());
        int issueTs = (int) Instant.now().getEpochSecond();
        return buildAccessToken2(appId, cert.trim(), channelName, CLOUD_RECORDING_UID, issueTs, ttl);
    }

    /**
     * Tạo token chuẩn Agora AccessToken2 / RtcToken2 (định dạng 007 + base64(zlib(sig + msg))).
     */
    String buildAccessToken2(String appId, String appCertificate, String channelName,
                             String uid, int issueTs, int ttlSeconds) {
        try {
            int salt = SECURE_RANDOM.nextInt(1, Integer.MAX_VALUE);

            TreeMap<Short, Integer> privileges = new TreeMap<>();
            privileges.put(PRIVILEGE_JOIN_CHANNEL, ttlSeconds);
            privileges.put(PRIVILEGE_PUBLISH_AUDIO, ttlSeconds);
            privileges.put(PRIVILEGE_PUBLISH_VIDEO, ttlSeconds);
            privileges.put(PRIVILEGE_PUBLISH_DATA, ttlSeconds);

            byte[] serviceBytes = packRtcService(privileges, channelName, uid);
            byte[] msg = packMessage(appId, issueTs, ttlSeconds, salt, serviceBytes);

            byte[] signing = hmacSha256(packUint32(issueTs), appCertificate.getBytes(StandardCharsets.UTF_8));
            signing = hmacSha256(packUint32(salt), signing);
            byte[] signature = hmacSha256(signing, msg);

            ByteArrayOutputStream content = new ByteArrayOutputStream();
            writeBytes(content, signature);
            content.write(msg);

            byte[] compressed = zlibCompress(content.toByteArray());
            return ACCESS_TOKEN2_VERSION + Base64.getEncoder().encodeToString(compressed);
        } catch (Exception e) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "AGORA_CONFIG_ERROR",
                    "Không tạo được AccessToken2: " + e.getMessage());
        }
    }

    private String buildDevFallbackToken(String appId, String channelName, String uid, long expireAt) {
        String payload = String.format(
                "{\"channel_name\":\"%s\",\"uid\":\"%s\",\"role\":1,\"privilege\":{\"key\":%d}}",
                channelName, uid, expireAt);
        String signingKey = properties.getJwt().getSecret();
        try {
            String data = appId + "." + channelName + "." + uid + "." + expireAt;
            byte[] signature = hmacSha256(
                    signingKey.getBytes(StandardCharsets.UTF_8),
                    data.getBytes(StandardCharsets.UTF_8));
            String signatureB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(signature);
            String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
            return appId + "." + payloadB64 + "." + signatureB64;
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "AGORA_CONFIG_ERROR",
                    "Không tạo được token video dev: " + e.getMessage());
        }
    }

    private String resolveAppIdOrDevFallback() {
        String appId = properties.getAgora().getAppId();
        if (appId == null || appId.isBlank()) {
            return DEV_PLACEHOLDER_APP_ID;
        }
        return appId.trim();
    }

    private static boolean isRealAppIdConfigured(String appId) {
        return appId != null && !appId.isBlank() && !DEV_PLACEHOLDER_APP_ID.equalsIgnoreCase(appId.trim());
    }

    private String requireAppId() {
        String appId = properties.getAgora().getAppId();
        if (!isRealAppIdConfigured(appId)) {
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "AGORA_CONFIG_ERROR",
                    "Thiếu cấu hình Agora App ID thật");
        }
        return appId.trim();
    }

    private String basicAuthHeader() {
        String raw = properties.getAgora().getCustomerId().trim()
                + ":" + properties.getAgora().getCustomerSecret().trim();
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode postJson(String url, String authHeader, Object body)
            throws IOException, InterruptedException {
        String json = objectMapper.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", authHeader)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AGORA_RECORDING_ERROR",
                    "Agora API trả về HTTP " + response.statusCode() + ": " + response.body());
        }
        return objectMapper.readTree(response.body());
    }

    private static byte[] packRtcService(Map<Short, Integer> privileges, String channelName, String uid)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(packUint16(SERVICE_TYPE_RTC));
        out.write(packUint16((short) privileges.size()));
        for (Map.Entry<Short, Integer> entry : privileges.entrySet()) {
            out.write(packUint16(entry.getKey()));
            out.write(packUint32(entry.getValue()));
        }
        writeBytes(out, channelName.getBytes(StandardCharsets.UTF_8));
        writeBytes(out, uid.getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static byte[] packMessage(String appId, int issueTs, int expire, int salt, byte[] serviceBytes)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeBytes(out, appId.getBytes(StandardCharsets.UTF_8));
        out.write(packUint32(issueTs));
        out.write(packUint32(expire));
        out.write(packUint32(salt));
        out.write(packUint16((short) 1));
        out.write(serviceBytes);
        return out.toByteArray();
    }

    private static void writeBytes(ByteArrayOutputStream out, byte[] data) throws IOException {
        out.write(packUint16((short) data.length));
        out.write(data);
    }

    private static byte[] packUint16(short value) {
        return ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value).array();
    }

    private static byte[] packUint32(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }

    private static byte[] hmacSha256(byte[] key, byte[] message)
            throws NoSuchAlgorithmException, InvalidKeyException {
        Mac mac = Mac.getInstance(HMAC_SHA256);
        mac.init(new SecretKeySpec(key, HMAC_SHA256));
        return mac.doFinal(message);
    }

    private static byte[] zlibCompress(byte[] input) {
        Deflater deflater = new Deflater();
        deflater.setInput(input);
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.length);
        byte[] buffer = new byte[512];
        while (!deflater.finished()) {
            int count = deflater.deflate(buffer);
            out.write(buffer, 0, count);
        }
        deflater.end();
        return out.toByteArray();
    }

    private static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "https://api.agora.io/v1/apps";
        }
        String trimmed = value.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    public record AgoraTokenDto(
            long sessionId,
            String channelName,
            String token,
            String appId,
            long expireAt,
            boolean devFallback
    ) {
    }

    public record CloudRecordingStartResult(
            String resourceId,
            String recordingId,
            String status,
            boolean devFallback
    ) {
    }

    public record CloudRecordingStopResult(
            String recordingId,
            String status,
            boolean devFallback
    ) {
    }
}
