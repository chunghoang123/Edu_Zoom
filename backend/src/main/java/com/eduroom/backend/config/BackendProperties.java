package com.eduroom.backend.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Cấu hình tùy biến của EduRoom, khai báo trong application.yml (tiền tố "eduroom"). */
@ConfigurationProperties(prefix = "eduroom")
public class BackendProperties {

    private Jwt jwt = new Jwt();
    private Cors cors = new Cors();
    private Seed seed = new Seed();
    private Storage storage = new Storage();
    private Mail mail = new Mail();
    private Rtc rtc = new Rtc();
    private Legal legal = new Legal();
    private RateLimit rateLimit = new RateLimit();
    private Agora agora = new Agora();
    private Payment payment = new Payment();

    public Jwt getJwt() {
        return jwt;
    }

    public void setJwt(Jwt jwt) {
        this.jwt = jwt;
    }

    public Cors getCors() {
        return cors;
    }

    public void setCors(Cors cors) {
        this.cors = cors;
    }

    public Seed getSeed() {
        return seed;
    }

    public void setSeed(Seed seed) {
        this.seed = seed;
    }

    public Storage getStorage() {
        return storage;
    }

    public void setStorage(Storage storage) {
        this.storage = storage;
    }

    public Mail getMail() {
        return mail;
    }

    public void setMail(Mail mail) {
        this.mail = mail;
    }

    public Rtc getRtc() {
        return rtc;
    }

    public void setRtc(Rtc rtc) {
        this.rtc = rtc;
    }

    public Legal getLegal() {
        return legal;
    }

    public void setLegal(Legal legal) {
        this.legal = legal;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimit rateLimit) {
        this.rateLimit = rateLimit;
    }

    public static class Jwt {
        private String secret;
        private long accessMinutes = 120;
        private long refreshDays = 7;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public long getAccessMinutes() {
            return accessMinutes;
        }

        public void setAccessMinutes(long accessMinutes) {
            this.accessMinutes = accessMinutes;
        }

        public long getRefreshDays() {
            return refreshDays;
        }

        public void setRefreshDays(long refreshDays) {
            this.refreshDays = refreshDays;
        }
    }

    public static class Cors {
        private List<String> allowedOrigins = new ArrayList<>();

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }

    public static class Seed {
        // Mặc định TẮT: chỉ bật tường minh qua SEED_ENABLED hoặc profile dev/test,
        // tránh tạo tài khoản mẫu mật khẩu công khai khi chạy nhầm profile.
        private boolean enabled = false;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Storage {
        private String provider = "local";
        private String localDir = "./data/uploads";
        private String s3Endpoint = "";
        private String s3Region = "ap-southeast-1";
        private String s3Bucket = "";
        private String s3AccessKey = "";
        private String s3SecretKey = "";

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getLocalDir() {
            return localDir;
        }

        public void setLocalDir(String localDir) {
            this.localDir = localDir;
        }

        public String getS3Endpoint() {
            return s3Endpoint;
        }

        public void setS3Endpoint(String s3Endpoint) {
            this.s3Endpoint = s3Endpoint;
        }

        public String getS3Region() {
            return s3Region;
        }

        public void setS3Region(String s3Region) {
            this.s3Region = s3Region;
        }

        public String getS3Bucket() {
            return s3Bucket;
        }

        public void setS3Bucket(String s3Bucket) {
            this.s3Bucket = s3Bucket;
        }

        public String getS3AccessKey() {
            return s3AccessKey;
        }

        public void setS3AccessKey(String s3AccessKey) {
            this.s3AccessKey = s3AccessKey;
        }

        public String getS3SecretKey() {
            return s3SecretKey;
        }

        public void setS3SecretKey(String s3SecretKey) {
            this.s3SecretKey = s3SecretKey;
        }
    }

    public static class Mail {
        private boolean enabled = false;
        private String from = "no-reply@eduroom.vn";
        private String frontendBaseUrl = "http://localhost:5173";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getFrom() {
            return from;
        }

        public void setFrom(String from) {
            this.from = from;
        }

        public String getFrontendBaseUrl() {
            return frontendBaseUrl;
        }

        public void setFrontendBaseUrl(String frontendBaseUrl) {
            this.frontendBaseUrl = frontendBaseUrl;
        }
    }

    public static class Rtc {
        private String stunUrl = "stun:stun.l.google.com:19302";
        private String turnUrl = "";
        private String turnUsername = "";
        private String turnCredential = "";
        private String sfuProvider = "p2p";
        private String livekitUrl = "";
        private String livekitApiKey = "";
        private String livekitApiSecret = "";

        public String getStunUrl() {
            return stunUrl;
        }

        public void setStunUrl(String stunUrl) {
            this.stunUrl = stunUrl;
        }

        public String getTurnUrl() {
            return turnUrl;
        }

        public void setTurnUrl(String turnUrl) {
            this.turnUrl = turnUrl;
        }

        public String getTurnUsername() {
            return turnUsername;
        }

        public void setTurnUsername(String turnUsername) {
            this.turnUsername = turnUsername;
        }

        public String getTurnCredential() {
            return turnCredential;
        }

        public void setTurnCredential(String turnCredential) {
            this.turnCredential = turnCredential;
        }

        public String getSfuProvider() {
            return sfuProvider;
        }

        public void setSfuProvider(String sfuProvider) {
            this.sfuProvider = sfuProvider;
        }

        public String getLivekitUrl() {
            return livekitUrl;
        }

        public void setLivekitUrl(String livekitUrl) {
            this.livekitUrl = livekitUrl;
        }

        public String getLivekitApiKey() {
            return livekitApiKey;
        }

        public void setLivekitApiKey(String livekitApiKey) {
            this.livekitApiKey = livekitApiKey;
        }

        public String getLivekitApiSecret() {
            return livekitApiSecret;
        }

        public void setLivekitApiSecret(String livekitApiSecret) {
            this.livekitApiSecret = livekitApiSecret;
        }
    }

    public static class Legal {
        private int minChildAssentAge = 7;
        private int minorGuardianAge = 16;

        public int getMinChildAssentAge() {
            return minChildAssentAge;
        }

        public void setMinChildAssentAge(int minChildAssentAge) {
            this.minChildAssentAge = minChildAssentAge;
        }

        public int getMinorGuardianAge() {
            return minorGuardianAge;
        }

        public void setMinorGuardianAge(int minorGuardianAge) {
            this.minorGuardianAge = minorGuardianAge;
        }
    }

    public static class RateLimit {
        private int authRequestsPerMinute = 30;

        public int getAuthRequestsPerMinute() {
            return authRequestsPerMinute;
        }

        public void setAuthRequestsPerMinute(int authRequestsPerMinute) {
            this.authRequestsPerMinute = authRequestsPerMinute;
        }
    }

    public Agora getAgora() {
        return agora;
    }

    public void setAgora(Agora agora) {
        this.agora = agora;
    }

    public Payment getPayment() {
        return payment;
    }

    public void setPayment(Payment payment) {
        this.payment = payment;
    }

    /** Cấu hình thanh toán: secret ký webhook (HMAC) của cổng thanh toán thật. */
    public static class Payment {
        private String webhookSecret = "";

        public String getWebhookSecret() {
            return webhookSecret;
        }

        public void setWebhookSecret(String webhookSecret) {
            this.webhookSecret = webhookSecret;
        }
    }

    public static class Agora {
        private String appId = "dev-agora-app-id";
        private String appCertificate = "";
        private long tokenTtlSeconds = 3600;
        private String customerId = "";
        private String customerSecret = "";
        private String recordingBaseUrl = "https://api.agora.io/v1/apps";
        private int storageVendor = 1;
        private int storageRegion = 0;
        private String storageBucket = "";
        private String storageAccessKey = "";
        private String storageSecretKey = "";

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getAppCertificate() {
            return appCertificate;
        }

        public void setAppCertificate(String appCertificate) {
            this.appCertificate = appCertificate;
        }

        public long getTokenTtlSeconds() {
            return tokenTtlSeconds;
        }

        public void setTokenTtlSeconds(long tokenTtlSeconds) {
            this.tokenTtlSeconds = tokenTtlSeconds;
        }

        public String getCustomerId() {
            return customerId;
        }

        public void setCustomerId(String customerId) {
            this.customerId = customerId;
        }

        public String getCustomerSecret() {
            return customerSecret;
        }

        public void setCustomerSecret(String customerSecret) {
            this.customerSecret = customerSecret;
        }

        public String getRecordingBaseUrl() {
            return recordingBaseUrl;
        }

        public void setRecordingBaseUrl(String recordingBaseUrl) {
            this.recordingBaseUrl = recordingBaseUrl;
        }

        public int getStorageVendor() {
            return storageVendor;
        }

        public void setStorageVendor(int storageVendor) {
            this.storageVendor = storageVendor;
        }

        public int getStorageRegion() {
            return storageRegion;
        }

        public void setStorageRegion(int storageRegion) {
            this.storageRegion = storageRegion;
        }

        public String getStorageBucket() {
            return storageBucket;
        }

        public void setStorageBucket(String storageBucket) {
            this.storageBucket = storageBucket;
        }

        public String getStorageAccessKey() {
            return storageAccessKey;
        }

        public void setStorageAccessKey(String storageAccessKey) {
            this.storageAccessKey = storageAccessKey;
        }

        public String getStorageSecretKey() {
            return storageSecretKey;
        }

        public void setStorageSecretKey(String storageSecretKey) {
            this.storageSecretKey = storageSecretKey;
        }
    }
}
