package com.eduroom.backend.storage;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.domain.OrgMember;
import com.eduroom.backend.repository.OrgMemberRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.OrganizationService;
import com.eduroom.backend.service.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Endpoint tải lên và tải xuống tệp nhị phân dùng chung (/api/files). */
@RestController
@RequestMapping("/api/files")
@Tag(name = "Kho tệp nhị phân", description = "Tải lên multipart và phát trực tuyến / tải xuống tệp")
public class FileStorageController {

    private static final Pattern SESSION_KEY_PATTERN =
            Pattern.compile("^(?:whiteboard/session-|sessions/)(\\d+)/.+");

    private final StorageService storageService;
    private final UploadedFileRepository uploadedFileRepository;
    private final OrgMemberRepository orgMemberRepository;
    private final OrganizationService organizationService;
    private final SessionService sessionService;

    public FileStorageController(StorageService storageService,
                                 UploadedFileRepository uploadedFileRepository,
                                 OrgMemberRepository orgMemberRepository,
                                 OrganizationService organizationService,
                                 SessionService sessionService) {
        this.storageService = storageService;
        this.uploadedFileRepository = uploadedFileRepository;
        this.orgMemberRepository = orgMemberRepository;
        this.organizationService = organizationService;
        this.sessionService = sessionService;
    }

    public record FileUploadResponse(
            String storageKey,
            String fileName,
            String contentType,
            long sizeBytes,
            String downloadUrl
    ) {
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tải tệp nhị phân lên kho lưu trữ")
    public FileUploadResponse upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "folder", required = false) String folder) {
        AppUserPrincipal me = CurrentUser.require();
        StoredFile stored = storageService.store(file, folder);
        Long orgId = orgMemberRepository
                .findByUserIdAndDeletedAtIsNullOrderByIdAsc(me.userId())
                .stream()
                .filter(member -> member.getStatus() == OrgMember.Status.ACTIVE
                        || member.getStatus() == OrgMember.Status.INVITED)
                .map(member -> member.getOrganization().getId())
                .findFirst()
                .orElse(null);

        UploadedFile record = new UploadedFile();
        record.setStorageKey(stored.storageKey());
        record.setOwnerId(me.userId());
        record.setOrganizationId(orgId);
        record.setFolder(StorageKeyUtils.sanitizeFolder(folder));
        record.setFileName(stored.fileName());
        uploadedFileRepository.save(record);

        String encodedKey = URLEncoder.encode(stored.storageKey(), StandardCharsets.UTF_8);
        return new FileUploadResponse(
                stored.storageKey(),
                stored.fileName(),
                stored.contentType(),
                stored.sizeBytes(),
                "/api/files/download?key=" + encodedKey
        );
    }

    @GetMapping("/download")
    @Operation(summary = "Tải xuống hoặc xem trực tiếp tệp theo storageKey")
    public ResponseEntity<Resource> download(
            @RequestParam("key") String key,
            @RequestParam(value = "inline", defaultValue = "false") boolean inline) {
        AppUserPrincipal me = CurrentUser.require();
        String normalizedKey = StorageKeyUtils.validateAndNormalizeKey(key);
        requireDownloadAccess(normalizedKey, me);

        Resource resource = storageService.loadAsResource(normalizedKey);
        String fileName = StorageKeyUtils.extractFileNameFromKey(normalizedKey);
        String contentType = StorageKeyUtils.resolveContentType(null, fileName);

        ContentDisposition disposition = ContentDisposition.builder(inline ? "inline" : "attachment")
                .filename(fileName, StandardCharsets.UTF_8)
                .build();

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, contentType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        try {
            long contentLength = resource.contentLength();
            if (contentLength >= 0) {
                builder.contentLength(contentLength);
            }
        } catch (IOException ignored) {
            // Bỏ qua nếu resource không xác định trước kích thước
        }
        return builder.body(resource);
    }

    private void requireDownloadAccess(String normalizedKey, AppUserPrincipal me) {
        if (me.isAdmin()) {
            return;
        }
        Matcher sessionMatcher = SESSION_KEY_PATTERN.matcher(normalizedKey);
        if (sessionMatcher.matches()) {
            long sessionId = Long.parseLong(sessionMatcher.group(1));
            if (sessionService.canAccessSession(sessionId, me)) {
                return;
            }
            throw ApiException.forbidden("Bạn không có quyền tải tệp của buổi học này");
        }

        Optional<UploadedFile> found = uploadedFileRepository.findByStorageKeyAndDeletedAtIsNull(normalizedKey);
        if (found.isEmpty()) {
            throw ApiException.forbidden("Bạn không có quyền tải tệp này");
        }
        UploadedFile fileRecord = found.get();
        if (fileRecord.getOwnerId().equals(me.userId())) {
            return;
        }
        Long orgId = fileRecord.getOrganizationId();
        if (orgId != null) {
            if (organizationService.isOrgStaff(orgId, me)) {
                return;
            }
            if (orgMemberRepository.existsByOrganizationIdAndUserIdAndDeletedAtIsNull(orgId, me.userId())
                    && !isPrivateFolder(fileRecord.getFolder())) {
                return;
            }
        }
        throw ApiException.forbidden("Bạn không có quyền tải tệp này");
    }

    private static boolean isPrivateFolder(String folder) {
        if (folder == null || folder.isBlank()) {
            return false;
        }
        String lower = folder.trim().toLowerCase(Locale.ROOT);
        return lower.equals("submissions")
                || lower.startsWith("submissions/")
                || lower.equals("private")
                || lower.startsWith("private/");
    }
}
