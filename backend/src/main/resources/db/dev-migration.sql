-- Nâng cấp schema cho database H2 dev đã có dữ liệu từ phiên bản trước.
-- Chạy trước khi Hibernate ddl-auto=update (xem application-dev.yml).
-- Mọi câu lệnh đều idempotent: database mới chưa có bảng thì bỏ qua và để Hibernate tạo.
-- Khi triển khai production (PostgreSQL) nên thay bằng Flyway với migration có version.

ALTER TABLE IF EXISTS classes ADD COLUMN IF NOT EXISTS org_id BIGINT;
ALTER TABLE IF EXISTS classes ADD COLUMN IF NOT EXISTS course_id BIGINT;
ALTER TABLE IF EXISTS classes ADD COLUMN IF NOT EXISTS mode VARCHAR(20) DEFAULT 'ONLINE' NOT NULL;
ALTER TABLE IF EXISTS classes ADD COLUMN IF NOT EXISTS starts_on DATE;

ALTER TABLE IF EXISTS assignments ADD COLUMN IF NOT EXISTS max_score DOUBLE PRECISION DEFAULT 10 NOT NULL;
ALTER TABLE IF EXISTS assignments ADD COLUMN IF NOT EXISTS grades_published BOOLEAN DEFAULT FALSE NOT NULL;

ALTER TABLE IF EXISTS submissions ADD COLUMN IF NOT EXISTS late BOOLEAN DEFAULT FALSE NOT NULL;

ALTER TABLE IF EXISTS attendances ADD COLUMN IF NOT EXISTS attendance_status VARCHAR(20) DEFAULT 'PRESENT' NOT NULL;
ALTER TABLE IF EXISTS attendances ADD COLUMN IF NOT EXISTS duration_seconds BIGINT DEFAULT 0 NOT NULL;
ALTER TABLE IF EXISTS attendances ADD COLUMN IF NOT EXISTS last_joined_at TIMESTAMP;

-- Thêm trạng thái CANCELLED cho buổi học: đổi enum cũ sang varchar để nhận giá trị mới.
ALTER TABLE IF EXISTS sessions ALTER COLUMN status SET DATA TYPE VARCHAR(20);

ALTER TABLE IF EXISTS consents ADD CONSTRAINT IF NOT EXISTS uk_consents_user_session_purpose
    UNIQUE (user_id, session_id, purpose);

-- P0 v1.2: ngày sinh người dùng (FR-ORG-12).
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS date_of_birth DATE;

-- P0 v1.2: cờ vận hành của tổ chức (FR-ORG-11) + đặt mặc định cho hàng cũ.
ALTER TABLE IF EXISTS organizations ADD COLUMN IF NOT EXISTS timezone VARCHAR(50);
ALTER TABLE IF EXISTS organizations ADD COLUMN IF NOT EXISTS allow_recording BOOLEAN;
ALTER TABLE IF EXISTS organizations ADD COLUMN IF NOT EXISTS allow_ai BOOLEAN;
ALTER TABLE IF EXISTS organizations ADD COLUMN IF NOT EXISTS recording_retention_days INT;
UPDATE organizations SET timezone = 'Asia/Ho_Chi_Minh' WHERE timezone IS NULL;
UPDATE organizations SET allow_recording = TRUE WHERE allow_recording IS NULL;
UPDATE organizations SET allow_ai = TRUE WHERE allow_ai IS NULL;
UPDATE organizations SET recording_retention_days = 365 WHERE recording_retention_days IS NULL;

-- P0 v1.2: đồng thuận người giám hộ theo tổ chức (FR-ORG-10) + backfill trạng thái cho consent cũ.
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS org_id BIGINT;
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS given_by VARCHAR(20);
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS guardian_name VARCHAR(150);
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS guardian_relation VARCHAR(80);
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS guardian_contact VARCHAR(150);
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS guardian_user_id BIGINT;
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS child_assent BOOLEAN;
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS evidence_file_key VARCHAR(500);
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS policy_version VARCHAR(20);
ALTER TABLE IF EXISTS consents ADD COLUMN IF NOT EXISTS status VARCHAR(20);
UPDATE consents SET status = CASE WHEN granted THEN 'VALID' ELSE 'WITHDRAWN' END,
    given_by = 'SELF', child_assent = FALSE, policy_version = '1.0'
WHERE status IS NULL;

-- v1.2 Full Foundation: kiểm toán JSON diff + IP (FR-ADM-04)
ALTER TABLE IF EXISTS audit_logs ADD COLUMN IF NOT EXISTS organization_id BIGINT;
ALTER TABLE IF EXISTS audit_logs ADD COLUMN IF NOT EXISTS old_value TEXT;
ALTER TABLE IF EXISTS audit_logs ADD COLUMN IF NOT EXISTS new_value TEXT;
ALTER TABLE IF EXISTS audit_logs ADD COLUMN IF NOT EXISTS ip_address VARCHAR(64);

-- v1.2 Hồ sơ cá nhân & ảnh đại diện (FR-ORG-01/04)
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS phone VARCHAR(30);
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS bio TEXT;
ALTER TABLE IF EXISTS users ADD COLUMN IF NOT EXISTS avatar_key VARCHAR(500);

-- v1.2 Kho tài liệu nhị phân (FR-LMS-01)
ALTER TABLE IF EXISTS materials ADD COLUMN IF NOT EXISTS storage_key VARCHAR(500);
ALTER TABLE IF EXISTS materials ADD COLUMN IF NOT EXISTS content_type VARCHAR(150);
ALTER TABLE IF EXISTS materials ADD COLUMN IF NOT EXISTS folder_path VARCHAR(300);
ALTER TABLE IF EXISTS materials ADD COLUMN IF NOT EXISTS class_id BIGINT;
ALTER TABLE IF EXISTS materials ADD COLUMN IF NOT EXISTS organization_id BIGINT;

-- v1.2 Đính kèm bài tập & bài nộp nhị phân (FR-LMS-02/03)
ALTER TABLE IF EXISTS assignments ADD COLUMN IF NOT EXISTS attachment_key VARCHAR(500);
ALTER TABLE IF EXISTS assignments ADD COLUMN IF NOT EXISTS attachment_name VARCHAR(255);
ALTER TABLE IF EXISTS assignments ADD COLUMN IF NOT EXISTS closed BOOLEAN DEFAULT FALSE NOT NULL;

ALTER TABLE IF EXISTS submissions ADD COLUMN IF NOT EXISTS file_key VARCHAR(500);
ALTER TABLE IF EXISTS submissions ADD COLUMN IF NOT EXISTS file_name VARCHAR(255);
ALTER TABLE IF EXISTS submissions ADD COLUMN IF NOT EXISTS file_size_bytes BIGINT;
ALTER TABLE IF EXISTS submissions ADD COLUMN IF NOT EXISTS content_type VARCHAR(150);

-- v1.2 Môn học / Khóa học & Poll đáp án đúng (FR-ACA-01/02, FR-BOARD-05)
ALTER TABLE IF EXISTS courses ADD COLUMN IF NOT EXISTS subject_id BIGINT;
ALTER TABLE IF EXISTS courses ADD COLUMN IF NOT EXISTS code VARCHAR(50);
ALTER TABLE IF EXISTS courses ADD COLUMN IF NOT EXISTS status VARCHAR(20) DEFAULT 'ACTIVE';
ALTER TABLE IF EXISTS courses ALTER COLUMN status SET DATA TYPE VARCHAR(20);

ALTER TABLE IF EXISTS polls ADD COLUMN IF NOT EXISTS correct_option_index INT;

-- P0 v1.2: Ghi hình buổi học qua Agora (FR-LIVE-01, BR-10)
ALTER TABLE IF EXISTS sessions ADD COLUMN IF NOT EXISTS agora_channel_name VARCHAR(100);
ALTER TABLE IF EXISTS sessions ADD COLUMN IF NOT EXISTS recording_id VARCHAR(120);
ALTER TABLE IF EXISTS sessions ADD COLUMN IF NOT EXISTS recording_resource_id VARCHAR(255);
ALTER TABLE IF EXISTS sessions ADD COLUMN IF NOT EXISTS recording_status VARCHAR(30);
