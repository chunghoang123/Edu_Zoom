package com.eduroom.backend.service;

import com.eduroom.backend.common.ApiException;
import com.eduroom.backend.common.TimeFormatter;
import com.eduroom.backend.domain.Material;
import com.eduroom.backend.domain.Organization;
import com.eduroom.backend.domain.SchoolClass;
import com.eduroom.backend.domain.User;
import com.eduroom.backend.repository.MaterialRepository;
import com.eduroom.backend.security.AppUserPrincipal;
import com.eduroom.backend.storage.StorageKeyUtils;
import com.eduroom.backend.storage.StorageService;
import com.eduroom.backend.storage.StoredFile;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Kho học liệu: hỗ trợ cả siêu dữ liệu và tải lên/tải xuống tệp nhị phân qua {@link StorageService}.
 */
@Service
@Transactional
public class MaterialService {

    private final MaterialRepository materialRepository;
    private final ClassService classService;
    private final OrganizationService organizationService;
    private final StorageService storageService;
    private final AuditService auditService;

    public MaterialService(MaterialRepository materialRepository,
                           ClassService classService,
                           OrganizationService organizationService,
                           StorageService storageService,
                           AuditService auditService) {
        this.materialRepository = materialRepository;
        this.classService = classService;
        this.organizationService = organizationService;
        this.storageService = storageService;
        this.auditService = auditService;
    }

    public record MaterialDto(
            String id,
            String name,
            String type,
            String size,
            String modified,
            String owner,
            String color,
            Long sizeBytes,
            String storageKey,
            String contentType,
            String folderPath,
            String classId,
            String className,
            Long organizationId,
            String downloadUrl) {
    }

    public record CreateMaterialCommand(
            String name,
            String type,
            Long sizeBytes,
            Long classId,
            String color,
            String storageKey,
            String contentType,
            String folderPath,
            Long organizationId) {
    }

    public record DownloadPayload(Resource resource, String fileName, String contentType) {
    }

    private static final Map<Material.MaterialType, String> DEFAULT_COLORS = Map.of(
            Material.MaterialType.PDF, "#cf4633",
            Material.MaterialType.DOC, "#4c7dff",
            Material.MaterialType.VIDEO, "#8b5cf6",
            Material.MaterialType.SLIDE, "#d97706",
            Material.MaterialType.IMAGE, "#0d9488",
            Material.MaterialType.OTHER, "#627266");

    @Transactional(readOnly = true)
    public List<MaterialDto> list(AppUserPrincipal me, String query, String type) {
        Material.MaterialType parsedType = null;
        if (type != null && !type.isBlank()) {
            parsedType = parseType(type);
        }
        String q = query == null ? "" : query.trim();
        Set<Long> accessibleClassIds = me.isAdmin()
                ? Set.of()
                : classService.accessibleClasses(me).stream()
                        .map(SchoolClass::getId)
                        .collect(Collectors.toSet());
        return materialRepository.search(q, parsedType).stream()
                .filter(material -> hasReadAccess(material, me, accessibleClassIds))
                .map(this::toDto)
                .toList();
    }

    public MaterialDto create(AppUserPrincipal me, CreateMaterialCommand command) {
        classService.requireTeacherOrAdmin(me);
        User owner = classService.loadUser(me.userId());
        Material.MaterialType parsedType = isBlank(command.type())
                ? Material.MaterialType.OTHER
                : parseType(command.type());
        long sizeBytes = command.sizeBytes() == null ? 0L : command.sizeBytes();
        if (sizeBytes < 0) {
            throw ApiException.badRequest("INVALID_SIZE", "Dung lượng tệp không hợp lệ");
        }
        SchoolClass schoolClass = command.classId() == null ? null : classService.loadActive(command.classId());
        if (schoolClass != null) {
            classService.requireClassOwner(schoolClass, me);
        }
        Organization org = resolveOrg(command.organizationId(), schoolClass, me);

        Material material = new Material();
        material.setName(command.name().trim());
        material.setType(parsedType);
        material.setSizeBytes(sizeBytes);
        material.setOwner(owner);
        material.setSchoolClass(schoolClass);
        material.setOrganization(org);
        material.setColor(isBlank(command.color()) ? DEFAULT_COLORS.get(parsedType) : command.color().trim());
        material.setStorageKey(isBlank(command.storageKey()) ? null : command.storageKey().trim());
        material.setContentType(isBlank(command.contentType()) ? null : command.contentType().trim());
        material.setFolderPath(isBlank(command.folderPath()) ? null : command.folderPath().trim());
        materialRepository.save(material);
        auditService.record(owner, orgIdOf(material), "MATERIAL_CREATED", "Material", material.getId(), material.getName());
        return toDto(material);
    }

    public MaterialDto upload(AppUserPrincipal me,
                              MultipartFile file,
                              String name,
                              String type,
                              Long classId,
                              String folderPath,
                              String color,
                              Long organizationId) {
        classService.requireTeacherOrAdmin(me);
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("EMPTY_FILE", "Tệp tải lên không được để trống");
        }
        SchoolClass schoolClass = classId == null ? null : classService.loadActive(classId);
        if (schoolClass != null) {
            classService.requireClassOwner(schoolClass, me);
        }
        Organization org = resolveOrg(organizationId, schoolClass, me);
        User owner = classService.loadUser(me.userId());

        StoredFile stored = storageService.store(file, "materials");
        String displayName = !isBlank(name) ? name.trim() : stored.fileName();
        Material.MaterialType parsedType = !isBlank(type)
                ? parseType(type)
                : inferType(stored.contentType(), stored.fileName());

        Material material = new Material();
        material.setName(displayName);
        material.setType(parsedType);
        material.setSizeBytes(stored.sizeBytes());
        material.setOwner(owner);
        material.setSchoolClass(schoolClass);
        material.setOrganization(org);
        material.setColor(isBlank(color) ? DEFAULT_COLORS.get(parsedType) : color.trim());
        material.setStorageKey(stored.storageKey());
        material.setContentType(stored.contentType());
        material.setFolderPath(isBlank(folderPath) ? null : folderPath.trim());
        materialRepository.save(material);

        auditService.record(owner, orgIdOf(material), "MATERIAL_UPLOADED",
                "Material", material.getId(), material.getName());
        return toDto(material);
    }

    @Transactional(readOnly = true)
    public DownloadPayload loadForDownload(long materialId, AppUserPrincipal me) {
        Material material = materialRepository.findByIdAndDeletedAtIsNull(materialId)
                .orElseThrow(() -> ApiException.notFound("Tài liệu", materialId));
        Set<Long> accessibleClassIds = me.isAdmin()
                ? Set.of()
                : classService.accessibleClasses(me).stream()
                        .map(SchoolClass::getId)
                        .collect(Collectors.toSet());
        if (!hasReadAccess(material, me, accessibleClassIds)) {
            throw ApiException.forbidden("Bạn không có quyền tải tài liệu này");
        }
        if (isBlank(material.getStorageKey())) {
            throw ApiException.badRequest("NO_BINARY_FILE", "Tài liệu này chưa có tệp nhị phân đính kèm");
        }
        Resource resource = storageService.loadAsResource(material.getStorageKey());
        String fileName = !isBlank(material.getName()) ? material.getName()
                : StorageKeyUtils.extractFileNameFromKey(material.getStorageKey());
        String contentType = !isBlank(material.getContentType())
                ? material.getContentType()
                : StorageKeyUtils.resolveContentType(null, fileName);
        return new DownloadPayload(resource, fileName, contentType);
    }

    public void delete(long materialId, AppUserPrincipal me) {
        Material material = materialRepository.findByIdAndDeletedAtIsNull(materialId)
                .orElseThrow(() -> ApiException.notFound("Tài liệu", materialId));
        if (!me.isAdmin() && !material.getOwner().getId().equals(me.userId())) {
            if (material.getSchoolClass() == null) {
                throw ApiException.forbidden("Bạn không phải chủ sở hữu của tài liệu này");
            }
            classService.requireClassOwner(material.getSchoolClass(), me);
        }
        material.markDeleted();
        materialRepository.save(material);
        auditService.record(me.userId(), orgIdOf(material), "MATERIAL_DELETED", "Material", materialId, material.getName());
    }

    @Transactional(readOnly = true)
    public MaterialDto toDto(Material material) {
        String downloadUrl = isBlank(material.getStorageKey())
                ? null
                : "/api/materials/" + material.getId() + "/download";
        return new MaterialDto(
                String.valueOf(material.getId()),
                material.getName(),
                material.getType().name().toLowerCase(Locale.ROOT),
                TimeFormatter.formatSize(material.getSizeBytes()),
                TimeFormatter.modifiedLabel(material.getUpdatedAt()),
                material.getOwner().getFullName(),
                material.getColor(),
                material.getSizeBytes(),
                material.getStorageKey(),
                material.getContentType(),
                material.getFolderPath(),
                material.getSchoolClass() == null ? null : String.valueOf(material.getSchoolClass().getId()),
                material.getSchoolClass() == null ? null : material.getSchoolClass().getTitle(),
                orgIdOf(material),
                downloadUrl);
    }

    private boolean hasReadAccess(Material material, AppUserPrincipal me, Set<Long> accessibleClassIds) {
        if (me.isAdmin() || material.getOwner().getId().equals(me.userId())) {
            return true;
        }
        if (material.getSchoolClass() != null && accessibleClassIds.contains(material.getSchoolClass().getId())) {
            return true;
        }
        return material.getSchoolClass() == null
                && material.getOrganization() != null
                && organizationService.isTenantMember(material.getOrganization().getId(), me.userId());
    }

    private Organization resolveOrg(Long organizationId, SchoolClass schoolClass, AppUserPrincipal me) {
        if (organizationId != null) {
            Organization org = organizationService.loadOrg(organizationId);
            organizationService.requireOrgStaff(org, me);
            return org;
        }
        return schoolClass == null ? null : schoolClass.getOrganization();
    }

    private Material.MaterialType parseType(String type) {
        try {
            return Material.MaterialType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("INVALID_TYPE", "Loại tài liệu không hợp lệ: " + type);
        }
    }

    private static Material.MaterialType inferType(String contentType, String fileName) {
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        String fn = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (ct.contains("pdf") || fn.endsWith(".pdf")) return Material.MaterialType.PDF;
        if (ct.startsWith("video/") || fn.endsWith(".mp4") || fn.endsWith(".webm") || fn.endsWith(".mov")) {
            return Material.MaterialType.VIDEO;
        }
        if (ct.startsWith("image/") || fn.endsWith(".png") || fn.endsWith(".jpg")
                || fn.endsWith(".jpeg") || fn.endsWith(".gif") || fn.endsWith(".webp")) {
            return Material.MaterialType.IMAGE;
        }
        if (ct.contains("presentation") || fn.endsWith(".ppt") || fn.endsWith(".pptx")) {
            return Material.MaterialType.SLIDE;
        }
        if (ct.contains("word") || ct.contains("document") || fn.endsWith(".doc")
                || fn.endsWith(".docx") || fn.endsWith(".txt")) {
            return Material.MaterialType.DOC;
        }
        return Material.MaterialType.OTHER;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static Long orgIdOf(Material material) {
        if (material.getOrganization() != null) {
            return material.getOrganization().getId();
        }
        SchoolClass schoolClass = material.getSchoolClass();
        return schoolClass == null || schoolClass.getOrganization() == null
                ? null : schoolClass.getOrganization().getId();
    }
}
