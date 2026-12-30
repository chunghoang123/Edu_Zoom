"""
EduZoom Desktop Helper — ppInk-style Floating Screen Annotator (Windows)
------------------------------------------------------------------------
Kiến trúc Win32 chuẩn (UpdateLayeredWindow 32-bit per-pixel ARGB + Pillow):
- Vẽ mượt trực tiếp lên toàn bộ màn hình Desktop (Chrome, Word, PDF, PPT, VS Code...).
- Highlight dạ quang trong suốt thật (alpha blending mượt, không sọc caro).
- Chuyển tức thì giữa chế độ Vẽ và Chuột thường:
    + Phím Esc hoặc Click Chuột Phải bất kỳ đâu -> về Chuột thường ngay lập tức.
    + Ctrl + Shift + D -> bật/tắt nhanh chế độ Vẽ.
- Tắt / Thoát hẳn cực dễ, không bao giờ bị kẹt:
    + Nút đỏ [✕ Thoát] ngay trên thanh công cụ nổi.
    + Phím nóng toàn cục Ctrl + Shift + X để thoát ngay từ mọi nơi.
    + Tự động đóng khi giáo viên bấm Dừng chia sẻ màn hình trên EduRoom.
- Chống chạy trùng nhiều tiến trình qua cổng điều khiển nội bộ 127.0.0.1:18765.
"""

from __future__ import annotations

import argparse
import ctypes
import ctypes.wintypes as wt
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import math
import os
import queue
import ssl
import sys
import threading
import time
import tkinter as tk
from tkinter import messagebox
import urllib.error
import urllib.request
from urllib.parse import parse_qs, urlparse
import winreg

from PIL import Image, ImageDraw
import websocket

# ---------------------------------------------------------------------------
# Bật Per-Monitor DPI Awareness để tọa độ chuột & nét vẽ khớp 1:1 trên Windows
# ---------------------------------------------------------------------------
try:
    ctypes.windll.shcore.SetProcessDpiAwareness(2)
except Exception:
    try:
        ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass

# ---------------------------------------------------------------------------
# Win32 Constants, Structs & Helpers
# ---------------------------------------------------------------------------
CONTROL_HOST = "127.0.0.1"
CONTROL_PORT = 18765
APP_VERSION = "2.2.1"

GWL_EXSTYLE = -20
WS_EX_LAYERED = 0x00080000
WS_EX_TRANSPARENT = 0x00000020
WS_EX_TOPMOST = 0x00000008
WS_EX_TOOLWINDOW = 0x00000080
WS_EX_NOACTIVATE = 0x08000000

GA_ROOT = 2
HWND_TOPMOST = -1
SWP_NOSIZE = 0x0001
SWP_NOMOVE = 0x0002
SWP_NOACTIVATE = 0x0010
SWP_FRAMECHANGED = 0x0020

ULW_ALPHA = 0x00000002
AC_SRC_OVER = 0x00
AC_SRC_ALPHA = 0x01

MOUSEEVENTF_LEFTDOWN = 0x0002
MOUSEEVENTF_LEFTUP = 0x0004
MOUSEEVENTF_RIGHTDOWN = 0x0008
MOUSEEVENTF_RIGHTUP = 0x0010
MOUSEEVENTF_MIDDLEDOWN = 0x0020
MOUSEEVENTF_MIDDLEUP = 0x0040
MOUSEEVENTF_WHEEL = 0x0800

KEYEVENTF_KEYUP = 0x0002
VK_ESCAPE = 0x1B
VK_CONTROL = 0x11
VK_SHIFT = 0x10
VK_D = 0x44
VK_Q = 0x51
VK_X = 0x58
VK_Y = 0x59
VK_Z = 0x5A

SPECIAL_KEYS = {
    "Enter": 0x0D,
    "Backspace": 0x08,
    "Tab": 0x09,
    "Escape": 0x1B,
    " ": 0x20,
    "ArrowLeft": 0x25,
    "ArrowUp": 0x26,
    "ArrowRight": 0x27,
    "ArrowDown": 0x28,
    "Delete": 0x2E,
    "Home": 0x24,
    "End": 0x23,
    "PageUp": 0x21,
    "PageDown": 0x22,
}

COLORS = [
    ("#ff4d4f", "Đỏ"),
    ("#facc15", "Vàng"),
    ("#22c55e", "Xanh lá"),
    ("#38bdf8", "Xanh dương"),
    ("#ffffff", "Trắng"),
]

WIDTH_PRESETS = [("S", 3), ("M", 5), ("L", 8)]


class POINT(ctypes.Structure):
    _fields_ = [("x", ctypes.c_long), ("y", ctypes.c_long)]


class SIZE(ctypes.Structure):
    _fields_ = [("cx", ctypes.c_long), ("cy", ctypes.c_long)]


class BLENDFUNCTION(ctypes.Structure):
    _fields_ = [
        ("BlendOp", ctypes.c_byte),
        ("BlendFlags", ctypes.c_byte),
        ("SourceConstantAlpha", ctypes.c_byte),
        ("AlphaFormat", ctypes.c_byte),
    ]


class BITMAPINFOHEADER(ctypes.Structure):
    _fields_ = [
        ("biSize", wt.DWORD),
        ("biWidth", ctypes.c_long),
        ("biHeight", ctypes.c_long),
        ("biPlanes", wt.WORD),
        ("biBitCount", wt.WORD),
        ("biCompression", wt.DWORD),
        ("biSizeImage", wt.DWORD),
        ("biXPelsPerMeter", ctypes.c_long),
        ("biYPelsPerMeter", ctypes.c_long),
        ("biClrUsed", wt.DWORD),
        ("biClrImportant", wt.DWORD),
    ]


class BITMAPINFO(ctypes.Structure):
    _fields_ = [("bmiHeader", BITMAPINFOHEADER), ("bmiColors", wt.DWORD * 3)]


user32 = ctypes.windll.user32
gdi32 = ctypes.windll.gdi32

user32.GetAncestor.argtypes = [wt.HWND, wt.UINT]
user32.GetAncestor.restype = wt.HWND
user32.SetWindowPos.argtypes = [wt.HWND, wt.HWND, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wt.UINT]
user32.SetWindowPos.restype = wt.BOOL


def hex_to_rgba(hex_color: str, alpha: int = 255) -> tuple[int, int, int, int]:
    h = hex_color.lstrip("#")
    if len(h) == 6:
        return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), alpha)
    return (255, 77, 79, alpha)


def get_root_hwnd(widget: tk.Misc) -> int:
    wid = widget.winfo_id()
    root_hwnd = user32.GetAncestor(wid, GA_ROOT)
    return int(root_hwnd or wid)


def apply_overlay_exstyle(hwnd: int, click_through: bool) -> None:
    style = user32.GetWindowLongW(hwnd, GWL_EXSTYLE)
    style |= WS_EX_LAYERED | WS_EX_TOPMOST | WS_EX_TOOLWINDOW
    if click_through:
        style |= WS_EX_TRANSPARENT | WS_EX_NOACTIVATE
    else:
        style &= ~(WS_EX_TRANSPARENT | WS_EX_NOACTIVATE)
    user32.SetWindowLongW(hwnd, GWL_EXSTYLE, style)
    user32.SetWindowPos(
        hwnd,
        HWND_TOPMOST,
        0,
        0,
        0,
        0,
        SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_FRAMECHANGED,
    )


def keep_hwnd_topmost(hwnd: int) -> None:
    if hwnd:
        user32.SetWindowPos(
            hwnd,
            HWND_TOPMOST,
            0,
            0,
            0,
            0,
            SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
        )


def execute_remote_control(event: dict, screen_w: int, screen_h: int) -> None:
    """Thực thi thao tác chuột/cuộn/phím từ giáo viên qua Win32 API."""
    kind = str(event.get("kind", ""))
    x_norm = event.get("x")
    y_norm = event.get("y")
    if isinstance(x_norm, (int, float)) and isinstance(y_norm, (int, float)):
        px = int(max(0.0, min(1.0, float(x_norm))) * screen_w)
        py = int(max(0.0, min(1.0, float(y_norm))) * screen_h)
        user32.SetCursorPos(px, py)

    if kind == "move":
        return

    button = str(event.get("button", "left"))
    if kind == "down":
        flag = {
            "left": MOUSEEVENTF_LEFTDOWN,
            "right": MOUSEEVENTF_RIGHTDOWN,
            "middle": MOUSEEVENTF_MIDDLEDOWN,
        }.get(button, MOUSEEVENTF_LEFTDOWN)
        user32.mouse_event(flag, 0, 0, 0, 0)
    elif kind == "up":
        flag = {
            "left": MOUSEEVENTF_LEFTUP,
            "right": MOUSEEVENTF_RIGHTUP,
            "middle": MOUSEEVENTF_MIDDLEUP,
        }.get(button, MOUSEEVENTF_LEFTUP)
        user32.mouse_event(flag, 0, 0, 0, 0)
    elif kind == "wheel":
        delta_y = float(event.get("deltaY", 0))
        wheel_delta = -120 if delta_y > 0 else 120
        user32.mouse_event(MOUSEEVENTF_WHEEL, 0, 0, wheel_delta, 0)
    elif kind == "key":
        key = str(event.get("key", ""))
        vk = SPECIAL_KEYS.get(key)
        if vk is not None:
            user32.keybd_event(vk, 0, 0, 0)
            user32.keybd_event(vk, 0, KEYEVENTF_KEYUP, 0)
        elif len(key) == 1:
            res = user32.VkKeyScanW(ord(key))
            if res != -1:
                vk_code = res & 0xFF
                shift = bool(res & 0x0100)
                if shift:
                    user32.keybd_event(VK_SHIFT, 0, 0, 0)
                user32.keybd_event(vk_code, 0, 0, 0)
                user32.keybd_event(vk_code, 0, KEYEVENTF_KEYUP, 0)
                if shift:
                    user32.keybd_event(VK_SHIFT, 0, KEYEVENTF_KEYUP, 0)


def register_eduzoom_protocol() -> None:
    """
    Tự động đăng ký giao thức eduzoom:// vào HKCU (không cần quyền Admin) ngay lần đầu mở
    EduZoomHelper.exe hoặc eduzoom_helper.py trên bất kỳ máy Windows nào.
    """
    try:
        if getattr(sys, "frozen", False):
            cmd = f'"{sys.executable}" --uri "%1"'
        else:
            py_dir = os.path.dirname(sys.executable)
            pythonw = os.path.join(py_dir, "pythonw.exe")
            runner = pythonw if os.path.exists(pythonw) else sys.executable
            script = os.path.abspath(__file__)
            cmd = f'"{runner}" "{script}" --uri "%1"'

        with winreg.CreateKey(winreg.HKEY_CURRENT_USER, r"Software\Classes\eduzoom") as key:
            winreg.SetValueEx(key, "", 0, winreg.REG_SZ, "URL:EduZoom Helper Protocol")
            winreg.SetValueEx(key, "URL Protocol", 0, winreg.REG_SZ, "")
        with winreg.CreateKey(
            winreg.HKEY_CURRENT_USER, r"Software\Classes\eduzoom\shell\open\command"
        ) as cmd_key:
            winreg.SetValueEx(cmd_key, "", 0, winreg.REG_SZ, cmd)
    except Exception:
        pass


def login_for_token(backend_url: str, email: str, password: str) -> str:
    url = backend_url.rstrip("/") + "/api/auth/login"
    body = json.dumps({"email": email, "password": password}).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    ctx = ssl._create_unverified_context() if url.lower().startswith("https://") else None
    with urllib.request.urlopen(req, timeout=10, context=ctx) as resp:
        data = json.loads(resp.read().decode("utf-8"))
        return str(data["accessToken"])


def build_ws_url(backend_url: str, session_id: int, token: str) -> str:
    parsed = urlparse(backend_url)
    scheme = "wss" if parsed.scheme == "https" else "ws"
    return f"{scheme}://{parsed.netloc}/ws/classroom?sessionId={session_id}&token={token}"


def get_running_version(timeout: float = 0.5) -> str | None:
    url = f"http://{CONTROL_HOST}:{CONTROL_PORT}/ping"
    try:
        with urllib.request.urlopen(url, timeout=timeout) as resp:
            if 200 <= resp.status < 300:
                data = json.loads(resp.read().decode("utf-8"))
                return str(data.get("version") or "1.0.0")
    except Exception:
        pass
    return None


def send_ipc_command(path: str, payload: dict | None = None, timeout: float = 0.8) -> bool:
    """Gửi lệnh tới tiến trình EduZoom Helper đang chạy (nếu có)."""
    url = f"http://{CONTROL_HOST}:{CONTROL_PORT}{path}"
    data = json.dumps(payload or {}).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=data,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return 200 <= resp.status < 300
    except Exception:
        return False


# ---------------------------------------------------------------------------
# GDI DIBSection Surface cho UpdateLayeredWindow (32-bit Premultiplied BGRA)
# ---------------------------------------------------------------------------
class LayeredSurface:
    def __init__(self, width: int, height: int) -> None:
        self.width = width
        self.height = height
        self.hdc_screen = user32.GetDC(0)
        self.hdc_mem = gdi32.CreateCompatibleDC(self.hdc_screen)

        bmi = BITMAPINFO()
        bmi.bmiHeader.biSize = ctypes.sizeof(BITMAPINFOHEADER)
        bmi.bmiHeader.biWidth = width
        bmi.bmiHeader.biHeight = -height  # top-down DIB
        bmi.bmiHeader.biPlanes = 1
        bmi.bmiHeader.biBitCount = 32
        bmi.bmiHeader.biCompression = 0

        self.ppv_bits = ctypes.c_void_p()
        self.hbmp = gdi32.CreateDIBSection(
            self.hdc_screen, ctypes.byref(bmi), 0, ctypes.byref(self.ppv_bits), None, 0
        )
        self.old_bmp = gdi32.SelectObject(self.hdc_mem, self.hbmp)
        self.pt_dst = POINT(0, 0)
        self.size = SIZE(width, height)
        self.pt_src = POINT(0, 0)
        self.blend = BLENDFUNCTION(AC_SRC_OVER, 0, 255, AC_SRC_ALPHA)

    def present(self, hwnd: int, rgba_image: Image.Image) -> None:
        raw_bgra = rgba_image.convert("RGBa").tobytes("raw", "BGRa")
        ctypes.memmove(self.ppv_bits, raw_bgra, len(raw_bgra))
        user32.UpdateLayeredWindow(
            hwnd,
            self.hdc_screen,
            ctypes.byref(self.pt_dst),
            ctypes.byref(self.size),
            self.hdc_mem,
            ctypes.byref(self.pt_src),
            0,
            ctypes.byref(self.blend),
            ULW_ALPHA,
        )

    def close(self) -> None:
        try:
            if self.old_bmp:
                gdi32.SelectObject(self.hdc_mem, self.old_bmp)
                self.old_bmp = None
            if self.hbmp:
                gdi32.DeleteObject(self.hbmp)
                self.hbmp = None
            if self.hdc_mem:
                gdi32.DeleteDC(self.hdc_mem)
                self.hdc_mem = None
            if self.hdc_screen:
                user32.ReleaseDC(0, self.hdc_screen)
                self.hdc_screen = None
        except Exception:
            pass


# ---------------------------------------------------------------------------
# Vẽ nét lên ảnh RGBA bằng Pillow
# ---------------------------------------------------------------------------
def draw_wide_polyline(
    draw: ImageDraw.ImageDraw,
    pts_px: list[tuple[float, float]],
    rgba: tuple[int, int, int, int],
    width: int,
) -> None:
    if not pts_px:
        return
    r = max(1.0, width / 2.0)
    if len(pts_px) == 1:
        x, y = pts_px[0]
        draw.ellipse((x - r, y - r, x + r, y + r), fill=rgba)
        return
    draw.line(pts_px, fill=rgba, width=width, joint="curve")
    for x, y in (pts_px[0], pts_px[-1]):
        draw.ellipse((x - r, y - r, x + r, y + r), fill=rgba)


def render_stroke_on_draw(
    draw: ImageDraw.ImageDraw,
    stroke: dict,
    w: int,
    h: int,
) -> None:
    pts = stroke.get("points") or []
    if not pts:
        return
    tool = str(stroke.get("tool", "pen"))
    color_hex = str(stroke.get("color", "#ff4d4f"))
    base_w = max(2, int(stroke.get("width", 5)))

    if tool == "highlight":
        rgba = hex_to_rgba(color_hex, alpha=110)
        width = max(16, base_w * 4)
    else:
        rgba = hex_to_rgba(color_hex, alpha=255)
        width = base_w

    x0 = float(pts[0]["x"]) * w
    y0 = float(pts[0]["y"]) * h
    x1 = float(pts[-1]["x"]) * w
    y1 = float(pts[-1]["y"]) * h

    if tool == "line":
        draw_wide_polyline(draw, [(x0, y0), (x1, y1)], rgba, width)
    elif tool == "arrow":
        draw_wide_polyline(draw, [(x0, y0), (x1, y1)], rgba, width)
        angle = math.atan2(y1 - y0, x1 - x0)
        head_len = max(16.0, width * 3.8)
        p_left = (
            x1 - head_len * math.cos(angle - math.pi / 6),
            y1 - head_len * math.sin(angle - math.pi / 6),
        )
        p_right = (
            x1 - head_len * math.cos(angle + math.pi / 6),
            y1 - head_len * math.sin(angle + math.pi / 6),
        )
        draw.polygon([(x1, y1), p_left, p_right], fill=rgba)
    elif tool == "rect":
        left, right = min(x0, x1), max(x0, x1)
        top, bottom = min(y0, y1), max(y0, y1)
        draw.rectangle((left, top, right, bottom), outline=rgba, width=width)
    elif tool == "ellipse":
        left, right = min(x0, x1), max(x0, x1)
        top, bottom = min(y0, y1), max(y0, y1)
        draw.ellipse((left, top, right, bottom), outline=rgba, width=width)
    else:
        pts_px = [(float(p["x"]) * w, float(p["y"]) * h) for p in pts]
        draw_wide_polyline(draw, pts_px, rgba, width)


def stroke_hits_point(stroke: dict, nx: float, ny: float, threshold: float = 0.022) -> bool:
    """Kiểm tra cục tẩy có chạm vào nét vẽ không (theo tọa độ chuẩn hóa 0..1)."""
    pts = stroke.get("points") or []
    for p in pts:
        dx = float(p.get("x", 0)) - nx
        dy = float(p.get("y", 0)) - ny
        if dx * dx + dy * dy <= threshold * threshold:
            return True
    if len(pts) == 2:
        x0, y0 = float(pts[0]["x"]), float(pts[0]["y"])
        x1, y1 = float(pts[1]["x"]), float(pts[1]["y"])
        for t in (0.2, 0.4, 0.5, 0.6, 0.8):
            px = x0 + (x1 - x0) * t
            py = y0 + (y1 - y0) * t
            if (px - nx) ** 2 + (py - ny) ** 2 <= threshold * threshold:
                return True
    return False


# ---------------------------------------------------------------------------
# ppInk-style Floating Annotator + EduRoom Sync + Local HTTP Controller
# ---------------------------------------------------------------------------
class EduZoomDesktopHelper:
    def __init__(
        self,
        backend_url: str,
        session_id: int,
        email: str,
        token: str | None = None,
        auto_hide_bar: bool = False,
        initial_tool: str = "pen",
    ) -> None:
        self.root = tk.Tk()
        self.root.title("EduZoom Helper · Cài đặt")
        self.root.geometry("390x325")
        self.root.attributes("-topmost", True)
        self.root.resizable(False, False)

        self.screen_w = int(user32.GetSystemMetrics(0) or self.root.winfo_screenwidth())
        self.screen_h = int(user32.GetSystemMetrics(1) or self.root.winfo_screenheight())

        self.allow_control = tk.BooleanVar(value=False)
        self.overlay_visible = True
        self.auto_hide_bar = auto_hide_bar
        self.active_tool = "cursor"
        self.last_draw_tool = initial_tool if initial_tool != "cursor" else "pen"
        self.draw_color = "#ff4d4f"
        self.draw_width = 5
        self.status_text = tk.StringVar(value="Sẵn sàng vẽ trên Desktop (chưa nối WS)")

        self.current_ws_url: str | None = None
        self.strokes: list[dict] = []
        self.history_past: list[list[dict]] = []
        self.history_future: list[list[dict]] = []
        self.replaying = False
        self.replay_target: list[dict] = []
        self.replay_step = 0
        self.replay_after_id: str | None = None
        self.active_stroke: dict | None = None
        self.laser: dict | None = None
        self.base_dirty = True
        self.base_img: Image.Image | None = None

        self.last_hotkey = 0.0
        self.last_undo_redo_time = 0.0
        self.last_esc_time = 0.0
        self.last_laser_emit = 0.0
        self.overlay_hwnd = 0
        self.bar_hwnd = 0
        self.drag_origin: tuple[int, int] | None = None

        self.event_queue: queue.Queue[dict] = queue.Queue()
        self.ws: websocket.WebSocketApp | None = None
        self.http_server: ThreadingHTTPServer | None = None
        self.running = True

        self.tool_buttons: dict[str, tk.Button] = {}
        self.color_buttons: dict[str, tk.Button] = {}
        self.width_buttons: dict[int, tk.Button] = {}

        self.surface = LayeredSurface(self.screen_w, self.screen_h)

        self._build_settings_panel(backend_url, session_id, email)
        self._build_overlay()
        self._build_floating_toolbar()
        self._start_control_server()

        # Mặc định vào thẳng công cụ vẽ để giáo viên kéo chuột là vẽ được ngay!
        self._select_tool(initial_tool)

        if token:
            self.root.withdraw()
            self._connect_with_token(backend_url, session_id, email, token)

        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        self.root.after(25, self._tick)

    def _start_control_server(self) -> None:
        helper = self

        class ControlHandler(BaseHTTPRequestHandler):
            def log_message(self, _format: str, *_args) -> None:
                return

            def _send_json(self, code: int, body: dict) -> None:
                raw = json.dumps(body).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.send_header("Access-Control-Allow-Origin", "*")
                self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
                self.send_header("Access-Control-Allow-Headers", "Content-Type")
                self.send_header("Access-Control-Allow-Private-Network", "true")
                self.end_headers()
                self.wfile.write(raw)

            def do_OPTIONS(self) -> None:
                self._send_json(200, {"ok": True})

            def do_GET(self) -> None:
                if self.path.startswith("/ping"):
                    self._send_json(
                        200,
                        {
                            "ok": True,
                            "version": APP_VERSION,
                            "tool": helper.active_tool,
                            "connected": helper.ws is not None,
                        },
                    )
                else:
                    self._send_json(404, {"ok": False})

            def do_POST(self) -> None:
                length = int(self.headers.get("Content-Length", "0") or "0")
                raw = self.rfile.read(length) if length > 0 else b"{}"
                try:
                    data = json.loads(raw.decode("utf-8") or "{}")
                except Exception:
                    data = {}

                if self.path.startswith("/quit"):
                    self._send_json(200, {"ok": True, "action": "quit"})
                    helper.event_queue.put({"type": "_ipc_quit"})
                elif self.path.startswith("/stop"):
                    self._send_json(200, {"ok": True, "action": "stop"})
                    helper.event_queue.put({"type": "_ipc_stop", "payload": data})
                elif self.path.startswith("/start") or self.path.startswith("/session"):
                    self._send_json(200, {"ok": True, "action": "start"})
                    helper.event_queue.put({"type": "_ipc_start", "payload": data})
                else:
                    self._send_json(404, {"ok": False})

        try:
            self.http_server = ThreadingHTTPServer((CONTROL_HOST, CONTROL_PORT), ControlHandler)
            threading.Thread(target=self.http_server.serve_forever, daemon=True).start()
        except OSError:
            self.http_server = None

    def _connect_with_token(self, backend_url: str, session_id: int, email: str, token: str) -> None:
        self.backend_entry.delete(0, tk.END)
        self.backend_entry.insert(0, backend_url)
        self.session_entry.delete(0, tk.END)
        self.session_entry.insert(0, str(session_id))
        self.email_entry.delete(0, tk.END)
        self.email_entry.insert(0, email)

        ws_url = build_ws_url(backend_url, session_id, token)
        if ws_url != self.current_ws_url or self.ws is None:
            self.current_ws_url = ws_url
            self._start_ws(ws_url)

    def _show_toolbar(self) -> None:
        self.bar.deiconify()
        self.bar.lift()
        self.bar.attributes("-topmost", True)
        keep_hwnd_topmost(self.bar_hwnd)

    def _hide_toolbar(self) -> None:
        if self.active_tool != "cursor":
            self._select_tool("cursor")
        self.bar.withdraw()

    def _build_settings_panel(self, backend_url: str, session_id: int, email: str) -> None:
        tk.Label(
            self.root,
            text="EduZoom Desktop Helper · ppInk",
            font=("Segoe UI", 11, "bold"),
        ).pack(pady=(10, 4))

        form = tk.Frame(self.root)
        form.pack(fill="x", padx=12)

        tk.Label(form, text="Backend:").grid(row=0, column=0, sticky="w", pady=2)
        self.backend_entry = tk.Entry(form, width=33)
        self.backend_entry.insert(0, backend_url)
        self.backend_entry.grid(row=0, column=1, pady=2)

        tk.Label(form, text="Session ID:").grid(row=1, column=0, sticky="w", pady=2)
        self.session_entry = tk.Entry(form, width=33)
        self.session_entry.insert(0, str(session_id))
        self.session_entry.grid(row=1, column=1, pady=2)

        tk.Label(form, text="Email:").grid(row=2, column=0, sticky="w", pady=2)
        self.email_entry = tk.Entry(form, width=33)
        self.email_entry.insert(0, email)
        self.email_entry.grid(row=2, column=1, pady=2)

        tk.Label(form, text="Mật khẩu:").grid(row=3, column=0, sticky="w", pady=2)
        self.password_entry = tk.Entry(form, width=33, show="*")
        self.password_entry.grid(row=3, column=1, pady=2)

        btn_row = tk.Frame(self.root)
        btn_row.pack(pady=8)
        self.connect_btn = tk.Button(
            btn_row,
            text="Kết nối & Ẩn bảng",
            command=self._connect,
            width=16,
            bg="#2563eb",
            fg="white",
            font=("Segoe UI", 9, "bold"),
        )
        self.connect_btn.pack(side="left", padx=3)
        tk.Button(btn_row, text="Ẩn bảng", command=self.root.withdraw, width=9).pack(side="left", padx=3)
        tk.Button(
            btn_row,
            text="✕ Thoát hẳn",
            command=self._on_close,
            width=11,
            bg="#dc2626",
            fg="white",
            font=("Segoe UI", 9, "bold"),
        ).pack(side="left", padx=3)

        tk.Checkbutton(
            self.root,
            text="Cho phép GV điều khiển chuột & bàn phím (Ctrl+Shift+Q dừng)",
            variable=self.allow_control,
            command=self._refresh_toolbar_styles,
            fg="#b45309",
        ).pack(anchor="w", padx=12)

        tk.Label(
            self.root,
            text="Phím tắt: Esc / Chuột phải = Về Chuột · Ctrl+Shift+D = Bật/Tắt Vẽ · Ctrl+Shift+X = Thoát hẳn",
            fg="#475569",
            font=("Segoe UI", 8),
            wraplength=365,
        ).pack(pady=(4, 0))

        tk.Label(self.root, textvariable=self.status_text, fg="#0f766e", wraplength=360).pack(pady=(4, 4))

    def _build_overlay(self) -> None:
        self.overlay = tk.Toplevel(self.root)
        self.overlay.overrideredirect(True)
        self.overlay.geometry(f"{self.screen_w}x{self.screen_h}+0+0")
        self.overlay.attributes("-topmost", True)
        self.overlay.update()

        self.overlay_hwnd = get_root_hwnd(self.overlay)
        apply_overlay_exstyle(self.overlay_hwnd, click_through=True)

        self.overlay.bind("<ButtonPress-1>", self._on_draw_down)
        self.overlay.bind("<B1-Motion>", self._on_draw_move)
        self.overlay.bind("<ButtonRelease-1>", self._on_draw_up)
        # Click chuột phải khi đang vẽ -> trả lại chuột thường ngay lập tức (giống ppInk!)
        self.overlay.bind("<ButtonPress-3>", lambda _e: self._select_tool("cursor"))
        self.overlay.bind("<Escape>", lambda _e: self._select_tool("cursor"))

    def _build_floating_toolbar(self) -> None:
        """Thanh công cụ nổi gọn nhẹ kiểu ppInk đặt ở cạnh dưới màn hình, có nút [✕ Thoát] rõ ràng."""
        self.bar = tk.Toplevel(self.root)
        self.bar.overrideredirect(True)
        self.bar.attributes("-topmost", True)
        self.bar.configure(bg="#0f172a")

        inner = tk.Frame(
            self.bar,
            bg="#0f172a",
            padx=8,
            pady=5,
            highlightbackground="#38bdf8",
            highlightthickness=1,
        )
        inner.pack()

        # Tay nắm kéo thanh công cụ + nhãn trạng thái trực quan
        grip = tk.Label(
            inner,
            text="⋮⋮",
            bg="#0f172a",
            fg="#94a3b8",
            cursor="fleur",
            font=("Segoe UI", 10, "bold"),
        )
        grip.pack(side="left", padx=(2, 4))
        grip.bind("<ButtonPress-1>", self._on_bar_drag_start)
        grip.bind("<B1-Motion>", self._on_bar_drag_move)

        self.mode_badge = tk.Label(
            inner,
            text="CHUỘT",
            bg="#334155",
            fg="#e2e8f0",
            font=("Segoe UI", 8, "bold"),
            padx=6,
            pady=2,
        )
        self.mode_badge.pack(side="left", padx=(0, 6))
        self.mode_badge.bind("<ButtonPress-1>", self._on_bar_drag_start)
        self.mode_badge.bind("<B1-Motion>", self._on_bar_drag_move)

        tools = [
            ("cursor", "↖ Chuột"),
            ("pen", "✎ Bút"),
            ("highlight", "🖍 HL"),
            ("line", "╱"),
            ("arrow", "➜"),
            ("rect", "▭"),
            ("ellipse", "◯"),
            ("eraser", "🧽 Tẩy"),
            ("laser", "● Laser"),
        ]
        for key, label in tools:
            btn = tk.Button(
                inner,
                text=label,
                font=("Segoe UI", 9, "bold"),
                relief="flat",
                bd=0,
                padx=7,
                pady=3,
                cursor="hand2",
                command=lambda k=key: self._select_tool(k),
            )
            btn.pack(side="left", padx=2)
            self.tool_buttons[key] = btn

        self._sep(inner)

        for hex_color, _name in COLORS:
            btn = tk.Button(
                inner,
                text=" ",
                bg=hex_color,
                activebackground=hex_color,
                width=2,
                relief="flat",
                bd=2,
                cursor="hand2",
                command=lambda c=hex_color: self._select_color(c),
            )
            btn.pack(side="left", padx=2)
            self.color_buttons[hex_color] = btn

        self._sep(inner)

        for label, px in WIDTH_PRESETS:
            btn = tk.Button(
                inner,
                text=label,
                font=("Segoe UI", 8, "bold"),
                relief="flat",
                bd=0,
                padx=5,
                pady=3,
                cursor="hand2",
                command=lambda w=px: self._select_width(w),
            )
            btn.pack(side="left", padx=1)
            self.width_buttons[px] = btn

        self._sep(inner)

        self.undo_btn = self._action_btn(inner, "↩ Trước", self._undo_stroke)
        self.redo_btn = self._action_btn(inner, "↪ Sau", self._redo_stroke)
        self.replay_btn = self._action_btn(inner, "▶ Replay", self._toggle_replay)
        self.eye_btn = self._action_btn(inner, "👁", self._toggle_visibility)
        self._action_btn(inner, "Xóa", self._clear_strokes, fg="#fca5a5")
        self.ctrl_btn = self._action_btn(inner, "🎮 ĐK: TẮT", self._toggle_remote_control)
        self._action_btn(inner, "⚙", self._toggle_settings_panel)

        # Nút ĐỎ THOÁT HẲN luôn hiển thị rõ ràng trên thanh công cụ nổi!
        quit_btn = tk.Button(
            inner,
            text="✕ Thoát",
            bg="#dc2626",
            fg="#ffffff",
            activebackground="#b91c1c",
            activeforeground="#ffffff",
            font=("Segoe UI", 9, "bold"),
            relief="flat",
            bd=0,
            padx=8,
            pady=3,
            cursor="hand2",
            command=self._on_close,
        )
        quit_btn.pack(side="left", padx=(6, 2))

        self.bar.update()
        self.bar_hwnd = get_root_hwnd(self.bar)
        bar_w = self.bar.winfo_reqwidth()
        x = max(16, (self.screen_w - bar_w) // 2)
        # Đặt mặc định ở cạnh TRÊN giữa màn hình (kiểu Zoom) để không đè lên thanh "Đang chia sẻ" của Chrome ở dưới!
        y = 14
        self.bar.geometry(f"+{x}+{y}")
        keep_hwnd_topmost(self.bar_hwnd)

    def _sep(self, parent: tk.Frame) -> None:
        tk.Frame(parent, width=1, height=20, bg="#334155").pack(side="left", padx=5)

    def _action_btn(self, parent: tk.Frame, text: str, cmd, fg: str = "#e2e8f0") -> tk.Button:
        btn = tk.Button(
            parent,
            text=text,
            bg="#1e293b",
            fg=fg,
            activebackground="#334155",
            activeforeground=fg,
            font=("Segoe UI", 9, "bold"),
            relief="flat",
            bd=0,
            padx=6,
            pady=3,
            cursor="hand2",
            command=cmd,
        )
        btn.pack(side="left", padx=2)
        return btn

    def _on_bar_drag_start(self, event) -> None:
        self.drag_origin = (event.x_root - self.bar.winfo_x(), event.y_root - self.bar.winfo_y())

    def _on_bar_drag_move(self, event) -> None:
        if self.drag_origin is None:
            return
        nx = event.x_root - self.drag_origin[0]
        ny = event.y_root - self.drag_origin[1]
        self.bar.geometry(f"+{nx}+{ny}")
        keep_hwnd_topmost(self.bar_hwnd)

    def _select_tool(self, tool: str) -> None:
        prev_is_cursor = self.active_tool == "cursor"
        next_is_cursor = tool == "cursor"
        self.active_tool = tool

        if not next_is_cursor:
            self.last_draw_tool = tool
            self.overlay_visible = True
            if tool == "highlight" and self.draw_color == "#ff4d4f" and not self.strokes:
                # Giữ màu người dùng đang chọn, chỉ gợi ý con trỏ rõ ràng
                pass
            cursor_name = "circle" if tool == "eraser" else ("tcross" if tool == "laser" else "crosshair")
            self.overlay.configure(cursor=cursor_name)
            apply_overlay_exstyle(self.overlay_hwnd, click_through=False)
        else:
            self.active_stroke = None
            self.overlay.configure(cursor="arrow")
            apply_overlay_exstyle(self.overlay_hwnd, click_through=True)

        if prev_is_cursor != next_is_cursor:
            self.base_dirty = True

        self._refresh_toolbar_styles()
        self._redraw_overlay()
        keep_hwnd_topmost(self.bar_hwnd)

    def _select_color(self, hex_color: str) -> None:
        self.draw_color = hex_color
        if self.active_tool in ("cursor", "eraser"):
            target = self.last_draw_tool if self.last_draw_tool != "eraser" else "pen"
            self._select_tool(target)
        else:
            self._refresh_toolbar_styles()

    def _select_width(self, px: int) -> None:
        self.draw_width = px
        self._refresh_toolbar_styles()

    def _refresh_toolbar_styles(self) -> None:
        is_drawing = self.active_tool != "cursor"
        if is_drawing:
            self.mode_badge.configure(
                text="ĐANG VẼ (Esc = Chuột)",
                bg="#16a34a",
                fg="#ffffff",
            )
        else:
            self.mode_badge.configure(
                text="CHUỘT THƯỜNG",
                bg="#334155",
                fg="#cbd5e1",
            )

        for key, btn in self.tool_buttons.items():
            active = key == self.active_tool
            if key == "cursor":
                bg = "#0284c7" if active else "#1e293b"
            else:
                bg = "#2563eb" if active else "#1e293b"
            btn.configure(
                bg=bg,
                fg="#ffffff" if active else "#cbd5e1",
                activebackground="#1d4ed8" if active else "#334155",
            )
        for hex_color, btn in self.color_buttons.items():
            active = hex_color == self.draw_color
            btn.configure(
                relief="solid" if active else "flat",
                highlightbackground="#ffffff" if active else "#0f172a",
                bd=2 if active else 0,
            )
        for px, btn in self.width_buttons.items():
            active = px == self.draw_width
            btn.configure(
                bg="#0f766e" if active else "#1e293b",
                fg="#ffffff" if active else "#cbd5e1",
            )
        self.eye_btn.configure(fg="#facc15" if not self.overlay_visible else "#e2e8f0")
        if hasattr(self, "undo_btn"):
            can_undo = bool(self.history_past or self.strokes)
            self.undo_btn.configure(fg="#e2e8f0" if can_undo else "#475569")
        if hasattr(self, "redo_btn"):
            can_redo = bool(self.history_future)
            self.redo_btn.configure(fg="#e2e8f0" if can_redo else "#475569")
        if hasattr(self, "replay_btn"):
            can_replay = bool(self.replaying or self.strokes or self.history_future)
            self.replay_btn.configure(
                text="⏹ Dừng" if self.replaying else "▶ Replay",
                bg="#16a34a" if self.replaying else "#1e293b",
                fg="#ffffff" if self.replaying else ("#38bdf8" if can_replay else "#475569"),
            )
        if hasattr(self, "ctrl_btn"):
            ctrl_on = self.allow_control.get()
            self.ctrl_btn.configure(
                text="🎮 ĐK: BẬT" if ctrl_on else "🎮 ĐK: TẮT",
                bg="#d97706" if ctrl_on else "#1e293b",
                fg="#ffffff" if ctrl_on else "#cbd5e1",
            )

    def _toggle_remote_control(self) -> None:
        self.allow_control.set(not self.allow_control.get())
        self._refresh_toolbar_styles()

    def _toggle_visibility(self) -> None:
        self.overlay_visible = not self.overlay_visible
        self.base_dirty = True
        self._refresh_toolbar_styles()
        self._redraw_overlay()

    def _toggle_settings_panel(self) -> None:
        # Chuyển về Chuột thường trước để lớp phủ không bao giờ chặn click vào bảng cài đặt!
        if self.active_tool != "cursor":
            self._select_tool("cursor")
        if self.root.state() == "withdrawn":
            self.root.deiconify()
            self.root.lift()
            self.root.attributes("-topmost", True)
            self.root.focus_force()
        else:
            self.root.withdraw()

    def _send_ws_frame(self, ftype: str, payload: dict) -> None:
        if self.ws is None:
            return
        try:
            self.ws.send(json.dumps({"type": ftype, "payload": payload}))
        except Exception:
            pass

    def _norm_point(self, event) -> dict:
        return {
            "x": max(0.0, min(1.0, event.x_root / max(1, self.screen_w))),
            "y": max(0.0, min(1.0, event.y_root / max(1, self.screen_h))),
        }

    def _erase_at(self, pt: dict) -> None:
        nx, ny = float(pt["x"]), float(pt["y"])
        for idx in range(len(self.strokes) - 1, -1, -1):
            s = self.strokes[idx]
            if stroke_hits_point(s, nx, ny):
                self._stop_replay(restore=False)
                self.history_past.append(list(self.strokes))
                self.history_future.clear()
                removed = self.strokes.pop(idx)
                self.base_dirty = True
                self._send_ws_frame(
                    "screen-annotate-clear",
                    {"action": "remove", "strokeId": removed.get("id")},
                )
                self._refresh_toolbar_styles()
                self._redraw_overlay()
                break

    def _on_draw_down(self, event) -> None:
        tool = self.active_tool
        if tool == "cursor":
            return
        pt = self._norm_point(event)
        if tool == "eraser":
            self._erase_at(pt)
            return
        if tool == "laser":
            self.laser = {
                "x": pt["x"],
                "y": pt["y"],
                "color": self.draw_color,
                "authorName": "GV",
                "ts": time.time(),
            }
            self._send_ws_frame(
                "screen-annotate",
                {"kind": "laser", "point": pt, "color": self.draw_color, "authorName": "GV"},
            )
            self._redraw_overlay()
            return

        self.active_stroke = {
            "id": f"ppink-{int(time.time() * 1000)}",
            "tool": tool,
            "color": self.draw_color,
            "width": self.draw_width,
            "points": [pt],
            "authorId": "desktop",
            "authorName": "GV",
        }
        self._redraw_overlay()

    def _on_draw_move(self, event) -> None:
        tool = self.active_tool
        if tool == "cursor":
            return
        pt = self._norm_point(event)
        if tool == "eraser":
            self._erase_at(pt)
            return
        if tool == "laser":
            now = time.time()
            self.laser = {
                "x": pt["x"],
                "y": pt["y"],
                "color": self.draw_color,
                "authorName": "GV",
                "ts": now,
            }
            if now - self.last_laser_emit > 0.04:
                self.last_laser_emit = now
                self._send_ws_frame(
                    "screen-annotate",
                    {"kind": "laser", "point": pt, "color": self.draw_color, "authorName": "GV"},
                )
            self._redraw_overlay()
            return

        if self.active_stroke is None:
            return
        if tool in ("line", "arrow", "rect", "ellipse"):
            self.active_stroke["points"] = [self.active_stroke["points"][0], pt]
        else:
            prev = self.active_stroke["points"][-1]
            dx = (pt["x"] - prev["x"]) * self.screen_w
            dy = (pt["y"] - prev["y"]) * self.screen_h
            if dx * dx + dy * dy >= 2.25:
                self.active_stroke["points"].append(pt)
        self._redraw_overlay()

    def _on_draw_up(self, _event) -> None:
        if self.active_stroke is None:
            keep_hwnd_topmost(self.bar_hwnd)
            return
        self._stop_replay(restore=False)
        stroke = self.active_stroke
        self.active_stroke = None
        self.history_past.append(list(self.strokes))
        self.history_future.clear()
        self.strokes.append(stroke)
        self.base_dirty = True
        self._send_ws_frame("screen-annotate", {"kind": "stroke", "stroke": stroke})
        self._refresh_toolbar_styles()
        self._redraw_overlay()
        keep_hwnd_topmost(self.bar_hwnd)

    def _stop_replay(self, restore: bool = False) -> None:
        if self.replay_after_id is not None:
            try:
                self.root.after_cancel(self.replay_after_id)
            except Exception:
                pass
            self.replay_after_id = None
        was_replaying = self.replaying
        self.replaying = False
        if restore and was_replaying and self.replay_target:
            self.strokes = list(self.replay_target)
            self.base_dirty = True
            self._send_ws_frame("screen-annotate-clear", {"action": "sync", "strokes": self.strokes})
        self._refresh_toolbar_styles()

    def _undo_stroke(self) -> None:
        self._stop_replay(restore=False)
        if self.history_past:
            self.history_future.append(list(self.strokes))
            self.strokes = self.history_past.pop()
            self.base_dirty = True
            self._send_ws_frame("screen-annotate-clear", {"action": "sync", "strokes": self.strokes})
            self._refresh_toolbar_styles()
            self._redraw_overlay()
        elif self.strokes:
            self.history_future.append(list(self.strokes))
            self.strokes = self.strokes[:-1]
            self.base_dirty = True
            self._send_ws_frame("screen-annotate-clear", {"action": "sync", "strokes": self.strokes})
            self._refresh_toolbar_styles()
            self._redraw_overlay()

    def _redo_stroke(self) -> None:
        self._stop_replay(restore=False)
        if not self.history_future:
            return
        self.history_past.append(list(self.strokes))
        self.strokes = self.history_future.pop()
        self.base_dirty = True
        self._send_ws_frame("screen-annotate-clear", {"action": "sync", "strokes": self.strokes})
        self._refresh_toolbar_styles()
        self._redraw_overlay()

    def _toggle_replay(self) -> None:
        if self.replaying:
            self._stop_replay(restore=True)
            self._redraw_overlay()
            return

        full = (
            list(self.strokes)
            if self.strokes
            else (list(self.history_future[0]) if self.history_future else [])
        )
        if not full:
            return

        self.replay_target = full
        self.replay_step = 0
        self.replaying = True
        self.overlay_visible = True
        self.strokes = []
        self.base_dirty = True
        self._send_ws_frame("screen-annotate-clear", {"action": "sync", "strokes": []})
        self._refresh_toolbar_styles()
        self._redraw_overlay()
        self.replay_after_id = self.root.after(320, self._replay_step_tick)

    def _replay_step_tick(self) -> None:
        if not self.running or not self.replaying:
            return
        self.replay_step += 1
        self.strokes = list(self.replay_target[: self.replay_step])
        self.base_dirty = True
        self._send_ws_frame("screen-annotate-clear", {"action": "sync", "strokes": self.strokes})
        if self.replay_step >= len(self.replay_target):
            self.replaying = False
            self.replay_after_id = None
            self._refresh_toolbar_styles()
            self._redraw_overlay()
            return
        self._redraw_overlay()
        self.replay_after_id = self.root.after(320, self._replay_step_tick)

    def _clear_strokes(self) -> None:
        self._stop_replay(restore=False)
        if self.strokes:
            self.history_past.append(list(self.strokes))
            self.history_future.clear()
        self.strokes.clear()
        self.active_stroke = None
        self.laser = None
        self.base_dirty = True
        self._send_ws_frame("screen-annotate-clear", {"action": "clear"})
        self._refresh_toolbar_styles()
        self._redraw_overlay()

    def _redraw_overlay(self) -> None:
        if not self.running or not self.overlay_hwnd:
            return

        w, h = self.screen_w, self.screen_h
        # Khi ở chế độ Vẽ: nền có alpha = 5/255 (trong suốt hoàn toàn với mắt người nhưng Windows
        # luôn bắt 100% thao tác chuột phần cứng). Khi ở chế độ Chuột: alpha = 0 + WS_EX_TRANSPARENT.
        bg_alpha = 5 if self.active_tool != "cursor" else 0

        if self.base_dirty or self.base_img is None:
            base = Image.new("RGBA", (w, h), (0, 0, 0, bg_alpha))
            if self.overlay_visible and self.strokes:
                draw_base = ImageDraw.Draw(base, "RGBA")
                for s in self.strokes:
                    render_stroke_on_draw(draw_base, s, w, h)
            self.base_img = base
            self.base_dirty = False

        has_dynamic = self.overlay_visible and (
            self.active_stroke is not None
            or (self.laser is not None and time.time() - self.laser["ts"] < 1.5)
        )
        if has_dynamic:
            frame = self.base_img.copy()
            draw = ImageDraw.Draw(frame, "RGBA")
            if self.active_stroke is not None:
                render_stroke_on_draw(draw, self.active_stroke, w, h)
            if self.laser is not None and time.time() - self.laser["ts"] < 1.5:
                lx = float(self.laser["x"]) * w
                ly = float(self.laser["y"]) * h
                c_hex = str(self.laser.get("color", "#ff4d4f"))
                glow = hex_to_rgba(c_hex, 95)
                core = hex_to_rgba(c_hex, 255)
                draw.ellipse((lx - 16, ly - 16, lx + 16, ly + 16), fill=glow)
                draw.ellipse((lx - 8, ly - 8, lx + 8, ly + 8), fill=core, outline=(255, 255, 255, 255), width=2)
            self.surface.present(self.overlay_hwnd, frame)
        else:
            self.surface.present(self.overlay_hwnd, self.base_img)

    def _connect(self) -> None:
        backend = self.backend_entry.get().strip()
        email = self.email_entry.get().strip()
        password = self.password_entry.get()
        try:
            session_id = int(self.session_entry.get().strip())
        except ValueError:
            messagebox.showerror("Lỗi", "Session ID phải là số nguyên.")
            return
        if not password:
            messagebox.showwarning("Thiếu mật khẩu", "Nhập mật khẩu tài khoản EduRoom để kết nối.")
            return

        self.status_text.set("Đang đăng nhập...")
        self.connect_btn.config(state="disabled")

        def worker() -> None:
            try:
                token = login_for_token(backend, email, password)
                ws_url = build_ws_url(backend, session_id, token)
                self.current_ws_url = ws_url
                self._start_ws(ws_url)
            except urllib.error.HTTPError as err:
                self.event_queue.put({"type": "_error", "message": f"Đăng nhập lỗi HTTP {err.code}"})
            except Exception as exc:
                self.event_queue.put({"type": "_error", "message": f"Lỗi kết nối: {exc}"})

        threading.Thread(target=worker, daemon=True).start()

    def _start_ws(self, ws_url: str) -> None:
        if self.ws is not None:
            try:
                self.ws.close()
            except Exception:
                pass

        def on_open(_ws) -> None:
            self.event_queue.put({"type": "_connected", "message": "Đã kết nối EduRoom WebSocket ✓"})

        def on_message(_ws, raw: str) -> None:
            try:
                self.event_queue.put(json.loads(raw))
            except Exception:
                pass

        def on_error(_ws, err) -> None:
            self.event_queue.put({"type": "_error", "message": f"WebSocket lỗi: {err}"})

        def on_close(_ws, _code, _msg) -> None:
            self.event_queue.put({"type": "_status", "message": "Đã ngắt kết nối WebSocket"})

        self.ws = websocket.WebSocketApp(
            ws_url,
            on_open=on_open,
            on_message=on_message,
            on_error=on_error,
            on_close=on_close,
        )
        ws_kwargs: dict = {}
        if ws_url.lower().startswith("wss://"):
            ws_kwargs["sslopt"] = {"cert_reqs": ssl.CERT_NONE}
        threading.Thread(target=lambda: self.ws.run_forever(**ws_kwargs), daemon=True).start()

    def _check_hotkeys(self) -> None:
        now = time.time()
        # Phím Esc toàn cục: khi đang ở chế độ Vẽ, bấm Esc luôn thoát về Chuột thường ngay!
        if self.active_tool != "cursor" and (user32.GetAsyncKeyState(VK_ESCAPE) & 0x8000):
            if now - self.last_esc_time > 0.3:
                self.last_esc_time = now
                self._select_tool("cursor")
                return

        ctrl = user32.GetAsyncKeyState(VK_CONTROL) & 0x8000
        shift = user32.GetAsyncKeyState(VK_SHIFT) & 0x8000

        # Ctrl + Z (Trước) / Ctrl + Y (Sau) chỉ kích hoạt khi đang ở chế độ Vẽ để không cướp phím của Word/VS Code
        if ctrl and not shift and self.active_tool != "cursor":
            if user32.GetAsyncKeyState(VK_Z) & 0x8000:
                if now - self.last_undo_redo_time > 0.28:
                    self.last_undo_redo_time = now
                    self._undo_stroke()
                return
            if user32.GetAsyncKeyState(VK_Y) & 0x8000:
                if now - self.last_undo_redo_time > 0.28:
                    self.last_undo_redo_time = now
                    self._redo_stroke()
                return

        if not (ctrl and shift):
            return

        # Ctrl + Shift + X -> Thoát hẳn ứng dụng ngay lập tức từ bất cứ đâu!
        if user32.GetAsyncKeyState(VK_X) & 0x8000:
            self._on_close()
            return

        # Ctrl + Shift + D -> Bật / tắt nhanh chế độ Vẽ
        if user32.GetAsyncKeyState(VK_D) & 0x8000:
            if now - self.last_hotkey > 0.35:
                self.last_hotkey = now
                if self.active_tool == "cursor":
                    self._select_tool(self.last_draw_tool)
                else:
                    self._select_tool("cursor")

        # Ctrl + Shift + Q -> Dừng quyền điều khiển chuột/phím từ xa
        if self.allow_control.get() and (user32.GetAsyncKeyState(VK_Q) & 0x8000):
            self.allow_control.set(False)
            self._refresh_toolbar_styles()
            self.status_text.set("ĐÃ DỪNG ĐIỀU KHIỂN (Ctrl+Shift+Q)")

    def _tick(self) -> None:
        if not self.running:
            return
        self._check_hotkeys()
        if not self.running:
            return

        dirty = False
        while True:
            try:
                frame = self.event_queue.get_nowait()
            except queue.Empty:
                break

            ftype = frame.get("type")
            payload = frame.get("payload") or {}

            if ftype == "_ipc_quit":
                self._on_close()
                return
            elif ftype == "_ipc_stop":
                self.strokes.clear()
                self.active_stroke = None
                self.laser = None
                self.base_dirty = True
                if payload.get("quit") or self.auto_hide_bar:
                    self._on_close()
                    return
                self._hide_toolbar()
                dirty = True
            elif ftype == "_ipc_start":
                backend = str(payload.get("backend") or self.backend_entry.get().strip())
                email = str(payload.get("email") or self.email_entry.get().strip())
                token = payload.get("token")
                try:
                    sid = int(payload.get("sessionId") or self.session_entry.get().strip() or 1)
                except ValueError:
                    sid = 1
                if "autoHide" in payload:
                    self.auto_hide_bar = bool(payload["autoHide"])
                if token:
                    self.root.withdraw()
                    self._connect_with_token(backend, sid, email, str(token))
                self._show_toolbar()
                req_tool = str(payload.get("tool") or "")
                if req_tool:
                    self._select_tool(req_tool)
                elif self.active_tool == "cursor":
                    self._select_tool(self.last_draw_tool)
            elif ftype == "_connected":
                self.status_text.set(str(frame.get("message", "")))
                self.connect_btn.config(state="normal")
                self.root.withdraw()
            elif ftype in ("_status", "_error"):
                self.status_text.set(str(frame.get("message", "")))
                self.connect_btn.config(state="normal")
            elif ftype == "screen-annotate":
                # Không vẽ đè ra ngoài desktop các nét vẽ xuất phát từ giao diện web
                if payload.get("source") == "web":
                    continue
                if payload.get("kind") == "laser" and isinstance(payload.get("point"), dict):
                    pt = payload["point"]
                    self.laser = {
                        "x": float(pt.get("x", 0)),
                        "y": float(pt.get("y", 0)),
                        "color": str(payload.get("color", "#ff4d4f")),
                        "authorName": str(payload.get("authorName", "")),
                        "ts": time.time(),
                    }
                    dirty = True
                elif isinstance(payload.get("stroke"), dict):
                    self.strokes.append(payload["stroke"])
                    self.base_dirty = True
                    dirty = True
            elif ftype == "screen-annotate-clear":
                if payload.get("source") == "web":
                    continue
                self._stop_replay(restore=False)
                action = payload.get("action")
                if action == "sync" and isinstance(payload.get("strokes"), list):
                    self.strokes = list(payload["strokes"])
                    self.base_dirty = True
                elif action == "undo":
                    if self.strokes:
                        self.strokes.pop()
                        self.base_dirty = True
                elif action == "remove" and payload.get("strokeId"):
                    target_id = payload.get("strokeId")
                    self.strokes = [s for s in self.strokes if s.get("id") != target_id]
                    self.base_dirty = True
                else:
                    self.strokes.clear()
                    self.laser = None
                    self.base_dirty = True
                self._refresh_toolbar_styles()
                dirty = True
            elif ftype == "screen-share-state":
                if payload.get("active"):
                    self._show_toolbar()
                else:
                    self.strokes.clear()
                    self.active_stroke = None
                    self.laser = None
                    self.base_dirty = True
                    if self.auto_hide_bar:
                        self._on_close()
                        return
                    dirty = True
            elif ftype == "remote-control":
                if self.allow_control.get() and isinstance(payload, dict):
                    try:
                        execute_remote_control(payload, self.screen_w, self.screen_h)
                    except Exception as exc:
                        self.status_text.set(f"Lỗi thực thi điều khiển: {exc}")

        if self.laser and time.time() - self.laser["ts"] >= 1.5:
            self.laser = None
            dirty = True

        if dirty:
            self._redraw_overlay()

        self.root.after(25, self._tick)

    def _on_close(self) -> None:
        if not self.running:
            os._exit(0)
        self.running = False
        self.allow_control.set(False)
        if self.ws is not None:
            try:
                self.ws.close()
            except Exception:
                pass
        if self.http_server is not None:
            try:
                self.http_server.shutdown()
            except Exception:
                pass
        try:
            self.surface.close()
        except Exception:
            pass
        try:
            self.root.destroy()
        except Exception:
            pass
        # Đảm bảo pythonw.exe thoát hẳn 100%, không bị treo bởi bất kỳ thread nền nào
        os._exit(0)

    def run(self) -> None:
        self.root.mainloop()


def parse_eduzoom_uri(raw_uri: str) -> dict:
    """Phân tích eduzoom://start?... hoặc eduzoom://stop / eduzoom://quit"""
    parsed = urlparse(raw_uri)
    action = (parsed.netloc or parsed.path or "start").strip("/").lower()
    qs = parse_qs(parsed.query)
    out: dict = {"action": action}
    if "backend" in qs and qs["backend"]:
        out["backend"] = qs["backend"][0]
    if "sessionId" in qs and qs["sessionId"]:
        try:
            out["session_id"] = int(qs["sessionId"][0])
        except ValueError:
            pass
    if "email" in qs and qs["email"]:
        out["email"] = qs["email"][0]
    if "token" in qs and qs["token"]:
        out["token"] = qs["token"][0]
    if "tool" in qs and qs["tool"]:
        out["tool"] = qs["tool"][0]
    return out


def main() -> None:
    register_eduzoom_protocol()
    parser = argparse.ArgumentParser(description="EduZoom Desktop Helper (ppInk-style) for Windows")
    parser.add_argument("--backend", default="http://localhost:8080", help="URL backend Spring Boot")
    parser.add_argument("--session-id", type=int, default=1, help="ID buổi học LIVE")
    parser.add_argument("--email", default="chung@eduroom.vn", help="Email đăng nhập")
    parser.add_argument("--token", default=None, help="JWT token (tự kết nối không cần mật khẩu)")
    parser.add_argument("--tool", default="pen", help="Công cụ khởi đầu (pen, highlight, cursor...)")
    parser.add_argument("--uri", default=None, help="URL eduzoom://start?...")
    parser.add_argument("--auto-hide", action="store_true", help="Tự thoát khi dừng chia sẻ màn hình")
    parser.add_argument("--quit", action="store_true", help="Đóng tiến trình EduZoom Helper đang chạy")
    args = parser.parse_args()

    if args.quit:
        send_ipc_command("/quit")
        sys.exit(0)

    backend = args.backend
    session_id = args.session_id
    email = args.email
    token = args.token
    tool = args.tool
    auto_hide = args.auto_hide

    if args.uri and args.uri.lower().startswith("eduzoom://"):
        data = parse_eduzoom_uri(args.uri)
        if data.get("action") in ("stop", "quit", "exit", "close"):
            send_ipc_command("/quit")
            sys.exit(0)
        backend = data.get("backend", backend)
        session_id = data.get("session_id", session_id)
        email = data.get("email", email)
        token = data.get("token", token)
        tool = data.get("tool", tool)
        auto_hide = True

    # Nếu bản cũ đang chạy nền có version khác thì tự động tắt bản cũ để thay bằng bản mới!
    running_ver = get_running_version()
    if running_ver is not None and running_ver != APP_VERSION:
        send_ipc_command("/quit")
        time.sleep(0.35)
    elif running_ver == APP_VERSION:
        if send_ipc_command(
            "/start",
            {
                "backend": backend,
                "sessionId": session_id,
                "email": email,
                "token": token,
                "tool": tool,
                "autoHide": auto_hide,
            },
        ):
            sys.exit(0)

    app = EduZoomDesktopHelper(
        backend,
        session_id,
        email,
        token=token,
        auto_hide_bar=auto_hide,
        initial_tool=tool,
    )
    app.run()


if __name__ == "__main__":
    main()
