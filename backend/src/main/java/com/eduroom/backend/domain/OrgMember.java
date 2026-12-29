package com.eduroom.backend.domain;

import com.eduroom.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;

/**
 * Thành viên của một tổ chức — bảng ORG_MEMBERS.
 * Vai trò được lưu theo từng tổ chức (FR-ORG-04): cùng một người có thể là
 * giáo viên ở tổ chức A và phụ huynh ở tổ chức B.
 */
@Entity
@Table(name = "org_members",
        uniqueConstraints = @UniqueConstraint(columnNames = {"org_id", "user_id"}))
public class OrgMember extends BaseEntity {

    public enum Role {
        ADMIN, TEACHER, ASSISTANT, STUDENT, PARENT
    }

    public enum Status {
        ACTIVE, INVITED, LOCKED, DISABLED
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "org_id", nullable = false)
    private Organization organization;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.ACTIVE;

    @Column(name = "joined_at")
    private LocalDateTime joinedAt;

    public OrgMember() {
    }

    public OrgMember(Organization organization, User user, Role role, Status status) {
        this.organization = organization;
        this.user = user;
        this.role = role;
        this.status = status;
        this.joinedAt = status == Status.ACTIVE ? LocalDateTime.now() : null;
    }

    public Organization getOrganization() {
        return organization;
    }

    public void setOrganization(Organization organization) {
        this.organization = organization;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
        if (status == Status.ACTIVE && joinedAt == null) {
            joinedAt = LocalDateTime.now();
        }
    }

    public LocalDateTime getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(LocalDateTime joinedAt) {
        this.joinedAt = joinedAt;
    }
}
