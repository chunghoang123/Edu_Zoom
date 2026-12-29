package com.eduroom.backend.realtime;

import com.eduroom.backend.common.BaseEntity;
import com.eduroom.backend.domain.ClassSession;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/** Trạng thái bảng trắng (whiteboard) gắn với một buổi học trực tuyến. */
@Entity
@Table(name = "whiteboard_states")
public class WhiteboardState extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false, unique = true)
    private ClassSession session;

    @Column(name = "pages_json", columnDefinition = "TEXT", nullable = false)
    private String pagesJson = "[]";

    @Column(name = "current_page", nullable = false)
    private int currentPage = 0;

    @Column(name = "allow_student_draw", nullable = false)
    private boolean allowStudentDraw = false;

    @Column(name = "allowed_student_ids_json", columnDefinition = "TEXT")
    private String allowedStudentIdsJson = "[]";

    @Column(name = "snapshot_key", length = 500)
    private String snapshotKey;

    public WhiteboardState() {
    }

    public ClassSession getSession() {
        return session;
    }

    public void setSession(ClassSession session) {
        this.session = session;
    }

    public String getPagesJson() {
        return pagesJson;
    }

    public void setPagesJson(String pagesJson) {
        this.pagesJson = pagesJson;
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public void setCurrentPage(int currentPage) {
        this.currentPage = currentPage;
    }

    public boolean isAllowStudentDraw() {
        return allowStudentDraw;
    }

    public void setAllowStudentDraw(boolean allowStudentDraw) {
        this.allowStudentDraw = allowStudentDraw;
    }

    public String getAllowedStudentIdsJson() {
        return allowedStudentIdsJson;
    }

    public void setAllowedStudentIdsJson(String allowedStudentIdsJson) {
        this.allowedStudentIdsJson = allowedStudentIdsJson;
    }

    public String getSnapshotKey() {
        return snapshotKey;
    }

    public void setSnapshotKey(String snapshotKey) {
        this.snapshotKey = snapshotKey;
    }
}
