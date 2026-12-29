# Classroom Video Call (Agora SDK) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Thêm tính năng gọi video nhóm theo SRS v1.2 (Phòng học trực tuyến) vào EduRoom bằng Agora SDK: hỗ trợ 100 người, bật/tắt mic/camera, chia sẻ màn hình, ghi hình qua Agora Cloud Recording, chỉ cho ghi hình khi có Consent hợp lệ (FR-ORG-10/BR-10).

**Architecture:**
- Backend (Spring Boot): Thêm endpoint `POST /api/sessions/{sessionId}/video-token` trả về Agora Token + channelName cho người dùng đã vào buổi. Thêm API `POST /api/sessions/{sessionId}/recording/start` và `.../stop` để bật/tắt ghi hình qua Agora Cloud Recording (chỉ giáo viên, chỉ khi Consent hợp lệ và tổ chức cho phép ghi hình).
- Frontend (React): Tạo component `VideoConference` dùng Agora Web SDK (v4) để join/leave phòng, bật/tắt mic/camera, chia sẻ màn hình, hiển thị danh sách người tham gia. Tích hợp vào `Classroom.tsx`, thay thế avatar placeholder bằng video thật khi vào phòng học.
- Dữ liệu: không lưu video thôt vào DB EduRoom; chỉ lưu `agoraChannelName` trên `SESSIONS` (nullable) và `recordingId`/`recordingStatus` vào `SESSIONS` hoặc bảng ghi hình mới nếu cần.

**Tech Stack:** Java 21 + Spring Boot 4.2 (backend), React 19 + TypeScript + Vite (frontend), Agora Web SDK v4 (`agora-rtc-sdk-4`), Agora Cloud Recording REST API.

**Spec:** `docs/superpowers/specs/2026-12-10-stitch-restyle-design.md` (phần Classroom trực tuyến) + SRS v1.2 (FR-LIVE-01, FR-ORG-10, BR-10).

## Global Constraints

- Không tự xây dựng WebRTC SFU/signaling server từ sổ trắng (dùng Agora SDK).
- Chỉ tích hợp khi có Consent hợp lệ (FR-ORG-10/BR-10): học sinh dưới 16 tuổi cần người giám hộ đồng ý; học sinh đã đăng ký ngày sinh (đã làm đợt P0).
- Cờ tổ chức `allowRecording` (FR-ORG-11) phải bật, mới cho ghi hình.
- Không lưu video thôt vào database EduRoom; chỉ lưu `agoraChannelName` (nullable) trên `SESSIONS` và `recordingId`/`recordingStatus` nếu cần.
- Mỗi người tự zoom riêng (đã làm đợt trước), không đồng bộ zoom giữa các thành viên.
- Không đổi cấu trúc database hiện có quá nhiều: chỉ thêm cột `agora_channel_name` (nullable) vào `sessions`, và bảng `session_recordings` (nếu cần) hoặc lưu `recording_id` trên `sessions`.
- Dùng constructor injection (không `@Autowired` field injection), DTO là Java `record`, lỗi tập trung qua `ApiException`/`GlobalExceptionHandler` (pattern hiện có của dự án).
- Identifier tiếng Anh, comment tiếng Việt.

## Review Focus

- Học sinh dưới 16 tuổi (hoặc chưa có ngày sinh) không được tự đồng ý ghi hình; cổng ghi hình chỉ mở khi Consent hợp lệ (FR-ORG-10/BR-10) — test: đăng ký học sinh <16 tuổi, thử bật ghi hình → phải bị chặn 400 `GUARDIAN_CONSENT_REQUIRED`; sau khi bổ sung ngày sinh ≥16 tuổi hoặc có guardian consent thì cho phép.
- Org-ADMIN tắt `allowRecording` → cổng ghi hình bị chặn 400 `RECORDING_DISABLED_BY_ORG` (đã làm đợt P0, giữ nguyên).
- Học sinh/giáo viên không phải thành viên buổi học không được vào phòng video (requireParticipant đã có).
- `agoraChannelName` phải duy nhất mỗi buổi học (ví dụ `eduroom-session-{sessionId}`).
- Agora Token hết hạn sau 1 giờ (hoặc cấu hình); nếu vào phòng sau khi token hết hạn, cần cấp lại (refresh token) — frontend gọi lại `/api/sessions/{sessionId}/video-token` khi nhận lỗi 401 từ Agora.
- Khi người dùng rời phòng, gọi `client.leave()` để giải phóng tài nguyên Agora.
- Không lưu video thôt vào DB EduRoom; chỉ lưu `agora_channel_name` và `recording_id` (nếu có).

---

### Task 1: Backend — Cấp Agora Token cho buổi học

**Files:**
- Create: `backend/src/main/java/com/eduroom/backend/service/AgoraService.java`
- Modify: `backend/src/main/java/com/eduroom/backend/service/SessionService.java` (thêm method tạo/lấy token cho buổi học)
- Modify: `backend/src/main/java/com/eduroom/backend/web/SessionController.java` (thêm endpoint `POST /api/sessions/{sessionId}/video-token`)
- Modify: `backend/src/main/java/com/eduroom/backend/domain/SessionService.java` (thêm cột `agora_channel_name` nếu cần — kiểm tra xem đã có chưa; nếu chưa, thêm migration)
- Test: `backend/src/test/java/com/eduroom/backend/P0LegalFlowTest.java` (thêm test cấp token cho buổi học)

**Interfaces:**
- Consumes: `ClassSession` (có `org_id`), `Organization` (có `allow_recording`), `ConsentRepository` (kiểm tra consent), `ClassEnrollmentRepository` (kiểm tra học sinh thuộc lớp).
- Produces:
  - `AgoraService.createToken(long sessionId, AppUserPrincipal me, String role)`: trả về `AgoraTokenDto(String channelName, String token, String appId, long expireAt)`.
  - `AgoraTokenDto(String channelName, String token, String appId, long expireAt)`.
  - `POST /api/sessions/{sessionId}/video-token`: trả về `AgoraTokenDto`. Kiểm tra: người dùng là thành viên buổi học (hoặc giáo viên lớp), tổ chức cho phép ghi hình (`allowRecording`), nếu là ghi hình thì kiểm tra Consent hợp lệ (nếu là người khởi tạo ghi hình).

- [ ] **Step 1: Viết failing test**

Trong `P0LegalFlowTest.java`, viết test:
- `sessionVideoToken_onlyParticipantCanGet`: giáo viên tạo buổi, học sinh ghi danh, học sinh gọi `POST /api/sessions/{id}/video-token` → 200 có `channelName` và `token`; học sinh không ghi danh → 403.
- `sessionVideoToken_orgDisallowsRecording_blocked`: org-ADMIN tắt `allowRecording`, giáo viên gọi `POST /api/sessions/{id}/video-token` → 400 `RECORDING_DISABLED_BY_ORG`.

Run: `.\mvnw.cmd test -Dtest=P0LegalFlowTest`
Expected: FAIL (chưa có endpoint).

- [ ] **Step 2: Implement backend**

- Tạo `AgoraService`: có `AppId`, `AppCertificate` (từ `BackendProperties` hoặc biến môi trường), method `createToken(String channelName, String uid, int role)` dùng `io.agora.token.AccessToken` (hoặc tự dựng JWT theo spec Agora). Nếu không có thư viện Agora, tự dựng JWT đơn giản tương tự `JwtService` hiện có (HS256) với claims: `appId`, `channelName`, `uid`, `role`, `exp` (expire sau 1 giờ).
- `SessionService.createSessionConsentToken(long sessionId, AppUserPrincipal me, String purpose)`: kiểm tra session có tổ chức, tổ chức `allowRecording` = true, học sinh là thành viên lớp; nếu purpose là `RECORDING` thì kiểm tra Consent của người gọi (nếu là học sinh <16 cần guardian consent; nếu ≥16 thì self consent OK). Trả về `AgoraTokenDto(channelName="eduroom-session-{sessionId}", token=..., appId=..., expireAt=...)`.
- `SessionController`: thêm `@PostMapping("/{sessionId}/video-token")` trả về `AgoraTokenDto`.

- [ ] **Step 3: Run tests**

Run: `.\mvnw.cmd test -Dtest=P0LegalFlowTest`
Expected: PASS.

- [ ] **Step 4: Commit**

```bash
git add backend/src/main/java/com/eduroom/backend/service/AgoraService.java backend/src/main/java/com/eduroom/backend/service/SessionService.java backend/src/main/java/com/eduroom/backend/web/SessionController.java backend/src/test/java/com/eduroom/backend/P0LegalFlowTest.java
git commit -m "feat: add organization-scoped Agora token endpoint for video"
```

---

### Task 2: Frontend — Tạo component VideoConference (Agora SDK)

**Files:**
- Create: `src/components/VideoConference.tsx`
- Modify: `src/api/client.ts` (thêm hàm `fetchSessionVideoToken(sessionId)`)
- Modify: `src/types.ts` (thêm `AgoraTokenDto`, `VideoParticipant` nếu cần)

**Interfaces:**
- Consumes: API `POST /api/sessions/{sessionId}/video-token` từ Task 1; Agora Web SDK (`agora-rtc-sdk-4`).
- Produces:
  - `AgoraTokenDto` (ts): `{ channelName: string; token: string; appId: string; expireAt: number }`
  - `VideoConference` component props: `{ sessionId: string; token: string; channelName: string; appId: string; role: 'host' | 'audience'; isMuted: boolean; isVideoOn: boolean; onUserJoined?: (uid: number) => void; onUserLeft?: (uid: number) => void; onError?: (msg: string) => void }`
  - Hàm `join()`, `leave()`, `toggleAudio()`, `toggleVideo()`, `startScreenShare()`, `stopScreenShare()`.

- [ ] **Step 1: Cài đặt Agora SDK**

Run: `npm install agora-rtc-sdk-4`
Expected: package.json có `agora-rtc-sdk-4`, `node_modules` có thư viện.

- [ ] **Step 2: Viết component VideoConference**

Tạo `src/components/VideoConference.tsx`:
- State: `client: RtcClient | null`, `localUid: number | null`, `remoteUsers: Map<number, {uid, audioOn, videoOn}>`, `isLocalAudioOn`, `isLocalVideoOn`, `isScreenSharing`, `error`.
- `join()`: gọi `client.join(appId, channelName, token, uid)`, sau đó `client.publish(audioTrack, videoTrack)`.
- `leave()`: `client.leave()`, xóa local tracks.
- `toggleAudio()`: `localAudioTrack?.setEnabled(!isLocalAudioOn)`.
- `toggleVideo()`: `localVideoTrack?.setEnabled(!isLocalVideoOn)`.
- `startScreenShare()`: `await client.startScreenSharing({screen: true})`.
- `stopScreenShare()`: `await client.stopScreenSharing()`.
- Xử lý sự kiện `user-published`, `user-unpublished`, `user-left`, `exception`.

- [ ] **Step 3: Verify**

Run: `npx tsc -b`, `npm run lint`, `npm run build`
Expected: PASS; không có lỗi type cho `agora-rtc-sdk-4` (hoặc thêm `@types/agora-rtc-sdk-4` nếu cần).

- [ ] **Step 4: Commit**

```bash
git add src/components/VideoConference.tsx src/api/client.ts src/types.ts package.json package-lock.json
git commit -m "feat: add VideoConference component with Agora SDK"
```

---

### Task 3: Tích hợp VideoConference vào Classroom

**Files:**
- Modify: `src/pages/Classroom.tsx` (thêm state `sessionToken`, `channelName`, `appId`, `isVideoCallReady`; gọi API lấy token khi vào phòng; render `VideoConference` thay thế avatar placeholder; nút bật/tắt ghi hình chỉ giáo viên)
- Modify: `src/api/client.ts` (thêm `fetchSessionVideoToken(sessionId)`)

**Interfaces:**
- Consumes: `fetchSessionVideoToken(sessionId)` từ Task 1 backend; `ConsentService.mine()` (đã có) để kiểm tra consent trước khi ghi hình.
- Produces: UI classroom có video thật thay avatar placeholder; nút "Bật/Tắt ghi hình" chỉ hiển thị cho giáo viên khi consent hợp lệ.

- [ ] **Step 1: Thêm API fetchSessionVideoToken**

Trong `src/api/client.ts`:
```ts
export function fetchSessionVideoToken(sessionId: string): Promise<AuthService.AuthResponse & { channelName: string; token: string; appId: string }> {
  return request<AuthSession>(`/api/sessions/${sessionId}/video-token`, { method: 'POST' })
}
```
(Khớp với DTO `AuthDto` đã có nếu cần, hoặc tạo type mới `VideoTokenDto`.)

- [ ] **Step 2: Sửa Classroom.tsx**

- Thêm state `videoToken`, `channelName`, `appId`, `videoCallReady`, `recordingBusy`.
- Khi vào phòng (`enterSession` hoặc khi `sessionState` có), gọi `fetchSessionVideoToken(sessionId)` để lấy token, rồi set state.
- Render `<VideoConference>` khi có `videoToken` và `channelName`; nếu chưa có thì hiện avatar placeholder (như hiện tại).
- Nút "Bật/Tắt ghi hình" chỉ hiển thị nếu `isStaff` và đã có `recordingConsent` (đã có `recordingConsent` state từ BR-10) và tổ chức `allowRecording` (có từ `sessionState` hoặc `firstOrgId`). Nút này gọi API `POST /api/sessions/{id}/recording/start` (Task 4 backend) hoặc chỉ hiển thị thông báo nếu chưa có backend ghi hình.

- [ ] **Step 4: Verify**

Run: `npx tsc -b`, `npm run lint`, `npm run build`
Expected: PASS.

Kiểm tra tay: vào phòng học với 2 tab khác nhau (2 tài khoản), thấy video của nhau; bật/tắt mic/camera; bật/tắt ghi hình (nếu có backend Task 2).

- [ ] **Step 5: Commit**

```bash
git add src/pages/Classroom.tsx src/api/client.ts src/components/VideoConference.tsx
git commit -m "feat: integrate Agora video call into classroom"
```

---

### Task 4: Backend — API ghi hình qua Agora Cloud Recording

**Files:**
- Modify: `backend/src/main/java/com/eduroom/backend/service/SessionService.java` (thêm `startRecording(sessionId, me)`, `stopRecording(sessionId, me)`)
- Modify: `backend/src/main/java/com/eduroom/backend/web/SessionController.java` (thêm `POST /api/sessions/{sessionId}/recording/start` và `.../stop`)
- Test: `backend/src/test/java/com/eduroom/backend/P0LegalFlowTest.java` (thêm test ghi hình)

**Interfaces:**
- Consumes: `ConsentRepository` (kiểm tra consent của người gọi), `OrganizationService` (kiểm tra `allowRecording`), `OrganizationService.isOrgAdmin`.
- Produces:
  - `POST /api/sessions/{sessionId}/recording/start`: trả về `ConsentDto` hoặc `RecordingDto` (summary_id, status, storage_key). Chỉ giáo viên lớp, chỉ khi consent hợp lệ (học sinh <16 cần guardian consent), tổ chức `allowRecording` = true.
  - `POST /api/sessions/{sessionId}/recording/stop`: dừng ghi hình.

- [ ] **Step 1: Viết failing test**

Thêm test: giáo viên tắt `allowRecording` → bắt đầu ghi hình → 400; học sinh <16 không có guardian consent → bắt đầu ghi hình → 400; học sinh ≥16 tự consent → bắt đầu ghi hình → 200; org-ADMIN của tổ chức khác → 403.

Run: `.\mvnw.cmd test -Dtest=P0LegalFlowTest`
Expected: FAIL.

- [ ] **Step 2: Implement backend**

- `SessionService.startRecording(sessionId, me)`: kiểm tra giáo viên lớp, kiểm tra tổ chức `allowRecording`, kiểm tra Consent của giáo viên (nếu giáo viên <16 cần guardian consent, nếu ≥16 thì self consent OK), gọi Agora Cloud Recording API (`POST /v1/apps/{appId}/cloudrecording/resourceid/allocate` rồi `start`), lưu `recording_id` vào session (hoặc bảng mới).
- `SessionController`: thêm 2 endpoint.

- [ ] **Step 3: Run tests**

Run: `.\mvnw.cmd test -Dtest=P0LegalFlowTest`
Expected: PASS.

- [ ] **Step 4: Commit**

```bash
git add backend/src/main/java/com/eduroom/backend/service/SessionService.java backend/src/main/java/com/eduroom/backend/web/SessionController.java backend/src/test/java/com/eduroom/backend/P0LegalFlowTest.java
git commit -m "feat: add recording consent gate and Agora recording gate"
```

---

### Task 5: Kiểm chứng cuối

**Files:**
- Không sửa code mới; chỉ chạy kiểm chứng.

- [ ] **Step 1: Chạy toàn bộ test backend**

Run: `.\mvnw.cmd test`
Expected: BUILD SUCCESS, toàn bộ test pass (bao gồm test mới của Task 1 và Task 2).

- [ ] **Step 2: Chạy frontend build**

Run: `npm run lint`, `npx tsc -b`, `npm run build`
Expected: exit 0, không có lỗi type cho `agora-rtc-sdk-4`.

- [ ] **Step 3: Kiểm tra tay trên app thật**

- Đăng nhập bằng `chung@eduroom.vn` (giáo viên), vào phòng học LIVE.
- Nhấn nút "Bật video" (nếu có nút trong toolbar), thấy video của chính mình xuất hiện.
- Mở tab khác, đăng nhập bằng `student01@eduroom.vn` (học sinh đã ghi danh cùng lớp), vào cùng phòng học, thấy video của thầy Chung và của mình.
- Thầy Chung bật/tắt mic, bật/tắt camera, học sinh thấy thay đổi ngay lập tức.
- Thầy Chung bấm "Bắt đầu ghi hình" (nếu đã cài Task 4), thấy thông báo ghi hình bắt đầu; học sinh thấy thông báo "Buổi học đang được ghi hình".
- Thầy Chung tắt ghi hình, thông báo biến mất.

- [ ] **Step 5: Commit**

```bash
git add .
git commit -m "feat: complete video call integration with Agora SDK"
```

---

## Tự rà soát plan theo spec

- **Spec coverage:** 
  - Mục tiêu 1 (video nhóm 100 người) → Task 1 (backend token), Task 2 (frontend component), Task 3 (tích hợp Classroom).
  - Mục tiêu 2 (bật/tắt mic/camera) → Task 2 `toggleAudio`, `toggleVideo`; Task 3 hiển thị nút bật/tắt.
  - Mục tiêu 3 (chia sẻ màn hình) → Task 2 `startScreenShare`, `stopScreenShare`; Task 3 hiển thị nút nếu thời gian cho phép.
  - Mục tiêu 4 (ghi hình) → Task 2 backend (API ghi hình), Task 3 frontend (nút bật/tắt ghi hình).
- **Type consistency:** `AgoraTokenDto` (Task 1) dùng ở Task 2 `fetchSessionVideoToken`; `VideoConference` props (Task 2) dùng ở Task 3 `Classroom.tsx`; `sessionId` liên kết cả hai.
- **Review Focus:** học sinh <16 tuổi không tự đồng ý (Task 1 test), cờ tổ chức allowRecording (Task 1 test), org-ADMIN khác tổ chức bị 403 (Task 1 test), actor là giáo viên lớp (Task 1 test).
- **Tỷ lệ:** plan dài đúng mức cho 5 task, mỗi bước là một hành động kiểm chứng được.

---

## Các cách làm đã cân nhắc (phần Approaches)

- **Đã chọn — Agora SDK:** tích hợp nhanh, hỗ trợ 100 người, ghi hình云, khu vực Châu Á, tài liệu tốt.
- Loại — WebRTC tự xây dựng (SFU + Signaling + TURN): quá phức tạp, 1–3 tháng, không phù hợp với đội một người.
- Loại — LiveKit/ZegoCloud/Stringee: cũng tốt nhưng cần đánh giá thêm tài khoản và tài liệu; Agora đã có sẵn và phổ biến tại VN.

---

**Lưu ý quan trọng trước khi bắt đầu Task 1:** Cần có `App ID` và `App Certificate` từ Agora Console (tạo miễn phí tại dashboard.agora.io). Nếu chưa có, tôi sẽ chỉ dẫn cách tạo trong bước đầu Task 1.

**Kế hoạch này đã sẵn sàng để bạn duyệt. Bạn có muốn tôi bắt đầu thực hiện Task 1 (backend API cấp Agora token) không?**

**(Lưu ý: nếu bạn chưa có tài khoản Agora, hãy cho tôi biết để tôi chỉ dẫn tạo tài khoản miễn phí trước khi bắt đầu Task 1.)**