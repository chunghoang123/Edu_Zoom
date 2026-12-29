# EduZoom Desktop Helper (Windows · Phong cách ppInk)

Công cụ vẽ nổi kiểu **ppInk** dành cho EduRoom trên Windows:
- **Vẽ / Highlight trong suốt thật (32-bit ARGB `UpdateLayeredWindow`)** đè trực tiếp lên mọi cửa sổ Desktop (Chrome, Word, PowerPoint, PDF, VS Code…).
- **Đồng bộ thời gian thực** qua WebSocket `/ws/classroom` sang màn hình học sinh.
- **Không bao giờ bị kẹt màn hình hay treo tiến trình**: có đủ nút thoát đỏ **`✕ Thoát`**, chuột phải / `Esc` để về chuột thường, `Ctrl+Shift+X` thoát khẩn cấp, và cổng đơn tiến trình `127.0.0.1:18765`.

## Cài giao thức tự bật khi Share màn hình (chạy 1 lần)
```powershell
cd "C:\Users\chung\OneDrive\Desktop\dự án\Project-Individual\Edu_Room\desktop-helper"
.\register-protocol.ps1
```

## Chạy thủ công (nếu muốn mở độc lập)
```powershell
cd "C:\Users\chung\OneDrive\Desktop\dự án\Project-Individual\Edu_Room\desktop-helper"
.\run-helper.ps1 -SessionId 1 -Email chung@eduroom.vn
```

## Đóng nhanh từ dòng lệnh (nếu cần)
```powershell
cd "C:\Users\chung\OneDrive\Desktop\dự án\Project-Individual\Edu_Room\desktop-helper"
.\stop-helper.ps1
```

## Phím tắt & Thao tác nhanh (giống ppInk)
| Thao tác | Tác dụng |
|---|---|
| **Kéo chuột trái** (khi đèn xanh `ĐANG VẼ`) | Vẽ Bút / Highlight / Mũi tên / Khung / Tẩy / Laser lên màn hình |
| **`↩ Trước`** (hoặc **`Ctrl + Z`** khi đang vẽ) | Lùi về bước vẽ trước (khôi phục cả nét vừa xóa) |
| **`↪ Sau`** (hoặc **`Ctrl + Y`** khi đang vẽ) | Tiến tới bước vẽ tiếp theo |
| **`▶ Replay`** | Phát lại tự động từng nét vẽ từ đầu đến cuối, đồng bộ sang học sinh |
| **Click Chuột Phải** hoặc nhấn **`Esc`** | Thoát chế độ vẽ, trả về **Chuột thường** ngay lập tức |
| **`Ctrl + Shift + D`** | Bật / tắt nhanh giữa **Chuột thường** và công cụ vẽ gần nhất |
| **Nút đỏ `✕ Thoát`** (hoặc **`Ctrl + Shift + X`**) | Đóng và thoát hẳn ứng dụng ngay lập tức |
| **Nút `🎮 ĐK: BẬT/TẮT`** (hoặc **`Ctrl + Shift + Q`**) | Học sinh bật/tắt quyền cho giáo viên điều khiển chuột & bàn phím |
| **Nút `🖊️ Bút Desktop` / `🖥️ Tool Desktop` / `⬇️ Tải .exe`** | Mở hoặc tải `EduZoomHelper.exe` độc lập (không cần Python) ngay từ trình duyệt |

## Đóng gói lại `public/EduZoomHelper.exe`
```powershell
.\build-exe.ps1
```
