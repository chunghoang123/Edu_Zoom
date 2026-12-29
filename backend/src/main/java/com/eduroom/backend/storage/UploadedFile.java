package com.eduroom.backend.storage;

import com.eduroom.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Siêu dữ liệu quyền sở hữu cho tệp tải lên qua /api/files/upload. */
@Entity
@Table(name = "uploaded_files")
public class UploadedFile extends BaseEntity {

    @Column(name = "storage_key", nullable = false, unique = true, length = 500)
    private String storageKey;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Column(name = "organization_id")
    private Long organizationId;

    @Column(length = 120)
    private String folder;

    @Column(name = "file_name", length = 255)
    private String fileName;

    public UploadedFile() {
    }

    public String getStorageKey() {
        return storageKey;
    }

    public void setStorageKey(String storageKey) {
        this.storageKey = storageKey;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public Long getOrganizationId() {
        return organizationId;
    }

    public void setOrganizationId(Long organizationId) {
        this.organizationId = organizationId;
    }

    public String getFolder() {
        return folder;
    }

    public void setFolder(String folder) {
        this.folder = folder;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }
}
