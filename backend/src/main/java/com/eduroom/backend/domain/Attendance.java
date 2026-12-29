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
 * Điểm danh / sự hiện diện trong buổi học (ATTENDANCES).
 * Đồng thời giữ trạng thái micro/camera/giơ tay hiện tại của người tham gia.
 */
@Entity
@Table(name = "attendances",
        uniqueConstraints = @UniqueConstraint(columnNames = {"session_id", "user_id"}))
public class Attendance extends BaseEntity {

    public enum Status {
        PRESENT, LATE, ABSENT, EXCUSED
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false)
    private ClassSession session;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "joined_at")
    private LocalDateTime joinedAt;

    @Column(name = "left_at")
    private LocalDateTime leftAt;

    /** Thời điểm bắt đầu lượt vào hiện tại (để cộng dồn thời lượng chính xác khi vào/ra nhiều lần). */
    @Column(name = "last_joined_at")
    private LocalDateTime lastJoinedAt;

    @Column(name = "hand_raised", nullable = false)
    private boolean handRaised = false;

    @Column(name = "mic_on", nullable = false)
    private boolean micOn = false;

    @Column(name = "camera_on", nullable = false)
    private boolean cameraOn = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "attendance_status", nullable = false, length = 20)
    private Status status = Status.PRESENT;

    /** Tổng thời lượng đã ở trong buổi học, cộng dồn qua các lần vào/ra. */
    @Column(name = "duration_seconds", nullable = false)
    private long durationSeconds = 0;

    public Attendance() {
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public long getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(long durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    public ClassSession getSession() {
        return session;
    }

    public void setSession(ClassSession session) {
        this.session = session;
    }

    public User getUser() {
        return user;
    }

    public void setUser(User user) {
        this.user = user;
    }

    public LocalDateTime getJoinedAt() {
        return joinedAt;
    }

    public void setJoinedAt(LocalDateTime joinedAt) {
        this.joinedAt = joinedAt;
    }

    public LocalDateTime getLastJoinedAt() {
        return lastJoinedAt;
    }

    public void setLastJoinedAt(LocalDateTime lastJoinedAt) {
        this.lastJoinedAt = lastJoinedAt;
    }

    public LocalDateTime getLeftAt() {
        return leftAt;
    }

    public void setLeftAt(LocalDateTime leftAt) {
        this.leftAt = leftAt;
    }

    public boolean isHandRaised() {
        return handRaised;
    }

    public void setHandRaised(boolean handRaised) {
        this.handRaised = handRaised;
    }

    public boolean isMicOn() {
        return micOn;
    }

    public void setMicOn(boolean micOn) {
        this.micOn = micOn;
    }

    public boolean isCameraOn() {
        return cameraOn;
    }

    public void setCameraOn(boolean cameraOn) {
        this.cameraOn = cameraOn;
    }
}
