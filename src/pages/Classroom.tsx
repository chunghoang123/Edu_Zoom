import { Suspense, lazy, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Icon } from '../components/Icon'
import type {
  RemoteControlEvent,
  RemoteLaserPoint,
  ScreenAnnotationStroke,
} from '../components/ScreenAnnotationOverlay'
import type { FormEvent, PointerEvent as ReactPointerEvent } from 'react'
import {
  ApiError,
  closePoll,
  createPoll,
  endSession,
  fetchAuthenticatedObjectUrl,
  fetchMyConsents,
  fetchSessionState,
  fetchSessionVideoToken,
  fetchWeekSchedule,
  fetchWhiteboardState,
  getAccessToken,
  joinSession,
  leaveSession,
  markStudentAttendance,
  saveWhiteboardState,
  sendSessionMessage,
  startSession,
  startSessionRecording,
  stopSessionRecording,
  submitConsent,
  updateMyAttendance,
  votePoll,
} from '../api/client'
import { Avatar, Badge } from '../components/ui'
import { importSlidesForSession, type UploadedSlideItem } from '../utils/slideImport'
import type {
  AttendanceStatus,
  AuthUser,
  ClassItem,
  ConsentItem,
  ScheduleItem,
  SessionParticipant,
  SessionState,
} from '../types'

const VideoConference = lazy(() => import('../components/VideoConference'))
type VideoViewMode = 'dock' | 'gallery'

type BoardTool = 'select' | 'pen' | 'highlight' | 'line' | 'rect' | 'eraser'
type BoardTheme = 'chalkboard' | 'slate' | 'white'
type SideTab = 'participants' | 'chat' | 'tasks'

interface NormalizedPoint {
  x: number
  y: number
}

interface Stroke {
  tool: Exclude<BoardTool, 'select'>
  color: string
  width: number
  points: NormalizedPoint[]
}

const ZOOM_LEVELS = [50, 75, 100, 125, 150, 200, 300]
const ZOOM_MIN = 25
const ZOOM_MAX = 400

const BOARD_COLORS = [
  { value: '#f8fafc', label: 'Phấn trắng' },
  { value: '#fde047', label: 'Phấn vàng' },
  { value: '#34d399', label: 'Phấn xanh ngọc' },
  { value: '#fb7185', label: 'Phấn đỏ' },
  { value: '#38bdf8', label: 'Phấn xanh lam' },
  { value: '#141c24', label: 'Mực đen' },
]

const BOARD_TOOLS: { id: BoardTool; label: string; icon: string }[] = [
  { id: 'select', label: 'Chọn / chuyển slide', icon: 'arrow_selector_tool' },
  { id: 'pen', label: 'Bút vẽ', icon: 'edit' },
  { id: 'highlight', label: 'Đánh dấu', icon: 'ink_highlighter' },
  { id: 'line', label: 'Đường thẳng', icon: 'remove' },
  { id: 'rect', label: 'Hình chữ nhật', icon: 'square' },
  { id: 'eraser', label: 'Tẩy', icon: 'ink_eraser' },
]

const ATTENDANCE_OPTIONS: { value: AttendanceStatus; label: string }[] = [
  { value: 'PRESENT', label: 'Có mặt' },
  { value: 'LATE', label: 'Đi muộn' },
  { value: 'ABSENT', label: 'Vắng' },
  { value: 'EXCUSED', label: 'Có phép' },
]

const SLIDES = [
  {
    kicker: 'BÀI GIẢNG TƯƠNG TÁC • SLIDE 1',
    title: 'Mục tiêu & Trọng tâm buổi học',
    subtitle: 'Tổng hợp kiến thức cốt lõi và ví dụ minh họa trực quan',
    formulaLabel: 'Công thức tổng quát',
    formula: 'y = ax² + bx + c',
    formulaNote: '(a ≠ 0)',
    rows: [
      { label: 'Đỉnh', value: 'I(-b/2a; -Δ/4a)' },
      { label: 'Trục đối xứng', value: 'x = -b/2a' },
    ],
    note: 'Parabol quay bề lõm lên khi a > 0, xuống khi a < 0.',
    sticky: 'Nhớ nhé!',
    stickyText: 'x = -b/2a',
  },
  {
    kicker: 'BÀI GIẢNG TƯƠNG TÁC • SLIDE 2',
    title: 'Dạng đỉnh của parabol',
    subtitle: 'Chuyển đổi để đọc nhanh đỉnh và hướng bề lõm',
    formulaLabel: 'Dạng đỉnh',
    formula: 'y = a(x − h)² + k',
    formulaNote: '',
    rows: [
      { label: 'Đỉnh', value: 'I(h; k)' },
      { label: 'Giá trị tại đỉnh', value: 'k khi x = h' },
    ],
    note: 'Nhìn vào dấu của a: a > 0 parabol hướng lên, a < 0 hướng xuống.',
    sticky: 'Góc nhìn khác',
    stickyText: 'I(h; k)',
  },
  {
    kicker: 'BÀI GIẢNG TƯƠNG TÁC • SLIDE 3',
    title: 'Trục đối xứng',
    subtitle: 'Đường thẳng chia parabol thành hai nhánh đối xứng',
    formulaLabel: 'Trục đối xứng',
    formula: 'x = −b / 2a',
    formulaNote: '',
    rows: [
      { label: 'Đi qua đỉnh', value: 'I(−b/2a; −Δ/4a)' },
      { label: 'Hai điểm đối xứng', value: 'qua trục này' },
    ],
    note: 'Nếu bài toán hỏi điểm đối xứng, hãy lấy trung bình hai hoành độ.',
    sticky: 'Mẹo nhanh',
    stickyText: 'x = −b/2a',
  },
  {
    kicker: 'BÀI GIẢNG TƯƠNG TÁC • SLIDE 4',
    title: 'Ứng dụng thực tế',
    subtitle: 'Quỹ đạo ném xiên và bài toán tối ưu',
    formulaLabel: 'Ví dụ: quả bóng',
    formula: 'h(x) = −0,05x² + x',
    formulaNote: '',
    rows: [
      { label: 'Độ cao lớn nhất', value: 'tại x = 10 m' },
      { label: 'Rơi xuống đất', value: 'tại x = 20 m' },
    ],
    note: 'Xác định đỉnh trước, rồi thay vào hàm số để tìm giá trị lớn nhất.',
    sticky: 'Ứng dụng',
    stickyText: 'max tại đỉnh',
  },
]

const AVATAR_TONES = [
  'student-avatar-green',
  'student-avatar-blue',
  'student-avatar-orange',
  'student-avatar-purple',
]

function isParticipantStaff(role: string): boolean {
  const normalized = role.toLowerCase()
  return normalized === 'admin' || normalized === 'teacher' || normalized === 'assistant'
}

function normalizeAttendanceStatus(raw: string): AttendanceStatus {
  const upper = raw.toUpperCase()
  if (upper === 'PRESENT' || upper === 'LATE' || upper === 'ABSENT' || upper === 'EXCUSED') {
    return upper
  }
  return 'PRESENT'
}

function attendanceStatusLabel(raw: string): string {
  switch (normalizeAttendanceStatus(raw)) {
    case 'PRESENT':
      return 'Có mặt'
    case 'LATE':
      return 'Đi muộn'
    case 'ABSENT':
      return 'Vắng'
    case 'EXCUSED':
      return 'Có phép'
  }
}

function formatTimer(total: number): string {
  const safe = Math.max(0, Math.floor(total))
  const hours = Math.floor(safe / 3600)
  const minutes = Math.floor((safe % 3600) / 60)
  const seconds = safe % 60
  return [hours, minutes, seconds].map((value) => String(value).padStart(2, '0')).join(':')
}

function normalizeSessionStatus(status?: string | null): string {
  return (status ?? '').trim().toUpperCase()
}

function initialsOf(name: string): string {
  const cleaned = name.replace(/\s*\([^)]*\)\s*/g, ' ').trim() || name.trim()
  return (
    cleaned
      .split(/\s+/)
      .filter(Boolean)
      .slice(-2)
      .map((part) => part[0])
      .join('')
      .toUpperCase() || '?'
  )
}

function shortNameOf(name: string): string {
  const cleaned = name.replace(/\s*\([^)]*\)\s*/g, ' ').trim() || name.trim()
  const parts = cleaned.split(/\s+/).filter(Boolean)
  if (parts.length <= 2) return cleaned
  return parts.slice(-2).join(' ')
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof ApiError ? error.message : fallback
}

function buildClassroomWsUrl(sessionId: string | number, token: string): string {
  const apiUrl = import.meta.env.VITE_API_URL as string | undefined
  let wsOrigin: string
  if (apiUrl && /^https?:\/\//i.test(apiUrl)) {
    const parsed = new URL(apiUrl)
    wsOrigin = `${parsed.protocol === 'https:' ? 'wss:' : 'ws:'}//${parsed.host}`
  } else {
    wsOrigin = `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}`
  }
  const params = new URLSearchParams({
    sessionId: String(sessionId),
    token,
  })
  return `${wsOrigin}/ws/classroom?${params.toString()}`
}

function parseWhiteboardPayload(pagesJson: string | null | undefined): {
  strokesBySlide: Record<number, Stroke[]>
  customSlides: UploadedSlideItem[]
} {
  if (!pagesJson || !pagesJson.trim()) {
    return { strokesBySlide: {}, customSlides: [] }
  }
  try {
    const parsed = JSON.parse(pagesJson) as unknown
    if (!parsed || typeof parsed !== 'object') {
      return { strokesBySlide: {}, customSlides: [] }
    }
    const obj = parsed as Record<string, unknown>
    const source =
      'strokesBySlide' in obj && obj.strokesBySlide && typeof obj.strokesBySlide === 'object'
        ? (obj.strokesBySlide as Record<string, unknown>)
        : obj
    const strokesBySlide: Record<number, Stroke[]> = {}
    for (const [key, value] of Object.entries(source)) {
      const idx = Number(key)
      if (Number.isInteger(idx) && idx >= 0 && Array.isArray(value)) {
        strokesBySlide[idx] = value as Stroke[]
      }
    }
    const customSlides: UploadedSlideItem[] = Array.isArray(obj.customSlides)
      ? obj.customSlides.filter(
          (item): item is UploadedSlideItem =>
            Boolean(item) &&
            typeof item === 'object' &&
            typeof (item as UploadedSlideItem).id === 'string' &&
            typeof (item as UploadedSlideItem).title === 'string' &&
            typeof (item as UploadedSlideItem).downloadUrl === 'string',
        )
      : []
    return { strokesBySlide, customSlides }
  } catch {
    return { strokesBySlide: {}, customSlides: [] }
  }
}

function renderStroke(
  ctx: CanvasRenderingContext2D,
  stroke: Stroke,
  width: number,
  height: number,
) {
  if (stroke.points.length === 0) return
  ctx.save()
  ctx.lineCap = 'round'
  ctx.lineJoin = 'round'

  if (stroke.tool === 'eraser') {
    ctx.globalCompositeOperation = 'destination-out'
    ctx.strokeStyle = 'rgba(0,0,0,1)'
    ctx.lineWidth = stroke.width
  } else if (stroke.tool === 'highlight') {
    ctx.globalAlpha = 0.32
    ctx.strokeStyle = stroke.color
    ctx.lineWidth = stroke.width
  } else {
    ctx.globalAlpha = 1
    ctx.strokeStyle = stroke.color
    ctx.lineWidth = stroke.width
  }

  if (stroke.tool === 'line') {
    const start = stroke.points[0]
    const end = stroke.points[stroke.points.length - 1]
    ctx.beginPath()
    ctx.moveTo(start.x * width, start.y * height)
    ctx.lineTo(end.x * width, end.y * height)
    ctx.stroke()
  } else if (stroke.tool === 'rect') {
    const start = stroke.points[0]
    const end = stroke.points[stroke.points.length - 1]
    const x = Math.min(start.x, end.x) * width
    const y = Math.min(start.y, end.y) * height
    const w = Math.abs(end.x - start.x) * width
    const h = Math.abs(end.y - start.y) * height
    ctx.strokeRect(x, y, w, h)
  } else {
    ctx.beginPath()
    const first = stroke.points[0]
    ctx.moveTo(first.x * width, first.y * height)
    if (stroke.points.length === 1) {
      ctx.lineTo(first.x * width + 0.5, first.y * height + 0.5)
    } else {
      for (let i = 1; i < stroke.points.length; i += 1) {
        ctx.lineTo(stroke.points[i].x * width, stroke.points[i].y * height)
      }
    }
    ctx.stroke()
  }

  ctx.restore()
}

export function Classroom({
  user,
  sessionId,
  classItem,
  allowRecording = true,
  onLeave,
  onNotify,
}: {
  user: AuthUser
  sessionId: string | number | null
  classItem: ClassItem | null
  allowRecording?: boolean
  onLeave: () => void
  onNotify: (message: string) => void
}) {
  const normalizedRole = String(user.role ?? '').trim().toUpperCase()
  const isStaff =
    normalizedRole === 'ADMIN' || normalizedRole === 'TEACHER' || normalizedRole === 'ASSISTANT'
  const isStudent = normalizedRole === 'STUDENT'

  const [pickedSessionId, setPickedSessionId] = useState<string | number | null>(null)
  const activeSessionId = sessionId ?? pickedSessionId
  const [availableSchedule, setAvailableSchedule] = useState<ScheduleItem[] | null>(null)
  const discovering = activeSessionId == null && availableSchedule === null
  const [sessionState, setSessionState] = useState<SessionState | null>(null)
  const [loadingState, setLoadingState] = useState(false)
  const [loadError, setLoadError] = useState<string | null>(null)
  const [joinedSessionId, setJoinedSessionId] = useState<string | number | null>(null)
  const joined = activeSessionId != null && joinedSessionId === activeSessionId
  const [wsConnected, setWsConnected] = useState(false)

  const [nowMs, setNowMs] = useState(() => Date.now())
  const [micOn, setMicOn] = useState(isStaff)
  const [cameraOn, setCameraOn] = useState(isStaff)
  const [handRaised, setHandRaised] = useState(false)
  const [sharing, setSharing] = useState(false)

  const [sideTab, setSideTab] = useState<SideTab>(() => (isStudent ? 'tasks' : 'participants'))
  const [sideOpen, setSideOpen] = useState(() => window.innerWidth > 840)
  const [draft, setDraft] = useState('')
  const [sendingMessage, setSendingMessage] = useState(false)

  // Polls state
  const [pollFormOpen, setPollFormOpen] = useState(false)
  const [pollQuestion, setPollQuestion] = useState('')
  const [pollOptionInputs, setPollOptionInputs] = useState(['', '', ''])
  const [pollBusy, setPollBusy] = useState(false)

  // Teacher end-session confirm & attendance marking
  const [confirmEndOpen, setConfirmEndOpen] = useState(false)
  const [endingSession, setEndingSession] = useState(false)
  const [markingUserId, setMarkingUserId] = useState<number | null>(null)

  // Student BR-10 recording consent
  const [recordingConsent, setRecordingConsent] = useState<boolean | null>(null)
  const [consentBusy, setConsentBusy] = useState(false)

  // Slide & whiteboard state (ClassIn Blackboard Studio)
  const [slideIndex, setSlideIndex] = useState(0)
  const [customSlides, setCustomSlides] = useState<UploadedSlideItem[]>([])
  const [slideObjectUrls, setSlideObjectUrls] = useState<Record<string, string>>({})
  const [uploadingSlides, setUploadingSlides] = useState(false)
  const customSlidesRef = useRef<UploadedSlideItem[]>([])
  const slideUploadInputRef = useRef<HTMLInputElement>(null)
  const [slideMenuOpen, setSlideMenuOpen] = useState(false)
  const [presenting, setPresenting] = useState(false)
  const [isFullscreen, setIsFullscreen] = useState(false)
  const [tool, setTool] = useState<BoardTool>('pen')
  const [brushColor, setBrushColor] = useState(BOARD_COLORS[0].value)
  const [boardTheme, setBoardTheme] = useState<BoardTheme>('chalkboard')
  const [showCourseware, setShowCourseware] = useState(true)
  const [allowStudentDraw, setAllowStudentDraw] = useState(false)
  const [allowedStudentIds, setAllowedStudentIds] = useState<number[]>([])
  const [strokesBySlide, setStrokesBySlide] = useState<Record<number, Stroke[]>>({})
  const [redoBySlide, setRedoBySlide] = useState<Record<number, Stroke[]>>({})
  const [draftStroke, setDraftStroke] = useState<Stroke | null>(null)
  const [zoom, setZoom] = useState(100)
  const [pan, setPan] = useState({ x: 0, y: 0 })

  // ClassIn Teaching Toolbox state (Trophy, Timer, Random Picker, Responder Buzzer)
  const [trophiesByUser, setTrophiesByUser] = useState<Record<string, number>>({})
  const [trophyBanner, setTrophyBanner] = useState<{ name: string; total: number } | null>(null)
  const [randomPicked, setRandomPicked] = useState<{ name: string } | null>(null)
  const [responder, setResponder] = useState<{
    active: boolean
    winnerId: number | null
    winnerName: string | null
  }>({ active: false, winnerId: null, winnerName: null })
  const [classTimer, setClassTimer] = useState<{
    visible: boolean
    running: boolean
    durationSec: number
    remainingSec: number
    endsAtMs: number | null
  }>({
    visible: false,
    running: false,
    durationSec: 180,
    remainingSec: 180,
    endsAtMs: null,
  })

  // Video call & recording state
  const [videoToken, setVideoToken] = useState<string | null>(null)
  const [channelName, setChannelName] = useState<string | null>(null)
  const [appId, setAppId] = useState<string | null>(null)
  const [videoCallReady, setVideoCallReady] = useState(false)
  const [videoViewMode, setVideoViewMode] = useState<VideoViewMode>('dock')
  const [recordingBusy, setRecordingBusy] = useState(false)
  const [screenAnnotations, setScreenAnnotations] = useState<ScreenAnnotationStroke[]>([])
  const [screenPast, setScreenPast] = useState<ScreenAnnotationStroke[][]>([])
  const [screenFuture, setScreenFuture] = useState<ScreenAnnotationStroke[][]>([])
  const [screenReplaying, setScreenReplaying] = useState(false)
  const screenReplayTimerRef = useRef<number | null>(null)
  const screenReplayTargetRef = useRef<ScreenAnnotationStroke[]>([])
  const [remoteScreenSharerUid, setRemoteScreenSharerUid] = useState<string | null>(null)
  const [remoteLaser, setRemoteLaser] = useState<RemoteLaserPoint | null>(null)
  const remoteLaserTimerRef = useRef<number | null>(null)

  const classroomRef = useRef<HTMLDivElement>(null)
  const boardWrapRef = useRef<HTMLDivElement>(null)
  const boardCanvasRef = useRef<HTMLDivElement>(null)
  const canvasRef = useRef<HTMLCanvasElement>(null)
  const chatListRef = useRef<HTMLDivElement>(null)
  const joinedSessionRef = useRef<string | number | null>(null)
  const leftExplicitlyRef = useRef(false)
  const wsRef = useRef<WebSocket | null>(null)
  const wsConnectedRef = useRef(false)
  const whiteboardSaveTimerRef = useRef<number | null>(null)
  const trophyBannerTimerRef = useRef<number | null>(null)
  const responderRef = useRef(responder)
  useEffect(() => {
    responderRef.current = responder
  }, [responder])
  const slideIndexRef = useRef(slideIndex)
  useEffect(() => {
    slideIndexRef.current = slideIndex
  }, [slideIndex])
  const drawingPointerIdRef = useRef<number | null>(null)
  const panDragRef = useRef<{
    pointerId: number
    startX: number
    startY: number
    originX: number
    originY: number
  } | null>(null)

  const totalSlides = customSlides.length > 0 ? customSlides.length : SLIDES.length
  const activeCustomSlide = customSlides.length > 0 ? customSlides[slideIndex] ?? customSlides[0] : null
  const slide = SLIDES[Math.min(slideIndex, SLIDES.length - 1)]
  const activeSlideTitle = activeCustomSlide ? activeCustomSlide.title : slide.title

  useEffect(() => {
    customSlidesRef.current = customSlides
  }, [customSlides])

  useEffect(() => {
    if (customSlides.length === 0) return
    let cancelled = false
    for (const item of customSlides) {
      if (slideObjectUrls[item.downloadUrl]) continue
      void fetchAuthenticatedObjectUrl(item.downloadUrl)
        .then((objUrl) => {
          if (!cancelled) {
            setSlideObjectUrls((prev) =>
              prev[item.downloadUrl] ? prev : { ...prev, [item.downloadUrl]: objUrl },
            )
          }
        })
        .catch(() => undefined)
    }
    return () => {
      cancelled = true
    }
  }, [customSlides, slideObjectUrls])
  const canDraw = useMemo(
    () => isStaff || allowStudentDraw || allowedStudentIds.includes(Number(user.id)),
    [allowStudentDraw, allowedStudentIds, isStaff, user.id],
  )
  const currentStrokes = useMemo(
    () => strokesBySlide[slideIndex] ?? [],
    [strokesBySlide, slideIndex],
  )
  const currentRedo = useMemo(() => redoBySlide[slideIndex] ?? [], [redoBySlide, slideIndex])

  // If no sessionId passed, discover a LIVE session from week schedule
  useEffect(() => {
    if (activeSessionId != null) return
    let cancelled = false
    fetchWeekSchedule()
      .then((items) => {
        if (cancelled) return
        setAvailableSchedule(items)
        const live = items.find((item) => item.status === 'live')
        if (live) {
          setPickedSessionId(live.id)
        }
      })
      .catch(() => {
        if (!cancelled) setAvailableSchedule([])
      })
    return () => {
      cancelled = true
    }
  }, [activeSessionId])

  const loadSessionState = useCallback(async (targetId: string | number, silent = false) => {
    if (!silent) {
      setLoadingState(true)
      setLoadError(null)
    }
    try {
      const state = await fetchSessionState(targetId)
      setSessionState(state)
      const me = state.participants.find((person) => Number(person.id) === user.id)
      if (me && !silent) {
        setMicOn(me.mic)
        setCameraOn(me.camera)
        setHandRaised(me.hand)
      }
      return state
    } catch (err) {
      if (!silent) {
        setLoadError(errorMessage(err, 'Không tải được trạng thái buổi học.'))
      }
      return null
    } finally {
      if (!silent) setLoadingState(false)
    }
  }, [user.id])

  // Fetch Agora video token when entering a LIVE session
  const sessionStatus = normalizeSessionStatus(sessionState?.session?.status)
  useEffect(() => {
    if (activeSessionId == null || sessionStatus !== 'LIVE') {
      return
    }
    let cancelled = false
    const loadVideoToken = async () => {
      try {
        const tokenData = await fetchSessionVideoToken(Number(activeSessionId))
        if (cancelled) return
        setVideoToken(tokenData.token)
        setChannelName(tokenData.channelName)
        setAppId(tokenData.appId)
        setVideoCallReady(true)
      } catch (err) {
        if (!cancelled) {
          console.error('Failed to fetch video token:', err)
          setVideoCallReady(false)
        }
      }
    }
    void loadVideoToken()
    return () => {
      cancelled = true
    }
  }, [activeSessionId, sessionStatus])

  const handleRefreshVideoToken = useCallback(async (): Promise<string | null> => {
    if (activeSessionId == null) return null
    try {
      const tokenData = await fetchSessionVideoToken(Number(activeSessionId))
      setVideoToken(tokenData.token)
      setChannelName(tokenData.channelName)
      setAppId(tokenData.appId)
      return tokenData.token
    } catch (err) {
      onNotify(errorMessage(err, 'Không làm mới được phiên video.'))
      return null
    }
  }, [activeSessionId, onNotify])

  const openDesktopHelper = useCallback(() => {
    const token = getAccessToken() ?? ''
    // Dùng thẳng window.location.origin (5173 hoặc 5443 đều đã proxy /api và /ws) để máy khác trong LAN không bị tường lửa chặn cổng 8080
    const backend = window.location.origin
    const sessionStr = String(activeSessionId ?? 1)
    const initialTool = isStaff ? 'pen' : 'cursor'
    const body = JSON.stringify({
      backend,
      sessionId: Number(sessionStr) || 1,
      email: user.email,
      token,
      tool: initialTool,
      autoHide: true,
    })

    const ctrl = new AbortController()
    const timer = window.setTimeout(() => ctrl.abort(), 300)
    fetch('http://127.0.0.1:18765/start', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body,
      signal: ctrl.signal,
    })
      .then((res) => {
        window.clearTimeout(timer)
        if (!res.ok) throw new Error('helper-not-ok')
      })
      .catch(() => {
        window.clearTimeout(timer)
        const params = new URLSearchParams({
          sessionId: sessionStr,
          email: user.email,
          backend,
          token,
          tool: initialTool,
        })
        const link = document.createElement('a')
        link.href = `eduzoom://start?${params.toString()}`
        link.style.display = 'none'
        document.body.appendChild(link)
        link.click()
        link.remove()
        onNotify(
          'Đang gọi EduZoom Helper... Nếu máy này chưa cài, bấm nút "⬇️ Tải .exe" trên thanh EduZoom rồi mở file vừa tải 1 lần.',
        )
      })
  }, [activeSessionId, isStaff, onNotify, user.email])

  const closeDesktopHelper = useCallback(() => {
    fetch('http://127.0.0.1:18765/quit', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
    }).catch(() => undefined)
  }, [])

  const sendWsFrame = useCallback((type: string, payload: unknown, targetUserId?: number | null) => {
    const ws = wsRef.current
    if (!ws || ws.readyState !== WebSocket.OPEN) return
    try {
      const frame: Record<string, unknown> = { type, payload }
      if (targetUserId != null) {
        frame.targetUserId = targetUserId
      }
      ws.send(JSON.stringify(frame))
    } catch {
      // Ignore transient socket send errors; REST snapshot remains the source of truth
    }
  }, [])

  const scheduleWhiteboardSave = useCallback(
    (
      nextStrokesBySlide: Record<number, Stroke[]>,
      nextSlideIndex: number,
      immediate = false,
    ) => {
      if (activeSessionId == null || !canDraw) return
      if (whiteboardSaveTimerRef.current != null) {
        window.clearTimeout(whiteboardSaveTimerRef.current)
        whiteboardSaveTimerRef.current = null
      }
      const persist = () => {
        const slidesToSave = customSlidesRef.current
        const serialized =
          slidesToSave.length > 0
            ? JSON.stringify({ strokesBySlide: nextStrokesBySlide, customSlides: slidesToSave })
            : JSON.stringify(nextStrokesBySlide)
        void saveWhiteboardState(activeSessionId, {
          pagesJson: serialized,
          currentPage: nextSlideIndex,
        }).catch(() => undefined)
      }
      if (immediate) {
        persist()
      } else {
        whiteboardSaveTimerRef.current = window.setTimeout(persist, 400)
      }
    },
    [activeSessionId, canDraw],
  )

  useEffect(() => {
    return () => {
      if (whiteboardSaveTimerRef.current != null) {
        window.clearTimeout(whiteboardSaveTimerRef.current)
      }
      if (trophyBannerTimerRef.current != null) {
        window.clearTimeout(trophyBannerTimerRef.current)
      }
      if (screenReplayTimerRef.current != null) {
        window.clearInterval(screenReplayTimerRef.current)
      }
      if (remoteLaserTimerRef.current != null) {
        window.clearTimeout(remoteLaserTimerRef.current)
      }
    }
  }, [])

  const stopScreenReplay = useCallback(
    (restoreTarget = false) => {
      if (screenReplayTimerRef.current != null) {
        window.clearInterval(screenReplayTimerRef.current)
        screenReplayTimerRef.current = null
      }
      setScreenReplaying(false)
      if (restoreTarget && screenReplayTargetRef.current.length > 0) {
        const full = screenReplayTargetRef.current
        setScreenAnnotations(full)
        return full
      }
      return null
    },
    [],
  )

  // Initial load + join LIVE session + whiteboard snapshot + WebSocket realtime sync + fallback polling
  useEffect(() => {
    if (activeSessionId == null) return
    let cancelled = false
    leftExplicitlyRef.current = false

    const boot = async () => {
      const [state, whiteboard] = await Promise.all([
        loadSessionState(activeSessionId, false),
        fetchWhiteboardState(activeSessionId).catch(() => null),
      ])
      if (cancelled) return

      if (whiteboard) {
        const parsedWb = parseWhiteboardPayload(whiteboard.pagesJson)
        setStrokesBySlide(parsedWb.strokesBySlide)
        setCustomSlides(parsedWb.customSlides)
        customSlidesRef.current = parsedWb.customSlides
        setAllowStudentDraw(Boolean(whiteboard.allowStudentDraw))
        if (Array.isArray(whiteboard.allowedStudentIds)) {
          setAllowedStudentIds(whiteboard.allowedStudentIds.map((id) => Number(id)))
        }
        const maxSlides = parsedWb.customSlides.length > 0 ? parsedWb.customSlides.length : SLIDES.length
        if (
          typeof whiteboard.currentPage === 'number' &&
          whiteboard.currentPage >= 0 &&
          whiteboard.currentPage < maxSlides
        ) {
          setSlideIndex(whiteboard.currentPage)
        }
      }

      if (!state) return

      if (normalizeSessionStatus(state.session.status) === 'LIVE') {
        try {
          const attendance = await joinSession(activeSessionId)
          if (cancelled) return
          joinedSessionRef.current = activeSessionId
          setJoinedSessionId(activeSessionId)
          setMicOn(attendance.mic)
          setCameraOn(attendance.camera)
          setHandRaised(attendance.hand)
          await loadSessionState(activeSessionId, true)
        } catch (err) {
          if (!cancelled) {
            onNotify(errorMessage(err, 'Không thể tham gia buổi học lúc này.'))
          }
        }
      }
    }

    void boot()

    let reconnectAttempt = 0
    let reconnectTimer: number | null = null
    let pingTimer: number | null = null

    const connectWs = () => {
      if (cancelled) return
      const token = getAccessToken()
      if (!token) return

      let socket: WebSocket
      try {
        socket = new WebSocket(buildClassroomWsUrl(activeSessionId, token))
      } catch {
        return
      }
      wsRef.current = socket

      socket.onopen = () => {
        if (cancelled) {
          socket.close()
          return
        }
        reconnectAttempt = 0
        wsConnectedRef.current = true
        setWsConnected(true)
        if (pingTimer != null) window.clearInterval(pingTimer)
        pingTimer = window.setInterval(() => {
          if (socket.readyState === WebSocket.OPEN) {
            socket.send(JSON.stringify({ type: 'ping' }))
          }
        }, 25_000)
      }

      socket.onmessage = (event) => {
        if (cancelled || typeof event.data !== 'string') return
        try {
          const frame = JSON.parse(event.data) as {
            type?: string
            senderUserId?: number | null
            payload?: Record<string, unknown> | null
          }
          const type = frame.type
          if (!type || type === 'pong' || type === 'connected') return
          const isSelf = frame.senderUserId != null && frame.senderUserId === user.id
          const payload = frame.payload ?? {}

          if (type === 'whiteboard-stroke') {
            if (isSelf) return
            const targetSlide =
              typeof payload.slideIndex === 'number' ? payload.slideIndex : slideIndexRef.current
            if (Array.isArray(payload.strokes)) {
              setStrokesBySlide((prev) => ({
                ...prev,
                [targetSlide]: payload.strokes as Stroke[],
              }))
            } else if (payload.stroke && typeof payload.stroke === 'object') {
              const incomingStroke = payload.stroke as Stroke
              setStrokesBySlide((prev) => ({
                ...prev,
                [targetSlide]: [...(prev[targetSlide] ?? []), incomingStroke],
              }))
            }
            return
          }

          if (type === 'whiteboard-clear') {
            if (isSelf) return
            const targetSlide =
              typeof payload.slideIndex === 'number' ? payload.slideIndex : slideIndexRef.current
            setStrokesBySlide((prev) => ({ ...prev, [targetSlide]: [] }))
            return
          }

          if (type === 'slide-change') {
            if (isSelf) return
            const nextPage =
              typeof payload.slideIndex === 'number'
                ? payload.slideIndex
                : typeof payload.currentPage === 'number'
                  ? payload.currentPage
                  : null
            const maxSlides =
              customSlidesRef.current.length > 0 ? customSlidesRef.current.length : SLIDES.length
            if (nextPage != null && nextPage >= 0 && nextPage < maxSlides) {
              setSlideIndex(nextPage)
            }
            return
          }

          if (type === 'whiteboard-updated') {
            if (typeof payload.allowStudentDraw === 'boolean') {
              setAllowStudentDraw(payload.allowStudentDraw)
            }
            if (Array.isArray(payload.allowedStudentIds)) {
              setAllowedStudentIds(
                (payload.allowedStudentIds as (string | number)[]).map((id) => Number(id)),
              )
            }
            if (isSelf) return
            let nextMax =
              customSlidesRef.current.length > 0 ? customSlidesRef.current.length : SLIDES.length
            if (typeof payload.pagesJson === 'string') {
              const parsedWb = parseWhiteboardPayload(payload.pagesJson)
              setStrokesBySlide(parsedWb.strokesBySlide)
              setCustomSlides(parsedWb.customSlides)
              customSlidesRef.current = parsedWb.customSlides
              nextMax = parsedWb.customSlides.length > 0 ? parsedWb.customSlides.length : SLIDES.length
            }
            if (
              typeof payload.currentPage === 'number' &&
              payload.currentPage >= 0 &&
              payload.currentPage < nextMax
            ) {
              setSlideIndex(payload.currentPage)
            }
            return
          }

          if (type === 'draw-permission') {
            if (typeof payload.allowStudentDraw === 'boolean') {
              setAllowStudentDraw(payload.allowStudentDraw)
            }
            if (Array.isArray(payload.allowedStudentIds)) {
              setAllowedStudentIds(
                (payload.allowedStudentIds as (string | number)[]).map((id) => Number(id)),
              )
            }
            return
          }

          if (type === 'board-theme') {
            if (
              payload.boardTheme === 'chalkboard' ||
              payload.boardTheme === 'slate' ||
              payload.boardTheme === 'white'
            ) {
              setBoardTheme(payload.boardTheme)
            }
            if (typeof payload.showCourseware === 'boolean') {
              setShowCourseware(payload.showCourseware)
            }
            return
          }

          if (type === 'screen-share-state') {
            if (isSelf) return
            const active = Boolean(payload.active)
            const sharerUid =
              typeof payload.userId === 'string' || typeof payload.userId === 'number'
                ? String(payload.userId)
                : frame.senderUserId != null
                  ? String(frame.senderUserId)
                  : null
            if (active && sharerUid) {
              setRemoteScreenSharerUid(sharerUid)
              setVideoViewMode('gallery')
            } else {
              setRemoteScreenSharerUid((prev) => (prev === sharerUid || !sharerUid ? null : prev))
              setScreenAnnotations([])
              setRemoteLaser(null)
            }
            return
          }

          if (type === 'screen-annotate') {
            // Backend đã loại trừ socketId của chính người gửi, nên frame có isSelf=true chính là
            // nét vẽ gửi từ EduZoom Desktop Helper trên cùng máy -> vẫn cần nhận để hiện trên preview share!
            if (payload.kind === 'laser' && payload.point && typeof payload.point === 'object') {
              const pt = payload.point as { x?: number; y?: number }
              if (typeof pt.x === 'number' && typeof pt.y === 'number') {
                const ts = Date.now()
                setRemoteLaser({
                  x: pt.x,
                  y: pt.y,
                  color: typeof payload.color === 'string' ? payload.color : '#ff4d4f',
                  authorId: String(frame.senderUserId ?? ''),
                  authorName: typeof payload.authorName === 'string' ? payload.authorName : 'Thành viên',
                  ts,
                })
                if (remoteLaserTimerRef.current != null) {
                  window.clearTimeout(remoteLaserTimerRef.current)
                }
                remoteLaserTimerRef.current = window.setTimeout(() => {
                  setRemoteLaser((curr) => (curr?.ts === ts ? null : curr))
                }, 1500)
              }
              return
            }
            if (payload.stroke && typeof payload.stroke === 'object') {
              const incoming = payload.stroke as ScreenAnnotationStroke
              setScreenAnnotations((prev) =>
                prev.some((s) => s.id === incoming.id) ? prev : [...prev, incoming],
              )
            }
            return
          }

          if (type === 'screen-annotate-clear') {
            if (payload.action === 'sync' && Array.isArray(payload.strokes)) {
              setScreenAnnotations(payload.strokes as ScreenAnnotationStroke[])
            } else if (payload.action === 'undo') {
              setScreenAnnotations((prev) => prev.slice(0, -1))
            } else if (payload.action === 'remove' && typeof payload.strokeId === 'string') {
              const targetId = payload.strokeId
              setScreenAnnotations((prev) => prev.filter((s) => s.id !== targetId))
            } else {
              setScreenAnnotations([])
            }
            return
          }

          if (type === 'trophy-award') {
            const studentId = String(payload.studentId ?? '')
            const studentName = String(payload.studentName ?? 'Học sinh')
            const nextTotal =
              typeof payload.total === 'number' ? payload.total : 1
            if (studentId) {
              setTrophiesByUser((prev) => ({
                ...prev,
                [studentId]: Math.max(nextTotal, (prev[studentId] ?? 0) + (isSelf ? 0 : 1)),
              }))
            }
            setTrophyBanner({ name: studentName, total: nextTotal })
            if (trophyBannerTimerRef.current != null) {
              window.clearTimeout(trophyBannerTimerRef.current)
            }
            trophyBannerTimerRef.current = window.setTimeout(() => {
              setTrophyBanner(null)
            }, 3200)
            return
          }

          if (type === 'toolbox-timer') {
            const visible = Boolean(payload.visible)
            const running = Boolean(payload.running)
            const durationSec =
              typeof payload.durationSec === 'number' ? payload.durationSec : 180
            const remainingSec =
              typeof payload.remainingSec === 'number' ? payload.remainingSec : durationSec
            setClassTimer({
              visible,
              running,
              durationSec,
              remainingSec,
              endsAtMs: running ? Date.now() + remainingSec * 1000 : null,
            })
            return
          }

          if (type === 'random-pick') {
            const pickedName = typeof payload.name === 'string' ? payload.name : null
            setRandomPicked(pickedName ? { name: pickedName } : null)
            return
          }

          if (type === 'responder-state') {
            setResponder({
              active: Boolean(payload.active),
              winnerId: typeof payload.winnerId === 'number' ? payload.winnerId : null,
              winnerName: typeof payload.winnerName === 'string' ? payload.winnerName : null,
            })
            return
          }

          if (type === 'responder-buzz') {
            const cur = responderRef.current
            if (cur.active && !cur.winnerName) {
              const winnerName = String(payload.userName ?? 'Học sinh')
              const winnerId =
                typeof payload.userId === 'number' ? payload.userId : null
              setResponder({ active: true, winnerId, winnerName })
            }
            return
          }

          if (
            type.startsWith('session-') ||
            type.startsWith('chat-') ||
            type.startsWith('poll-') ||
            type.startsWith('attendance-') ||
            type.startsWith('recording-') ||
            type === 'hand-raise' ||
            type === 'media-control'
          ) {
            void loadSessionState(activeSessionId, true)
          }
        } catch {
          // Ignore malformed frames
        }
      }

      socket.onclose = () => {
        wsConnectedRef.current = false
        setWsConnected(false)
        if (wsRef.current === socket) {
          wsRef.current = null
        }
        if (pingTimer != null) {
          window.clearInterval(pingTimer)
          pingTimer = null
        }
        if (!cancelled) {
          const delay = Math.min(15_000, 1500 * 2 ** reconnectAttempt)
          reconnectAttempt += 1
          reconnectTimer = window.setTimeout(connectWs, delay)
        }
      }
    }

    connectWs()

    let pollTick = 0
    const poller = window.setInterval(() => {
      if (cancelled) return
      pollTick += 1
      // When WS is connected, poll every 20s (5 * 4s) as a lightweight safety net;
      // when WS is disconnected, fall back to 4s polling.
      if (!wsConnectedRef.current || pollTick % 5 === 0) {
        void loadSessionState(activeSessionId, true)
      }
    }, 4000)

    return () => {
      cancelled = true
      window.clearInterval(poller)
      if (reconnectTimer != null) window.clearTimeout(reconnectTimer)
      if (pingTimer != null) window.clearInterval(pingTimer)
      wsConnectedRef.current = false
      setWsConnected(false)
      if (wsRef.current) {
        wsRef.current.close()
        wsRef.current = null
      }
      if (joinedSessionRef.current === activeSessionId && !leftExplicitlyRef.current) {
        const leavingId = activeSessionId
        joinedSessionRef.current = null
        void leaveSession(leavingId).catch(() => undefined)
      }
    }
  }, [activeSessionId, loadSessionState, onNotify, user.id])

  // Load BR-10 consent for students
  useEffect(() => {
    if (!isStudent || activeSessionId == null) return
    let cancelled = false
    fetchMyConsents()
      .then((consents: ConsentItem[]) => {
        if (cancelled) return
        const numericSessionId = Number(activeSessionId)
        const forSession = consents.find(
          (item) => item.purpose === 'RECORDING' && item.sessionId === numericSessionId,
        )
        const globalConsent = consents.find(
          (item) => item.purpose === 'RECORDING' && item.sessionId == null,
        )
        const matched = forSession ?? globalConsent
        setRecordingConsent(matched ? matched.granted : false)
      })
      .catch(() => {
        if (!cancelled) setRecordingConsent(false)
      })
    return () => {
      cancelled = true
    }
  }, [activeSessionId, isStudent])

  // Elapsed timer + ClassIn floating countdown tick
  const timerTickNeeded =
    normalizeSessionStatus(sessionState?.session?.status) === 'LIVE' ||
    (classTimer.visible && classTimer.running)
  useEffect(() => {
    if (!timerTickNeeded) return
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [timerTickNeeded])

  const timerRemainingSec = useMemo(() => {
    if (classTimer.running && classTimer.endsAtMs != null) {
      return Math.max(0, Math.ceil((classTimer.endsAtMs - nowMs) / 1000))
    }
    return classTimer.remainingSec
  }, [classTimer.endsAtMs, classTimer.remainingSec, classTimer.running, nowMs])

  const elapsed = useMemo(() => {
    const session = sessionState?.session
    if (!session) return 0
    const startMs = new Date(session.startsAt).getTime()
    if (Number.isNaN(startMs)) return 0
    const endMs =
      normalizeSessionStatus(session.status) === 'LIVE'
        ? nowMs
        : new Date(session.endsAt).getTime() || nowMs
    return Math.max(0, Math.floor((endMs - startMs) / 1000))
  }, [sessionState?.session, nowMs])

  // Auto-scroll chat to bottom
  const messageCount = sessionState?.messages.length ?? 0
  useEffect(() => {
    if (sideTab !== 'chat') return
    const list = chatListRef.current
    if (list) {
      list.scrollTop = list.scrollHeight
    }
  }, [messageCount, sideTab])

  // Fullscreen & Escape presentation mode
  useEffect(() => {
    const onChange = () => setIsFullscreen(Boolean(document.fullscreenElement))
    document.addEventListener('fullscreenchange', onChange)
    return () => document.removeEventListener('fullscreenchange', onChange)
  }, [])

  useEffect(() => {
    if (!presenting) return
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setPresenting(false)
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [presenting])

  // Redraw whiteboard canvas whenever strokes, draftStroke, or canvas size changes.
  // Kích thước backing theo layout size (clientWidth/Height, không bị transform zoom nhân lên)
  // để độ dày nét là board-space nhất quán ở mọi mức zoom; backing được cap để không phình theo zoom.
  const redrawCanvas = useCallback(() => {
    const canvas = canvasRef.current
    if (!canvas) return
    const layoutWidth = canvas.clientWidth
    const layoutHeight = canvas.clientHeight
    if (layoutWidth === 0 || layoutHeight === 0) return

    const dpr = window.devicePixelRatio || 1
    const backingScale = Math.min(dpr, 4096 / layoutWidth, 4096 / layoutHeight)
    const targetWidth = Math.round(layoutWidth * backingScale)
    const targetHeight = Math.round(layoutHeight * backingScale)
    if (canvas.width !== targetWidth || canvas.height !== targetHeight) {
      canvas.width = targetWidth
      canvas.height = targetHeight
    }

    const ctx = canvas.getContext('2d')
    if (!ctx) return
    ctx.setTransform(backingScale, 0, 0, backingScale, 0, 0)
    ctx.clearRect(0, 0, layoutWidth, layoutHeight)

    for (const stroke of currentStrokes) {
      renderStroke(ctx, stroke, layoutWidth, layoutHeight)
    }
    if (draftStroke) {
      renderStroke(ctx, draftStroke, layoutWidth, layoutHeight)
    }
  }, [currentStrokes, draftStroke])

  useEffect(() => {
    redrawCanvas()
  }, [redrawCanvas])

  useEffect(() => {
    const canvas = canvasRef.current
    if (!canvas || typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(() => redrawCanvas())
    observer.observe(canvas)
    return () => observer.disconnect()
  }, [redrawCanvas])

  const getNormalizedPoint = (event: ReactPointerEvent<HTMLCanvasElement>): NormalizedPoint => {
    const rect = event.currentTarget.getBoundingClientRect()
    const x = rect.width > 0 ? Math.min(1, Math.max(0, (event.clientX - rect.left) / rect.width)) : 0
    const y =
      rect.height > 0 ? Math.min(1, Math.max(0, (event.clientY - rect.top) / rect.height)) : 0
    return { x, y }
  }

  const clampPan = useCallback(
    (nextPan: { x: number; y: number }, nextZoom: number, currentPan: { x: number; y: number } = { x: 0, y: 0 }) => {
      const wrap = boardWrapRef.current
      const board = boardCanvasRef.current
      if (!wrap || !board || nextZoom <= 100) return { x: 0, y: 0 }
      const scale = nextZoom / 100
      const maxX = Math.max(48, (board.offsetWidth * scale - wrap.clientWidth) / 2 + 48)
      const maxY = Math.max(48, (board.offsetHeight * scale - wrap.clientHeight) / 2 + 48)
      // Tâm layout của bảng lệch khỏi tâm wrap (padding trên/dưới không đối xứng):
      // suy khoảng pan hợp lệ từ tâm thực của bảng thay vì giả định hai tâm trùng nhau.
      const boardRect = board.getBoundingClientRect()
      const wrapRect = wrap.getBoundingClientRect()
      const layoutCenterRelX =
        boardRect.left + boardRect.width / 2 - currentPan.x - (wrapRect.left + wrapRect.width / 2)
      const layoutCenterRelY =
        boardRect.top + boardRect.height / 2 - currentPan.y - (wrapRect.top + wrapRect.height / 2)
      return {
        x: Math.min(-layoutCenterRelX + maxX, Math.max(-layoutCenterRelX - maxX, nextPan.x)),
        y: Math.min(-layoutCenterRelY + maxY, Math.max(-layoutCenterRelY - maxY, nextPan.y)),
      }
    },
    [],
  )

  const applyZoom = useCallback(
    (requested: number, cursor?: { x: number; y: number }) => {
      const nextZoom = Math.min(ZOOM_MAX, Math.max(ZOOM_MIN, Math.round(requested)))
      setZoom(nextZoom)
      setPan((prevPan) => {
        if (nextZoom <= 100) return { x: 0, y: 0 }
        if (!cursor) return clampPan(prevPan, nextZoom, prevPan)
        const ratio = nextZoom / zoom
        // cursor là độ lệch từ tâm hiện tại của bảng; giữ điểm dưới con trỏ cố định:
        // pan mới = pan cũ + cursor × (1 − ratio).
        return clampPan(
          {
            x: prevPan.x + cursor.x * (1 - ratio),
            y: prevPan.y + cursor.y * (1 - ratio),
          },
          nextZoom,
          prevPan,
        )
      })
    },
    [clampPan, zoom],
  )

  const stepZoom = useCallback(
    (direction: 1 | -1) => {
      const next =
        direction > 0
          ? (ZOOM_LEVELS.find((level) => level > zoom) ?? ZOOM_LEVELS[ZOOM_LEVELS.length - 1])
          : ([...ZOOM_LEVELS].reverse().find((level) => level < zoom) ?? ZOOM_LEVELS[0])
      applyZoom(next)
    },
    [applyZoom, zoom],
  )

  const resetZoom = useCallback(() => {
    applyZoom(100)
  }, [applyZoom])

  // Ctrl+chuột lăn để zoom tại con trỏ (đăng ký non-passive để chặn zoom mặc định của trình duyệt).
  // Lắng nghe ở window để không phụ thuộc thời điểm .board-wrap mount (phòng vào qua sessionId=null
  // mount bảng muộn); chỉ xử lý khi con trỏ nằm trong vùng bảng.
  useEffect(() => {
    const onWheel = (event: WheelEvent) => {
      if (!event.ctrlKey && !event.metaKey) return
      const wrap = boardWrapRef.current
      const board = boardCanvasRef.current
      if (!wrap || !board || !wrap.contains(event.target as Node)) return
      event.preventDefault()
      const rect = board.getBoundingClientRect()
      const cursor = {
        x: event.clientX - (rect.left + rect.width / 2),
        y: event.clientY - (rect.top + rect.height / 2),
      }
      applyZoom(zoom * (event.deltaY < 0 ? 1.1 : 1 / 1.1), cursor)
    }
    window.addEventListener('wheel', onWheel, { passive: false })
    return () => window.removeEventListener('wheel', onWheel)
  }, [applyZoom, zoom])

  const canPanBoard = zoom > 100 && (!canDraw || tool === 'select')

  const handleBoardPointerDown = (event: ReactPointerEvent<HTMLDivElement>) => {
    if (!canPanBoard) return
    if (event.pointerType === 'mouse' && event.button !== 0) return
    panDragRef.current = {
      pointerId: event.pointerId,
      startX: event.clientX,
      startY: event.clientY,
      originX: pan.x,
      originY: pan.y,
    }
    event.currentTarget.setPointerCapture(event.pointerId)
  }

  const handleBoardPointerMove = (event: ReactPointerEvent<HTMLDivElement>) => {
    const drag = panDragRef.current
    if (!drag || drag.pointerId !== event.pointerId) return
    setPan(
      clampPan(
        { x: drag.originX + (event.clientX - drag.startX), y: drag.originY + (event.clientY - drag.startY) },
        zoom,
        pan,
      ),
    )
  }

  const finishBoardPan = (event: ReactPointerEvent<HTMLDivElement>) => {
    if (panDragRef.current?.pointerId !== event.pointerId) return
    panDragRef.current = null
    if (event.currentTarget.hasPointerCapture(event.pointerId)) {
      event.currentTarget.releasePointerCapture(event.pointerId)
    }
  }

  const handleCanvasPointerDown = (event: ReactPointerEvent<HTMLCanvasElement>) => {
    if (tool === 'select') return
    event.preventDefault()
    event.currentTarget.setPointerCapture(event.pointerId)
    drawingPointerIdRef.current = event.pointerId
    const point = getNormalizedPoint(event)
    const strokeWidth = tool === 'highlight' ? 18 : tool === 'eraser' ? 22 : 3
    setDraftStroke({
      tool,
      color: brushColor,
      width: strokeWidth,
      points: [point],
    })
  }

  const handleCanvasPointerMove = (event: ReactPointerEvent<HTMLCanvasElement>) => {
    if (drawingPointerIdRef.current !== event.pointerId) return
    const point = getNormalizedPoint(event)
    setDraftStroke((current) => {
      if (!current) return null
      if (current.tool === 'line' || current.tool === 'rect') {
        return { ...current, points: [current.points[0], point] }
      }
      return { ...current, points: [...current.points, point] }
    })
  }

  const selectSlide = useCallback(
    (nextIndex: number) => {
      const maxLen = customSlidesRef.current.length > 0 ? customSlidesRef.current.length : SLIDES.length
      const clamped = Math.max(0, Math.min(maxLen - 1, nextIndex))
      setSlideIndex(clamped)
      if (isStaff) {
        sendWsFrame('slide-change', { slideIndex: clamped, currentPage: clamped })
        scheduleWhiteboardSave(strokesBySlide, clamped, true)
      }
    },
    [isStaff, scheduleWhiteboardSave, sendWsFrame, strokesBySlide],
  )

  const handleUploadSlides = async (fileList: FileList | null) => {
    if (!fileList || fileList.length === 0 || activeSessionId == null || !isStaff) return
    setUploadingSlides(true)
    try {
      const uploaded = await importSlidesForSession(activeSessionId, fileList, (msg) =>
        onNotify(msg),
      )
      setCustomSlides(uploaded)
      customSlidesRef.current = uploaded
      setStrokesBySlide({})
      setSlideIndex(0)
      setShowCourseware(true)
      await saveWhiteboardState(activeSessionId, {
        pagesJson: JSON.stringify({ strokesBySlide: {}, customSlides: uploaded }),
        currentPage: 0,
      })
      onNotify(`Đã tải thành công ${uploaded.length} trang slide lên bài giảng!`)
    } catch (err) {
      onNotify(err instanceof Error ? err.message : 'Không tải được slide lên bài giảng.')
    } finally {
      setUploadingSlides(false)
      if (slideUploadInputRef.current) {
        slideUploadInputRef.current.value = ''
      }
    }
  }

  const handleResetDefaultSlides = async () => {
    if (activeSessionId == null || !isStaff) return
    setCustomSlides([])
    customSlidesRef.current = []
    setSlideIndex(0)
    setSlideMenuOpen(false)
    await saveWhiteboardState(activeSessionId, {
      pagesJson: JSON.stringify({ strokesBySlide, customSlides: [] }),
      currentPage: 0,
    }).catch(() => undefined)
    onNotify('Đã quay về bộ slide mẫu mặc định.')
  }

  const finishStroke = (event: ReactPointerEvent<HTMLCanvasElement>) => {
    if (drawingPointerIdRef.current !== event.pointerId) return
    drawingPointerIdRef.current = null
    if (event.currentTarget.hasPointerCapture(event.pointerId)) {
      event.currentTarget.releasePointerCapture(event.pointerId)
    }
    const completed = draftStroke
    if (!completed) return
    setDraftStroke(null)
    const nextSlideStrokes = [...currentStrokes, completed]
    const nextStrokesBySlide = {
      ...strokesBySlide,
      [slideIndex]: nextSlideStrokes,
    }
    setStrokesBySlide(nextStrokesBySlide)
    setRedoBySlide((prev) => ({ ...prev, [slideIndex]: [] }))
    sendWsFrame('whiteboard-stroke', { slideIndex, stroke: completed })
    scheduleWhiteboardSave(nextStrokesBySlide, slideIndex)
  }

  const handleUndo = () => {
    if (currentStrokes.length === 0) return
    const popped = currentStrokes[currentStrokes.length - 1]
    const nextSlideStrokes = currentStrokes.slice(0, -1)
    const nextStrokesBySlide = {
      ...strokesBySlide,
      [slideIndex]: nextSlideStrokes,
    }
    setStrokesBySlide(nextStrokesBySlide)
    setRedoBySlide((prev) => ({
      ...prev,
      [slideIndex]: [...(prev[slideIndex] ?? []), popped],
    }))
    sendWsFrame('whiteboard-stroke', { slideIndex, strokes: nextSlideStrokes })
    scheduleWhiteboardSave(nextStrokesBySlide, slideIndex, true)
  }

  const handleRedo = () => {
    if (currentRedo.length === 0) return
    const restored = currentRedo[currentRedo.length - 1]
    const nextSlideStrokes = [...currentStrokes, restored]
    const nextStrokesBySlide = {
      ...strokesBySlide,
      [slideIndex]: nextSlideStrokes,
    }
    setRedoBySlide((prev) => ({
      ...prev,
      [slideIndex]: currentRedo.slice(0, -1),
    }))
    setStrokesBySlide(nextStrokesBySlide)
    sendWsFrame('whiteboard-stroke', { slideIndex, stroke: restored })
    scheduleWhiteboardSave(nextStrokesBySlide, slideIndex, true)
  }

  const handleClearBoard = () => {
    if (currentStrokes.length === 0) return
    const nextStrokesBySlide = { ...strokesBySlide, [slideIndex]: [] }
    setStrokesBySlide(nextStrokesBySlide)
    setRedoBySlide((prev) => ({ ...prev, [slideIndex]: [] }))
    sendWsFrame('whiteboard-clear', { slideIndex })
    scheduleWhiteboardSave(nextStrokesBySlide, slideIndex, true)
    onNotify('Đã xóa toàn bộ nét vẽ trên slide hiện tại.')
  }

  const handleToggleAllStudentDraw = async () => {
    if (!isStaff || activeSessionId == null) return
    const nextAllow = !allowStudentDraw
    setAllowStudentDraw(nextAllow)
    sendWsFrame('draw-permission', {
      allowStudentDraw: nextAllow,
      allowedStudentIds,
    })
    try {
      await saveWhiteboardState(activeSessionId, {
        pagesJson: JSON.stringify(strokesBySlide),
        currentPage: slideIndex,
        allowStudentDraw: nextAllow,
        allowedStudentIds,
      })
      onNotify(
        nextAllow
          ? 'Đã cấp quyền viết bảng đen cho toàn bộ lớp học.'
          : 'Đã thu hồi quyền viết bảng đen toàn lớp.',
      )
    } catch {
      // Keep optimistic realtime state
    }
  }

  const handleToggleStudentPen = async (student: SessionParticipant) => {
    if (!isStaff || activeSessionId == null) return
    const studentNumericId = Number(student.id)
    const hasPen = allowedStudentIds.includes(studentNumericId)
    const nextIds = hasPen
      ? allowedStudentIds.filter((id) => id !== studentNumericId)
      : [...allowedStudentIds, studentNumericId]
    setAllowedStudentIds(nextIds)
    sendWsFrame('draw-permission', {
      allowStudentDraw,
      allowedStudentIds: nextIds,
    })
    try {
      await saveWhiteboardState(activeSessionId, {
        pagesJson: JSON.stringify(strokesBySlide),
        currentPage: slideIndex,
        allowStudentDraw,
        allowedStudentIds: nextIds,
      })
      onNotify(
        hasPen
          ? `Đã thu bút bảng đen của ${student.name}.`
          : `Đã cấp bút bảng đen cho ${student.name}.`,
      )
    } catch {
      // Keep optimistic state
    }
  }

  const handleAwardTrophy = (student: SessionParticipant) => {
    if (!isStaff) return
    const key = String(student.id)
    const nextTotal = (trophiesByUser[key] ?? 0) + 1
    setTrophiesByUser((prev) => ({ ...prev, [key]: nextTotal }))
    setTrophyBanner({ name: student.name, total: nextTotal })
    if (trophyBannerTimerRef.current != null) {
      window.clearTimeout(trophyBannerTimerRef.current)
    }
    trophyBannerTimerRef.current = window.setTimeout(() => {
      setTrophyBanner(null)
    }, 3200)
    sendWsFrame('trophy-award', {
      studentId: key,
      studentName: student.name,
      total: nextTotal,
    })
  }

  const broadcastTimer = (next: {
    visible: boolean
    running: boolean
    durationSec: number
    remainingSec: number
  }) => {
    setClassTimer({
      ...next,
      endsAtMs: next.running ? Date.now() + next.remainingSec * 1000 : null,
    })
    sendWsFrame('toolbox-timer', next)
  }

  const handleRandomPickStudent = () => {
    if (!isStaff) return
    const all = sessionState?.participants ?? []
    const students = all.filter((person) => !isParticipantStaff(person.role))
    const pool = students.length > 0 ? students : all
    if (pool.length === 0) {
      onNotify('Chưa có học sinh trong lớp để gọi tên.')
      return
    }
    const chosen = pool[Math.floor(Math.random() * pool.length)]
    setRandomPicked({ name: chosen.name })
    sendWsFrame('random-pick', { name: chosen.name })
  }

  const handleCloseRandomPick = () => {
    setRandomPicked(null)
    if (isStaff) {
      sendWsFrame('random-pick', { name: null })
    }
  }

  const handleStartResponder = () => {
    if (!isStaff) return
    setResponder({ active: true, winnerId: null, winnerName: null })
    sendWsFrame('responder-state', { active: true, winnerId: null, winnerName: null })
  }

  const handleCloseResponder = () => {
    setResponder({ active: false, winnerId: null, winnerName: null })
    if (isStaff) {
      sendWsFrame('responder-state', { active: false, winnerId: null, winnerName: null })
    }
  }

  const handleStudentBuzz = () => {
    if (!responder.active || responder.winnerName) return
    const winnerName = user.fullName || user.email
    setResponder({ active: true, winnerId: user.id, winnerName })
    sendWsFrame('responder-buzz', { userId: user.id, userName: winnerName })
  }

  const handleBoardThemeChange = (nextTheme: BoardTheme, nextCourseware = showCourseware) => {
    setBoardTheme(nextTheme)
    setShowCourseware(nextCourseware)
    if (nextTheme === 'white' && brushColor === '#f8fafc') {
      setBrushColor('#141c24')
    } else if (nextTheme !== 'white' && brushColor === '#141c24') {
      setBrushColor('#f8fafc')
    }
    if (isStaff) {
      sendWsFrame('board-theme', { boardTheme: nextTheme, showCourseware: nextCourseware })
    }
  }

  const toggleFullscreen = async () => {
    try {
      if (document.fullscreenElement) {
        await document.exitFullscreen()
      } else {
        await classroomRef.current?.requestFullscreen()
      }
    } catch {
      onNotify('Không thể mở toàn màn hình trong môi trường này.')
    }
  }

  const handleLeave = async () => {
    leftExplicitlyRef.current = true
    setVideoCallReady(false)
    setVideoToken(null)
    if (activeSessionId != null && joinedSessionRef.current === activeSessionId) {
      joinedSessionRef.current = null
      try {
        await leaveSession(activeSessionId)
      } catch {
        // Vẫn cho rời lớp kể cả khi buổi học đã kết thúc trước đó.
      }
    }
    onLeave()
  }

  const syncAttendanceToggle = async (patch: {
    mic?: boolean
    camera?: boolean
    hand?: boolean
  }) => {
    if (activeSessionId == null || normalizeSessionStatus(sessionState?.session.status) !== 'LIVE') {
      onNotify('Buổi học chưa diễn ra hoặc đã kết thúc.')
      return
    }
    if (patch.mic !== undefined) setMicOn(patch.mic)
    if (patch.camera !== undefined) setCameraOn(patch.camera)
    if (patch.hand !== undefined) setHandRaised(patch.hand)

    try {
      const updated = await updateMyAttendance(activeSessionId, patch)
      setMicOn(updated.mic)
      setCameraOn(updated.camera)
      setHandRaised(updated.hand)
      if (patch.hand !== undefined) {
        onNotify(updated.hand ? 'Bạn đã giơ tay.' : 'Đã hạ tay.')
      }
      void loadSessionState(activeSessionId, true)
    } catch (err) {
      if (patch.mic !== undefined) setMicOn(!patch.mic)
      if (patch.camera !== undefined) setCameraOn(!patch.camera)
      if (patch.hand !== undefined) setHandRaised(!patch.hand)
      onNotify(errorMessage(err, 'Không cập nhật được trạng thái thiết bị.'))
    }
  }

  const handleSendMessage = async () => {
    const text = draft.trim()
    if (!text || activeSessionId == null || sendingMessage) return
    setSendingMessage(true)
    try {
      const sent = await sendSessionMessage(activeSessionId, text)
      setSessionState((current) => {
        if (!current) return current
        const exists = current.messages.some((item) => item.id === sent.id)
        return exists ? current : { ...current, messages: [...current.messages, sent] }
      })
      setDraft('')
    } catch (err) {
      onNotify(errorMessage(err, 'Không gửi được tin nhắn trong lớp.'))
    } finally {
      setSendingMessage(false)
    }
  }

  const handleVotePoll = async (pollId: number, optionId: number) => {
    if (pollBusy) return
    setPollBusy(true)
    try {
      const updatedPoll = await votePoll(pollId, optionId)
      setSessionState((current) => (current ? { ...current, poll: updatedPoll } : current))
    } catch (err) {
      onNotify(errorMessage(err, 'Không ghi nhận được lựa chọn khảo sát.'))
    } finally {
      setPollBusy(false)
    }
  }

  const handleClosePoll = async (pollId: number) => {
    if (pollBusy) return
    setPollBusy(true)
    try {
      const closed = await closePoll(pollId)
      setSessionState((current) => (current ? { ...current, poll: closed } : current))
      onNotify('Đã đóng khảo sát.')
    } catch (err) {
      onNotify(errorMessage(err, 'Không đóng được khảo sát.'))
    } finally {
      setPollBusy(false)
    }
  }

  const handleCreatePoll = async (event: FormEvent) => {
    event.preventDefault()
    if (activeSessionId == null || pollBusy) return
    const cleanQuestion = pollQuestion.trim()
    const cleanOptions = pollOptionInputs.map((item) => item.trim()).filter(Boolean)
    if (!cleanQuestion || cleanOptions.length < 2) {
      onNotify('Cần nhập câu hỏi và ít nhất 2 phương án trả lời.')
      return
    }
    setPollBusy(true)
    try {
      const created = await createPoll(activeSessionId, {
        question: cleanQuestion,
        options: cleanOptions,
      })
      setSessionState((current) => (current ? { ...current, poll: created } : current))
      setPollFormOpen(false)
      setPollQuestion('')
      setPollOptionInputs(['', '', ''])
      onNotify('Đã mở khảo sát mới cho lớp học.')
    } catch (err) {
      onNotify(errorMessage(err, 'Không tạo được khảo sát.'))
    } finally {
      setPollBusy(false)
    }
  }

  const handleMarkAttendance = async (person: SessionParticipant, status: AttendanceStatus) => {
    if (activeSessionId == null) return
    const numericUserId = Number(person.id)
    if (!Number.isFinite(numericUserId)) return
    setMarkingUserId(numericUserId)
    try {
      await markStudentAttendance(activeSessionId, numericUserId, status)
      onNotify(`Đã cập nhật điểm danh ${person.name}: ${attendanceStatusLabel(status)}.`)
      await loadSessionState(activeSessionId, true)
    } catch (err) {
      onNotify(errorMessage(err, 'Không cập nhật được trạng thái điểm danh.'))
    } finally {
      setMarkingUserId(null)
    }
  }

  const handleEndSession = async () => {
    if (activeSessionId == null || endingSession) return
    setEndingSession(true)
    try {
      await endSession(activeSessionId)
      joinedSessionRef.current = null
      leftExplicitlyRef.current = true
      setVideoCallReady(false)
      setVideoToken(null)
      setConfirmEndOpen(false)
      onNotify('Đã kết thúc buổi học và tổng hợp điểm danh.')
      await loadSessionState(activeSessionId, true)
    } catch (err) {
      onNotify(errorMessage(err, 'Không kết thúc được buổi học.'))
    } finally {
      setEndingSession(false)
    }
  }

  const handleToggleRecording = async () => {
    if (!isStaff || activeSessionId == null || recordingBusy) return
    if (!allowRecording) {
      onNotify('Tổ chức đã tắt tính năng ghi hình (FR-ORG-11).')
      return
    }
    const currentlyRecording = Boolean(sessionState?.session?.recording)
    setRecordingBusy(true)
    try {
      if (currentlyRecording) {
        await stopSessionRecording(activeSessionId)
        onNotify('Đã dừng ghi hình buổi học.')
      } else {
        await startSessionRecording(activeSessionId)
        onNotify('Đã bắt đầu ghi hình buổi học (BR-10).')
      }
      await loadSessionState(activeSessionId, true)
    } catch (err) {
      onNotify(errorMessage(err, 'Không thể thay đổi trạng thái ghi hình.'))
    } finally {
      setRecordingBusy(false)
    }
  }

  const handleToggleConsent = async () => {
    if (activeSessionId == null || consentBusy) return
    const nextGranted = !recordingConsent
    setConsentBusy(true)
    try {
      const saved = await submitConsent({
        sessionId: Number(activeSessionId),
        purpose: 'RECORDING',
        granted: nextGranted,
      })
      setRecordingConsent(saved.granted)
      onNotify(
        saved.granted
          ? 'Bạn đã đồng ý cho phép ghi hình buổi học này (BR-10).'
          : 'Bạn đã từ chối đồng thuận ghi hình buổi học này (BR-10).',
      )
    } catch (err) {
      onNotify(errorMessage(err, 'Không lưu được đồng thuận ghi hình.'))
    } finally {
      setConsentBusy(false)
    }
  }

  const handleStartFromEmpty = async (scheduleItem: ScheduleItem) => {
    try {
      await startSession(scheduleItem.id, false)
      onNotify(`Đã bắt đầu buổi học “${scheduleItem.title}”.`)
      setPickedSessionId(scheduleItem.id)
    } catch (err) {
      onNotify(errorMessage(err, 'Không bắt đầu được buổi học.'))
    }
  }

  const participants = useMemo(() => sessionState?.participants ?? [], [sessionState?.participants])
  const staffParticipants = useMemo(
    () => participants.filter((person) => isParticipantStaff(person.role)),
    [participants],
  )
  const studentParticipants = useMemo(
    () => participants.filter((person) => !isParticipantStaff(person.role)),
    [participants],
  )

  const session = sessionState?.session ?? null
  const normalizedSessionStatus = normalizeSessionStatus(session?.status)
  const isLive = normalizedSessionStatus === 'LIVE'
  const activePoll = sessionState?.poll ?? null
  const messages = sessionState?.messages ?? []
  const capacity = classItem?.capacity ?? null
  const visibleStripStudents = studentParticipants.slice(0, 4)
  const extraStripCount = Math.max(0, studentParticipants.length - visibleStripStudents.length)

  const primaryTeacher = staffParticipants[0] ?? null
  const teacherTileName = isStaff
    ? user.fullName
    : primaryTeacher?.name ?? classItem?.teacher ?? 'Giáo viên'
  const teacherTileCameraOn = isStaff ? cameraOn : primaryTeacher?.camera ?? false
  const teacherTileMicOn = isStaff ? micOn : primaryTeacher?.mic ?? false

  // Empty / session selection state when no sessionId & no LIVE session discovered
  if (activeSessionId == null) {
    return (
      <div className="classroom classroom-empty-shell" ref={classroomRef}>
        <header className="classroom-top">
          <div className="classroom-top-left">
            <button
              type="button"
              className="classroom-back"
              onClick={onLeave}
              aria-label="Quay lại"
            >
              <Icon name="arrow_back" size={19}  />
            </button>
            <div className="classroom-title">
              <div className="classroom-title-row">
                <strong>Phòng học trực tuyến</strong>
                <Badge tone="neutral">Chờ buổi học</Badge>
              </div>
              <span>{classItem ? `${classItem.title} • ${classItem.teacher}` : 'Chọn buổi học để tham gia'}</span>
            </div>
          </div>
        </header>

        <main className="classroom-empty-main">
          <div className="classroom-empty-card">
            <span className="classroom-empty-icon">
              <Icon name="videocam" size={26}  />
            </span>
            <h2>
              {discovering
                ? 'Đang tìm buổi học đang diễn ra...'
                : 'Hiện chưa có buổi học nào đang diễn ra'}
            </h2>
            <p>
              {discovering
                ? 'Hệ thống đang kiểm tra lịch dạy tuần này.'
                : 'Chọn một buổi học từ lịch tuần bên dưới hoặc quay lại trang Lịch dạy để bắt đầu buổi học mới.'}
            </p>

            {!discovering && (availableSchedule?.length ?? 0) > 0 && (
              <div className="classroom-session-picker">
                {(availableSchedule ?? [])
                  .filter((item) => item.status !== 'cancelled')
                  .slice(0, 5)
                  .map((item) => (
                    <div className="classroom-session-row" key={item.id}>
                      <div>
                        <strong>{item.title}</strong>
                        <small>
                          {item.className} • {item.start}–{item.end} • {item.room}
                        </small>
                      </div>
                      {item.status === 'live' ? (
                        <button
                          type="button"
                          className="classroom-session-enter"
                          onClick={() => setPickedSessionId(item.id)}
                        >
                          Vào lớp
                        </button>
                      ) : isStaff ? (
                        <button
                          type="button"
                          className="classroom-session-enter"
                          onClick={() => void handleStartFromEmpty(item)}
                        >
                          Bắt đầu &amp; vào lớp
                        </button>
                      ) : (
                        <button
                          type="button"
                          className="classroom-session-secondary"
                          onClick={() => setPickedSessionId(item.id)}
                        >
                          Xem phòng
                        </button>
                      )}
                    </div>
                  ))}
              </div>
            )}

            <button type="button" className="classroom-empty-back" onClick={onLeave}>
              <Icon name="arrow_back" size={16}  /> Quay lại trang chính
            </button>
          </div>
        </main>
      </div>
    )
  }

  return (
    <div
      className={`classroom classin-studio board-theme-${boardTheme} ${isStaff ? 'is-staff' : 'is-student'} ${presenting ? 'is-presenting' : ''}`}
      ref={classroomRef}
    >
      <header className="classroom-top">
        <div className="classroom-top-left">
          <button
            type="button"
            className="classroom-back"
            onClick={() => void handleLeave()}
            aria-label="Rời lớp học"
          >
            <Icon name="arrow_back" size={19}  />
          </button>
          <div className="classroom-title">
            <div className="classroom-title-row">
              <strong>{session?.title || classItem?.title || `Buổi học #${activeSessionId}`}</strong>
              <span className={`classroom-role-badge ${isStaff ? 'is-staff' : 'is-student'}`}>
                {isStaff ? 'Điều khiển lớp học' : 'Chế độ Học sinh'}
              </span>
              <Badge
                tone={
                  normalizedSessionStatus === 'LIVE'
                    ? 'live'
                    : normalizedSessionStatus === 'ENDED'
                      ? 'done'
                      : normalizedSessionStatus === 'CANCELLED'
                        ? 'closed'
                        : 'upcoming'
                }
                dot
              >
                {normalizedSessionStatus === 'LIVE'
                  ? 'Đang học'
                  : normalizedSessionStatus === 'ENDED'
                    ? 'Đã kết thúc'
                    : normalizedSessionStatus === 'CANCELLED'
                      ? 'Đã hủy'
                      : 'Sắp diễn ra'}
              </Badge>
            </div>
            <span>
              {classItem ? `${classItem.title} • ${classItem.teacher}` : `Phòng: ${session?.room || 'Trực tuyến'}`}
              {session?.room && classItem ? ` • ${session.room}` : ''}
            </span>
          </div>
        </div>

        <div className="classroom-top-meta">
          <span className="class-timer">{formatTimer(elapsed)}</span>
          <span className="class-network">
            <Icon name="wifi" size={14}  />{' '}
            {wsConnected
              ? 'Realtime'
              : joined
                ? 'Đã kết nối'
                : isLive
                  ? 'Đang kết nối'
                  : 'Chế độ xem'}
          </span>
          {session?.recording && (
            <span
              className="recording-pill is-recording"
              title="Buổi học đang được ghi hình"
            >
              <Icon name="album" size={13}  /> Đang ghi hình
            </span>
          )}
          {isStudent && (
            <button
              type="button"
              className={`consent-pill ${recordingConsent ? 'is-granted' : ''}`}
              onClick={() => void handleToggleConsent()}
              disabled={consentBusy}
              title="Đồng thuận ghi hình buổi học (BR-10)"
            >
              <Icon name="verified_user" size={13}  />
              {recordingConsent ? 'Đã đồng ý ghi hình' : 'Đồng ý ghi hình'}
            </button>
          )}
          <button
            type="button"
            className="class-people-pill"
            onClick={() => {
              setSideTab('participants')
              setSideOpen(true)
            }}
          >
            <Icon name="group" size={14}  />{' '}
            {capacity != null
              ? `${studentParticipants.length}/${capacity}`
              : `${participants.length}`}
          </button>
          <button
            type="button"
            className="class-top-icon"
            aria-label={isFullscreen ? 'Thu nhỏ toàn màn hình' : 'Toàn màn hình'}
            aria-pressed={isFullscreen}
            onClick={() => void toggleFullscreen()}
          >
            {isFullscreen ? <Icon name="fullscreen_exit" size={17}  /> : <Icon name="fullscreen" size={17}  />}
          </button>
          <button
            type="button"
            className="class-top-icon"
            aria-label={sideOpen ? 'Ẩn bảng bên' : 'Hiện bảng bên'}
            onClick={() => setSideOpen((value) => !value)}
          >
            <Icon name="dock_to_right" size={17}  />
          </button>
        </div>
      </header>

      {loadError && (
        <div className="classroom-error-banner" role="alert">
          <span>{loadError}</span>
          <button type="button" onClick={() => void loadSessionState(activeSessionId, false)}>
            Thử lại
          </button>
        </div>
      )}

      <div className="classroom-body">
        {canDraw && (
          <aside className="tool-rail" aria-label="Công cụ bảng đen ClassIn">
            <span className="tool-rail-label">{isStaff ? 'Bảng' : 'Bút'}</span>
            {BOARD_TOOLS.map((item) => (
              <button
                type="button"
                key={item.id}
                className={`class-tool ${tool === item.id ? 'is-active' : ''}`}
                onClick={() => setTool(item.id)}
                aria-label={item.label}
                aria-pressed={tool === item.id}
                title={item.label}
              >
                <Icon name={item.icon} size={18} />
              </button>
            ))}
            <span className="tool-divider" />
            <div className="board-color-picker" role="group" aria-label="Màu bút vẽ">
              {BOARD_COLORS.map((color) => (
                <button
                  key={color.value}
                  type="button"
                  className={`board-color-swatch ${brushColor === color.value ? 'is-active' : ''}`}
                  style={{ backgroundColor: color.value }}
                  onClick={() => {
                    setBrushColor(color.value)
                    if (tool === 'select' || tool === 'eraser') setTool('pen')
                  }}
                  aria-label={`Màu ${color.label}`}
                  aria-pressed={brushColor === color.value}
                  title={color.label}
                />
              ))}
            </div>
            <span className="tool-divider" />
            <button
              type="button"
              className="class-tool"
              onClick={handleUndo}
              disabled={currentStrokes.length === 0}
              aria-label="Hoàn tác"
              title="Hoàn tác"
            >
              <Icon name="undo" size={18}  />
            </button>
            <button
              type="button"
              className="class-tool"
              onClick={handleRedo}
              disabled={currentRedo.length === 0}
              aria-label="Làm lại"
              title="Làm lại"
            >
              <Icon name="redo" size={18}  />
            </button>
            <button
              type="button"
              className="class-tool"
              onClick={handleClearBoard}
              disabled={currentStrokes.length === 0}
              aria-label="Xóa bảng"
              title="Xóa nét vẽ trên slide này"
            >
              <Icon name="delete" size={17}  />
            </button>
          </aside>
        )}

        <main className="stage">
          <div className="classin-podium-bar" aria-label="Bục giảng và dải camera học sinh ClassIn">
            <div className="podium-card podium-teacher">
              <span className="podium-avatar podium-avatar-teacher">
                {initialsOf(teacherTileName)}
              </span>
              <div className="podium-meta">
                <strong>{shortNameOf(teacherTileName)}</strong>
                <small>
                  <span className="podium-role-tag">Bục giảng</span>
                  {teacherTileCameraOn ? ' • Cam bật' : ' • Cam tắt'}
                </small>
              </div>
              <span className={`podium-mic ${teacherTileMicOn ? 'is-on' : 'is-off'}`}>
                <Icon name={teacherTileMicOn ? 'mic' : 'mic_off'} size={13} />
              </span>
            </div>

            <div className="podium-students-scroll">
              {studentParticipants.length === 0 ? (
                <div className="podium-empty-slot">
                  <Icon name="person_add" size={14} />
                  <span>Đang chờ học sinh vào lớp ({studentParticipants.length})</span>
                </div>
              ) : (
                studentParticipants.map((student, idx) => {
                  const trophyCount = trophiesByUser[String(student.id)] ?? 0
                  const hasPen =
                    allowStudentDraw || allowedStudentIds.includes(Number(student.id))
                  return (
                    <div
                      key={student.id}
                      className={`podium-card podium-student ${student.hand ? 'is-hand-up' : ''} ${hasPen ? 'has-pen' : ''}`}
                    >
                      <span
                        className={`podium-avatar ${AVATAR_TONES[idx % AVATAR_TONES.length]}`}
                      >
                        {initialsOf(student.name)}
                      </span>
                      <div className="podium-meta">
                        <strong>
                          {shortNameOf(student.name)}
                          {Number(student.id) === user.id ? ' (Bạn)' : ''}
                        </strong>
                        <small className="podium-badges">
                          <span className="podium-trophy" title="Số cúp thưởng trong buổi học">
                            🏆 {trophyCount}
                          </span>
                          {hasPen && (
                            <span className="podium-pen-tag" title="Đã được cấp bút bảng đen">
                              ✏️ Bút
                            </span>
                          )}
                          {student.hand && (
                            <span className="podium-hand-tag" title="Đang giơ tay">
                              ✋
                            </span>
                          )}
                        </small>
                      </div>
                      {isStaff ? (
                        <div className="podium-actions">
                          <button
                            type="button"
                            className="podium-action-btn is-trophy"
                            onClick={() => handleAwardTrophy(student)}
                            title={`Tặng cúp thưởng cho ${student.name}`}
                          >
                            🏆
                          </button>
                          <button
                            type="button"
                            className={`podium-action-btn ${hasPen ? 'is-active' : ''}`}
                            onClick={() => void handleToggleStudentPen(student)}
                            title={
                              hasPen
                                ? `Thu bút bảng đen của ${student.name}`
                                : `Cấp bút bảng đen cho ${student.name}`
                            }
                          >
                            <Icon name="edit" size={12} />
                          </button>
                        </div>
                      ) : (
                        <span className={`podium-mic ${student.mic ? 'is-on' : 'is-off'}`}>
                          <Icon name={student.mic ? 'mic' : 'mic_off'} size={12} />
                        </span>
                      )}
                    </div>
                  )
                })
              )}
            </div>
          </div>

          <div className="stage-toolbar">
            <div className="stage-lesson">
              <span className="stage-lesson-mark">C</span>
              <span>
                <small>{classItem?.subject ?? 'Bảng đen tương tác ClassIn'}</small>
                <strong>{showCourseware ? activeSlideTitle : 'Bảng đen viết phấn tự do'}</strong>
              </span>
              {!isStaff && canDraw && (
                <span className="classin-pen-granted-pill">
                  <Icon name="edit" size={12} /> Đã được cấp bút bảng đen
                </span>
              )}
            </div>
            <div className="stage-toolbar-right">
              <div className="classin-board-switcher" role="group" aria-label="Nền bảng học">
                <button
                  type="button"
                  className={`board-theme-pill ${boardTheme === 'chalkboard' ? 'is-active' : ''}`}
                  onClick={() => handleBoardThemeChange('chalkboard')}
                  title="Bảng đen xanh ClassIn"
                >
                  Bảng xanh
                </button>
                <button
                  type="button"
                  className={`board-theme-pill ${boardTheme === 'slate' ? 'is-active' : ''}`}
                  onClick={() => handleBoardThemeChange('slate')}
                  title="Bảng tối Slate"
                >
                  Bảng tối
                </button>
                <button
                  type="button"
                  className={`board-theme-pill ${boardTheme === 'white' ? 'is-active' : ''}`}
                  onClick={() => handleBoardThemeChange('white')}
                  title="Bảng trắng"
                >
                  Bảng trắng
                </button>
              </div>
              <button
                type="button"
                className={`stage-small-button ${videoViewMode === 'gallery' ? 'is-active' : ''}`}
                onClick={() =>
                  setVideoViewMode((prev) => (prev === 'gallery' ? 'dock' : 'gallery'))
                }
                disabled={!videoCallReady || !isLive}
                title="Chuyển giữa Bảng đen ClassIn và Lưới Video kiểu Zoom"
              >
                <Icon name={videoViewMode === 'gallery' ? 'draw' : 'grid_view'} size={14} />
                {videoViewMode === 'gallery' ? 'Về Bảng đen' : 'Lưới Zoom'}
              </button>
              <button
                type="button"
                className={`stage-small-button ${!showCourseware ? 'is-active' : ''}`}
                onClick={() => handleBoardThemeChange(boardTheme, !showCourseware)}
                title="Chuyển giữa Slide bài giảng và Bảng đen trống để viết phấn"
              >
                <Icon name={showCourseware ? 'sticky_note_2' : 'slideshow'} size={14} />
                {showCourseware ? 'Bảng trống' : 'Hiện Slide'}
              </button>
              {isStaff && (
                <>
                  <button
                    type="button"
                    className={`stage-small-button classin-toolbox-btn ${classTimer.visible ? 'is-active' : ''}`}
                    onClick={() =>
                      broadcastTimer({
                        visible: !classTimer.visible,
                        running: !classTimer.visible,
                        durationSec: 180,
                        remainingSec: 180,
                      })
                    }
                    title="Mở đồng hồ đếm ngược 3 phút cho cả lớp"
                  >
                    <Icon name="timer" size={14} /> Đồng hồ
                  </button>
                  <button
                    type="button"
                    className="stage-small-button classin-toolbox-btn"
                    onClick={handleRandomPickStudent}
                    title="Quay chọn ngẫu nhiên 1 học sinh lên bảng"
                  >
                    <Icon name="casino" size={14} /> Gọi tên
                  </button>
                  <button
                    type="button"
                    className={`stage-small-button classin-toolbox-btn ${responder.active ? 'is-active' : ''}`}
                    onClick={handleStartResponder}
                    title="Chuông giành quyền trả lời nhanh"
                  >
                    <Icon name="notifications_active" size={14} /> Chuông
                  </button>
                  <button
                    type="button"
                    className={`stage-small-button classin-toolbox-btn ${allowStudentDraw ? 'is-active' : ''}`}
                    onClick={() => void handleToggleAllStudentDraw()}
                    title="Cho phép hoặc thu quyền viết bảng đen của cả lớp"
                  >
                    <Icon name="draw" size={14} /> {allowStudentDraw ? 'Thu bút' : 'Cấp bút'}
                  </button>
                  <button
                    type="button"
                    className="stage-small-button classin-toolbox-btn"
                    onClick={() => {
                      setSideTab('tasks')
                      setSideOpen(true)
                      setPollFormOpen(true)
                    }}
                    title="Tạo câu hỏi trắc nghiệm nhanh A/B/C/D"
                  >
                    <Icon name="quiz" size={14} /> Poll
                  </button>
                </>
              )}
              <div className="board-zoom-controls" aria-label="Thu phóng bảng trắng">
                <button
                  type="button"
                  className="stage-small-button board-zoom-button"
                  onClick={() => stepZoom(-1)}
                  disabled={zoom <= 50}
                  aria-label="Thu nhỏ bảng trắng"
                  title="Thu nhỏ bảng trắng"
                >
                  <Icon name="zoom_out" size={15}  />
                </button>
                <button
                  type="button"
                  className="stage-small-button board-zoom-label"
                  onClick={resetZoom}
                  aria-label="Đặt lại mức zoom 100%"
                  title="Đặt lại mức zoom 100%"
                >
                  {Math.round(zoom)}%
                </button>
                <button
                  type="button"
                  className="stage-small-button board-zoom-button"
                  onClick={() => stepZoom(1)}
                  disabled={zoom >= 300}
                  aria-label="Phóng to bảng trắng"
                  title="Phóng to bảng trắng"
                >
                  <Icon name="zoom_in" size={15}  />
                </button>
              </div>
              <span className="stage-page">
                Trang {slideIndex + 1} / {totalSlides}
              </span>
              {isStaff && (
                <>
                  <input
                    ref={slideUploadInputRef}
                    type="file"
                    accept="image/*,.pdf"
                    multiple
                    style={{ display: 'none' }}
                    onChange={(e) => void handleUploadSlides(e.target.files)}
                  />
                  <button
                    type="button"
                    className="stage-small-button"
                    disabled={uploadingSlides}
                    onClick={() => slideUploadInputRef.current?.click()}
                    title="Tải slide bài giảng (chọn nhiều ảnh PNG/JPG hoặc file PDF xuất từ PowerPoint/Canva)"
                  >
                    <Icon name="upload_file" size={14} />{' '}
                    {uploadingSlides ? 'Đang tải...' : 'Tải Slide'}
                  </button>
                </>
              )}
              <div className="slide-menu-wrap" onMouseLeave={() => setSlideMenuOpen(false)}>
                <button
                  type="button"
                  className="stage-small-button"
                  aria-haspopup="menu"
                  aria-expanded={slideMenuOpen}
                  onClick={() => setSlideMenuOpen((value) => !value)}
                >
                  <Icon name="grid_view" size={15}  /> Slide
                </button>
                {slideMenuOpen && (
                  <div className="slide-menu" role="menu" aria-label="Danh sách slide">
                    {(customSlides.length > 0 ? customSlides : SLIDES).map((item, index) => (
                      <button
                        key={'id' in item ? item.id : item.title}
                        type="button"
                        role="menuitem"
                        className={index === slideIndex ? 'is-active' : ''}
                        onClick={() => {
                          selectSlide(index)
                          setSlideMenuOpen(false)
                        }}
                      >
                        <span className="slide-menu-index">{index + 1}</span>
                        <span>{item.title}</span>
                      </button>
                    ))}
                    {isStaff && customSlides.length > 0 && (
                      <button
                        type="button"
                        role="menuitem"
                        onClick={() => void handleResetDefaultSlides()}
                      >
                        <span className="slide-menu-index">↺</span>
                        <span>Về slide mẫu mặc định</span>
                      </button>
                    )}
                  </div>
                )}
              </div>
              <button
                type="button"
                className={`stage-small-button ${presenting ? 'is-active' : ''}`}
                aria-pressed={presenting}
                onClick={() => setPresenting((value) => !value)}
              >
                <Icon name="play_arrow" size={14}  /> Trình chiếu
              </button>
            </div>
          </div>

          <div className="board-wrap" ref={boardWrapRef}>
            {trophyBanner && (
              <div className="classin-trophy-toast" role="status">
                <span className="trophy-toast-cup">🏆</span>
                <div>
                  <strong>Chúc mừng {trophyBanner.name}!</strong>
                  <small>Vừa nhận được Cúp thưởng ClassIn • Tổng {trophyBanner.total} cúp</small>
                </div>
              </div>
            )}

            {classTimer.visible && (
              <div className={`classin-timer-widget ${timerRemainingSec === 0 ? 'is-done' : ''}`}>
                <div className="classin-timer-head">
                  <span>⏱️ Đếm ngược lớp học</span>
                  {isStaff && (
                    <button
                      type="button"
                      onClick={() =>
                        broadcastTimer({
                          visible: false,
                          running: false,
                          durationSec: classTimer.durationSec,
                          remainingSec: classTimer.durationSec,
                        })
                      }
                      aria-label="Đóng đồng hồ"
                    >
                      ✕
                    </button>
                  )}
                </div>
                <div className="classin-timer-clock">{formatTimer(timerRemainingSec)}</div>
                {isStaff && (
                  <div className="classin-timer-actions">
                    {[60, 180, 300].map((sec) => (
                      <button
                        key={sec}
                        type="button"
                        onClick={() =>
                          broadcastTimer({
                            visible: true,
                            running: true,
                            durationSec: sec,
                            remainingSec: sec,
                          })
                        }
                      >
                        {sec / 60}p
                      </button>
                    ))}
                    <button
                      type="button"
                      className="is-primary"
                      onClick={() =>
                        broadcastTimer({
                          visible: true,
                          running: !classTimer.running,
                          durationSec: classTimer.durationSec,
                          remainingSec: timerRemainingSec > 0 ? timerRemainingSec : classTimer.durationSec,
                        })
                      }
                    >
                      {classTimer.running ? 'Tạm dừng' : 'Tiếp tục'}
                    </button>
                  </div>
                )}
              </div>
            )}

            {randomPicked && (
              <div className="classin-overlay-card" role="dialog" aria-label="Học sinh được chọn ngẫu nhiên">
                <span className="overlay-kicker">🎲 Vòng quay gọi tên ClassIn</span>
                <strong>{randomPicked.name}</strong>
                <p>Mời lên bảng phát biểu / tương tác!</p>
                {isStaff && (
                  <div className="overlay-actions">
                    <button type="button" onClick={handleRandomPickStudent}>
                      Quay tiếp
                    </button>
                    <button type="button" className="is-ghost" onClick={handleCloseRandomPick}>
                      Đóng
                    </button>
                  </div>
                )}
              </div>
            )}

            {responder.active && (
              <div className="classin-overlay-card is-responder" role="dialog" aria-label="Chuông giành quyền trả lời">
                <span className="overlay-kicker">🔔 Chuông giành quyền trả lời nhanh</span>
                {responder.winnerName ? (
                  <>
                    <strong>⚡ {responder.winnerName}</strong>
                    <p>Đã bấm chuông nhanh nhất và giành quyền trả lời!</p>
                  </>
                ) : isStaff ? (
                  <>
                    <strong>Đang mở chuông...</strong>
                    <p>Đang chờ học sinh bấm chuông nhanh nhất.</p>
                  </>
                ) : (
                  <button
                    type="button"
                    className="classin-buzz-btn"
                    onClick={handleStudentBuzz}
                  >
                    🔔 BẤM CHUÔNG TRẢ LỜI NGAY!
                  </button>
                )}
                {isStaff && (
                  <div className="overlay-actions">
                    <button type="button" onClick={handleStartResponder}>
                      Đặt lại chuông
                    </button>
                    <button type="button" className="is-ghost" onClick={handleCloseResponder}>
                      Kết thúc
                    </button>
                  </div>
                )}
              </div>
            )}
            {videoCallReady && isLive && channelName && videoToken && appId && (
              <Suspense
                fallback={
                  <div className="stage-video-tile">
                    <div className="teacher-video">
                      <div className="video-off">
                        <span>Đang tải video...</span>
                      </div>
                    </div>
                  </div>
                }
              >
                <VideoConference
                  sessionId={String(activeSessionId)}
                  user={user}
                  channelName={channelName}
                  token={videoToken}
                  appId={appId}
                  isVideoCallReady={videoCallReady}
                  micOn={micOn}
                  cameraOn={cameraOn}
                  viewMode={videoViewMode}
                  screenShareRequested={sharing}
                  isStaff={isStaff}
                  participants={participants}
                  screenAnnotations={screenAnnotations}
                  canUndoAnnotation={screenPast.length > 0 || screenAnnotations.length > 0}
                  canRedoAnnotation={screenFuture.length > 0}
                  isReplayingAnnotation={screenReplaying}
                  remoteScreenSharerUid={remoteScreenSharerUid}
                  remoteLaser={remoteLaser}
                  onScreenAnnotationAdd={(stroke) => {
                    stopScreenReplay(false)
                    setScreenPast((past) => [...past, screenAnnotations])
                    setScreenFuture([])
                    setScreenAnnotations((prev) => [...prev, stroke])
                    sendWsFrame('screen-annotate', { kind: 'stroke', source: 'web', stroke })
                  }}
                  onScreenAnnotationUndo={() => {
                    stopScreenReplay(false)
                    if (screenPast.length > 0) {
                      const prevSnap = screenPast[screenPast.length - 1]
                      setScreenPast((past) => past.slice(0, -1))
                      setScreenFuture((fut) => [screenAnnotations, ...fut])
                      setScreenAnnotations(prevSnap)
                      sendWsFrame('screen-annotate-clear', { action: 'sync', source: 'web', strokes: prevSnap })
                    } else if (screenAnnotations.length > 0) {
                      const prevSnap = screenAnnotations.slice(0, -1)
                      setScreenFuture((fut) => [screenAnnotations, ...fut])
                      setScreenAnnotations(prevSnap)
                      sendWsFrame('screen-annotate-clear', { action: 'sync', source: 'web', strokes: prevSnap })
                    }
                  }}
                  onScreenAnnotationRedo={() => {
                    stopScreenReplay(false)
                    if (screenFuture.length === 0) return
                    const nextSnap = screenFuture[0]
                    setScreenFuture((fut) => fut.slice(1))
                    setScreenPast((past) => [...past, screenAnnotations])
                    setScreenAnnotations(nextSnap)
                    sendWsFrame('screen-annotate-clear', { action: 'sync', source: 'web', strokes: nextSnap })
                  }}
                  onScreenAnnotationReplay={() => {
                    if (screenReplaying) {
                      const restored = stopScreenReplay(true)
                      if (restored) {
                        sendWsFrame('screen-annotate-clear', { action: 'sync', source: 'web', strokes: restored })
                      }
                      return
                    }
                    const full =
                      screenAnnotations.length > 0
                        ? screenAnnotations
                        : screenFuture.length > 0
                          ? screenFuture[screenFuture.length - 1]
                          : []
                    if (full.length === 0) return
                    screenReplayTargetRef.current = full
                    setScreenReplaying(true)
                    setScreenAnnotations([])
                    sendWsFrame('screen-annotate-clear', { action: 'sync', source: 'web', strokes: [] })
                    let step = 0
                    screenReplayTimerRef.current = window.setInterval(() => {
                      step += 1
                      const slice = full.slice(0, step)
                      setScreenAnnotations(slice)
                      sendWsFrame('screen-annotate-clear', { action: 'sync', source: 'web', strokes: slice })
                      if (step >= full.length) {
                        if (screenReplayTimerRef.current != null) {
                          window.clearInterval(screenReplayTimerRef.current)
                          screenReplayTimerRef.current = null
                        }
                        setScreenReplaying(false)
                      }
                    }, 340)
                  }}
                  onScreenAnnotationClear={() => {
                    stopScreenReplay(false)
                    if (screenAnnotations.length > 0) {
                      setScreenPast((past) => [...past, screenAnnotations])
                      setScreenFuture([])
                    }
                    setScreenAnnotations([])
                    sendWsFrame('screen-annotate-clear', { action: 'clear', source: 'web' })
                  }}
                  onScreenLaserMove={(point: NormalizedPoint, color: string) => {
                    sendWsFrame('screen-annotate', {
                      kind: 'laser',
                      source: 'web',
                      point,
                      color,
                      authorName: user.fullName,
                    })
                  }}
                  onRemoteControl={(event: RemoteControlEvent, targetUserId: string) => {
                    const numericTarget = Number(targetUserId)
                    sendWsFrame(
                      'remote-control',
                      event,
                      Number.isFinite(numericTarget) ? numericTarget : undefined,
                    )
                  }}
                  onMicChange={(next) => void syncAttendanceToggle({ mic: next })}
                  onCameraChange={(next) => void syncAttendanceToggle({ camera: next })}
                  onScreenShareChange={(next) => {
                    setSharing(next)
                    if (!next) {
                      stopScreenReplay(false)
                      setScreenAnnotations([])
                      setScreenPast([])
                      setScreenFuture([])
                      setRemoteLaser(null)
                      if (isStaff) {
                        closeDesktopHelper()
                      }
                    } else if (isStaff) {
                      openDesktopHelper()
                    }
                    sendWsFrame('screen-share-state', { active: next, userId: user.id })
                  }}
                  onOpenDesktopPen={isStaff ? openDesktopHelper : undefined}
                  onCloseDesktopPen={isStaff ? closeDesktopHelper : undefined}
                  onViewModeChange={(mode) => setVideoViewMode(mode)}
                  onTokenRefresh={handleRefreshVideoToken}
                  onError={(msg) => onNotify(msg)}
                />
              </Suspense>
            )}
            <div
              ref={boardCanvasRef}
              className={`board-canvas surface-${boardTheme} ${!showCourseware ? 'is-free-board' : ''} tool-${canDraw ? tool : 'select'}`}
              style={{ transform: `translate(${pan.x}px, ${pan.y}px) scale(${zoom / 100})` }}
              tabIndex={0}
              role="region"
              aria-label={`Slide ${slideIndex + 1} trên ${totalSlides}: ${activeSlideTitle}. Dùng phím mũi tên trái hoặc phải để chuyển slide. Phím cộng/trừ để phóng/thu bảng trắng, phím 0 để đặt lại 100%.`}
              onPointerDown={handleBoardPointerDown}
              onPointerMove={handleBoardPointerMove}
              onPointerUp={finishBoardPan}
              onPointerCancel={finishBoardPan}
              onKeyDown={(event) => {
                if (event.key === 'ArrowRight') {
                  event.preventDefault()
                  selectSlide(slideIndex + 1)
                }
                if (event.key === 'ArrowLeft') {
                  event.preventDefault()
                  selectSlide(slideIndex - 1)
                }
                if (event.key === '+' || event.key === '=') {
                  event.preventDefault()
                  stepZoom(1)
                }
                if (event.key === '-') {
                  event.preventDefault()
                  stepZoom(-1)
                }
                if (event.key === '0') {
                  event.preventDefault()
                  resetZoom()
                }
              }}
            >
              <div className="board-grid" />
              {showCourseware ? (
              activeCustomSlide ? (
                <div className="board-slide is-uploaded-slide">
                  {slideObjectUrls[activeCustomSlide.downloadUrl] ? (
                    <img
                      src={slideObjectUrls[activeCustomSlide.downloadUrl]}
                      alt={activeCustomSlide.title}
                      className="uploaded-slide-image"
                      draggable={false}
                    />
                  ) : (
                    <div className="uploaded-slide-loading">Đang tải trang slide...</div>
                  )}
                  <div className="slide-footer">
                    <span>{activeCustomSlide.title}</span>
                    <span>
                      Trang {slideIndex + 1} / {totalSlides}
                    </span>
                  </div>
                </div>
              ) : (
              <>
              <div className="board-slide">
                <div className="slide-header">
                  <span className="slide-kicker">{slide.kicker}</span>
                  <h2>{slide.title}</h2>
                  <p>{slide.subtitle}</p>
                </div>

                <div className="slide-content">
                  <div className="slide-formula">
                    <span>{slide.formulaLabel}</span>
                    <strong>
                      {slide.formula} {slide.formulaNote && <em>{slide.formulaNote}</em>}
                    </strong>
                    {slide.rows.map((row) => (
                      <div className="formula-row" key={row.label}>
                        <span>{row.label}</span>
                        <b>{row.value}</b>
                      </div>
                    ))}
                  </div>

                  <div className="slide-graph">
                    <svg viewBox="0 0 330 260" role="img" aria-label="Đồ thị parabol minh họa">
                      <defs>
                        <linearGradient id="boardGraphFill" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="0%" stopColor="#0e7c66" stopOpacity=".22" />
                          <stop offset="100%" stopColor="#0e7c66" stopOpacity="0" />
                        </linearGradient>
                      </defs>
                      <g stroke="#d8dfd7" strokeWidth="1">
                        <path d="M30 30 V230 M30 230 H300" />
                        <path d="M30 70 H300 M30 110 H300 M30 150 H300 M30 190 H300" />
                        <path d="M94 30 V230 M158 30 V230 M222 30 V230 M286 30 V230" />
                      </g>
                      <path
                        d="M52 218 C96 218 92 64 158 64 C224 64 220 218 286 218"
                        fill="none"
                        stroke="#0e7c66"
                        strokeWidth="4"
                        strokeLinecap="round"
                      />
                      <path
                        d="M52 218 C96 218 92 64 158 64 C224 64 220 218 286 218 L286 230 L52 230 Z"
                        fill="url(#boardGraphFill)"
                      />
                      <path
                        d="M158 46 V230"
                        stroke="#f26b5b"
                        strokeWidth="2"
                        strokeDasharray="5 5"
                      />
                      <circle cx="158" cy="64" r="6" fill="#0e7c66" />
                      <circle
                        cx="158"
                        cy="64"
                        r="13"
                        fill="none"
                        stroke="#0e7c66"
                        strokeOpacity=".25"
                      />
                      <text x="172" y="56" fill="#0e7c66" fontSize="14" fontWeight="700">
                        I
                      </text>
                      <text x="168" y="238" fill="#8b978f" fontSize="11">
                        x
                      </text>
                      <text x="18" y="42" fill="#8b978f" fontSize="11">
                        y
                      </text>
                      <text x="42" y="224" fill="#8b978f" fontSize="10">
                        O
                      </text>
                    </svg>
                  </div>
                </div>

                <div className="slide-note">
                  <span className="note-pin" />
                  <strong>Ghi chú bài giảng</strong>
                  <p>{slide.note}</p>
                </div>

                <div className="slide-footer">
                  <span>EduRoom • Bảng trắng tương tác</span>
                  <span>
                    Trang {slideIndex + 1} / {totalSlides}
                  </span>
                </div>
              </div>

              <div className="board-sticky">
                <span>{slide.sticky}</span>
                <strong>{slide.stickyText}</strong>
              </div>
              </>
              )
              ) : (
                <div className="classin-freeboard-watermark" aria-hidden="true">
                  <span>ClassIn Interactive Blackboard • Viết phấn trực tiếp</span>
                </div>
              )}

              <canvas
                ref={canvasRef}
                className={`board-draw-layer ${!canDraw || tool === 'select' ? 'is-passthrough' : ''}`}
                onPointerDown={canDraw ? handleCanvasPointerDown : undefined}
                onPointerMove={canDraw ? handleCanvasPointerMove : undefined}
                onPointerUp={canDraw ? finishStroke : undefined}
                onPointerCancel={canDraw ? finishStroke : undefined}
                aria-label="Lớp vẽ bảng đen tương tác ClassIn"
              />
            </div>

            {!(videoCallReady && isLive && channelName && videoToken && appId) && (
              <div className="stage-video-tile">
                <div className={`teacher-video ${teacherTileCameraOn ? 'is-on' : ''}`}>
                  {teacherTileCameraOn ? (
                    <div className="video-placeholder">
                      <span className="video-avatar">{initialsOf(teacherTileName)}</span>
                      <span className="video-name">{teacherTileName}</span>
                    </div>
                  ) : (
                    <div className="video-off">
                      <Avatar name={teacherTileName} size="lg" />
                      <span>Camera đang tắt</span>
                    </div>
                  )}
                  <span className="video-mic">
                    {teacherTileMicOn ? <Icon name="mic" size={13}  /> : <Icon name="mic_off" size={13}  />}
                  </span>
                </div>
              </div>
            )}

            <div className="stage-students">
              <span className="stage-students-label">
                Học sinh đang tham gia ({studentParticipants.length})
              </span>
              <div className="student-strip">
                {visibleStripStudents.length === 0 ? (
                  <div className="student-tile">
                    <span>Chưa có học sinh vào phòng</span>
                  </div>
                ) : (
                  visibleStripStudents.map((student, index) => (
                    <div className="student-tile" key={student.id}>
                      <span
                        className={`student-avatar ${AVATAR_TONES[index % AVATAR_TONES.length]}`}
                      >
                        {initialsOf(student.name)}
                      </span>
                      <span>{shortNameOf(student.name)}</span>
                      {student.hand && <Icon name="back_hand" size={13} className="hand-raised"  />}
                    </div>
                  ))
                )}
                {extraStripCount > 0 && (
                  <button
                    type="button"
                    className="student-more"
                    onClick={() => {
                      setSideTab('participants')
                      setSideOpen(true)
                    }}
                  >
                    +{extraStripCount}
                  </button>
                )}
              </div>
            </div>
          </div>

          <div className="class-controls">
            <div className="controls-left">
              <button
                type="button"
                className={`control-button ${micOn ? 'is-on' : 'is-off'}`}
                onClick={() => void syncAttendanceToggle({ mic: !micOn })}
                disabled={!isLive}
                aria-label={micOn ? 'Tắt micro' : 'Bật micro'}
                title={micOn ? 'Tắt micro' : 'Bật micro'}
              >
                {micOn ? <Icon name="mic" size={19}  /> : <Icon name="mic_off" size={19}  />}
              </button>
              <button
                type="button"
                className={`control-button ${cameraOn ? 'is-on' : 'is-off'}`}
                onClick={() => void syncAttendanceToggle({ camera: !cameraOn })}
                disabled={!isLive}
                aria-label={cameraOn ? 'Tắt camera' : 'Bật camera'}
                title={cameraOn ? 'Tắt camera' : 'Bật camera'}
              >
                {cameraOn ? <Icon name="videocam" size={19}  /> : <Icon name="videocam_off" size={19}  />}
              </button>
              <button
                type="button"
                className={`control-button ${sharing ? 'is-active' : ''}`}
                onClick={() => {
                  if (!videoCallReady || !isLive) {
                    onNotify('Cần vào buổi học LIVE có kết nối video để chia sẻ màn hình.')
                    return
                  }
                  const next = !sharing
                  setSharing(next)
                  onNotify(
                    next
                      ? 'Đang yêu cầu chia sẻ màn hình qua EduZoom...'
                      : 'Đã dừng chia sẻ màn hình.',
                  )
                }}
                disabled={!isLive}
                aria-label={sharing ? 'Dừng chia sẻ màn hình' : 'Chia sẻ màn hình'}
                title={
                  isStaff
                    ? sharing
                      ? 'Dừng chia sẻ màn hình'
                      : 'Chia sẻ màn hình'
                    : sharing
                      ? 'Dừng chia sẻ bài làm'
                      : 'Chia sẻ màn hình bài làm để giáo viên chữa'
                }
              >
                <Icon name={sharing ? 'stop_screen_share' : 'present_to_all'} size={19}  />
              </button>
            </div>

            <div className="controls-center">
              <button
                type="button"
                className={`control-button ${!isStaff ? 'control-pill-button student-hand-cta' : ''} ${handRaised ? 'is-active hand-active' : ''}`}
                onClick={() => void syncAttendanceToggle({ hand: !handRaised })}
                disabled={!isLive}
                aria-label={handRaised ? 'Hạ tay' : 'Giơ tay'}
                title={handRaised ? 'Hạ tay' : 'Giơ tay'}
              >
                <Icon name="back_hand" size={18}  />
                {!isStaff && <span>{handRaised ? 'Đang giơ tay' : 'Giơ tay'}</span>}
              </button>
              <button
                type="button"
                className={`control-button ${!isStaff ? 'control-pill-button' : ''} ${sideOpen && sideTab === 'tasks' ? 'is-active' : ''}`}
                onClick={() => {
                  setSideTab('tasks')
                  setSideOpen(true)
                }}
                aria-label="Khảo sát lớp học"
                title="Khảo sát lớp học"
              >
                <Icon name="bar_chart" size={18}  />
                {!isStaff && <span>Khảo sát</span>}
              </button>
              <button
                type="button"
                className={`control-button ${!isStaff ? 'control-pill-button' : ''} ${sideOpen && sideTab === 'chat' ? 'is-active' : ''}`}
                onClick={() => {
                  setSideTab('chat')
                  setSideOpen(true)
                }}
                aria-label={isStaff ? 'Trò chuyện lớp học' : 'Hỏi đáp trong lớp'}
                title={isStaff ? 'Trò chuyện lớp học' : 'Hỏi đáp trong lớp'}
              >
                <Icon name="chat_bubble" size={18}  />
                {!isStaff && <span>Hỏi đáp</span>}
              </button>
              {isStudent && (
                <button
                  type="button"
                  className={`control-button control-pill-button student-consent-cta ${recordingConsent ? 'is-granted' : ''}`}
                  onClick={() => void handleToggleConsent()}
                  disabled={consentBusy}
                  title="Đồng thuận ghi hình buổi học (BR-10)"
                >
                  <Icon name="verified_user" size={17}  />
                  <span>{recordingConsent ? 'BR-10: Đã đồng ý' : 'BR-10: Ghi hình'}</span>
                </button>
              )}
              {isStaff && (
                <button
                  type="button"
                  className={`control-button ${sideOpen && sideTab === 'participants' ? 'is-active' : ''}`}
                  onClick={() => {
                    setSideTab('participants')
                    setSideOpen(true)
                  }}
                  aria-label="Danh sách thành viên"
                  title="Danh sách thành viên"
                >
                  <Icon name="group" size={19}  />
                </button>
              )}
            </div>

            <div className="controls-right">
              {isStaff && isLive && (
                <button
                  type="button"
                  className={`control-button control-pill-button recording-toggle-button ${session?.recording ? 'is-recording' : ''}`}
                  onClick={() => void handleToggleRecording()}
                  disabled={recordingBusy || !allowRecording}
                  title={
                    !allowRecording
                      ? 'Tổ chức đã tắt tính năng ghi hình (FR-ORG-11)'
                      : session?.recording
                        ? 'Dừng ghi hình buổi học'
                        : 'Bắt đầu ghi hình buổi học (cần đồng thuận BR-10)'
                  }
                >
                  <Icon name={session?.recording ? 'stop_circle' : 'radio_button_checked'} size={17} />
                  <span>
                    {recordingBusy
                      ? 'Đang xử lý...'
                      : session?.recording
                        ? 'Dừng ghi hình'
                        : 'Ghi hình'}
                  </span>
                </button>
              )}
              {isStaff && isLive && (
                <button
                  type="button"
                  className="end-session-button"
                  onClick={() => setConfirmEndOpen(true)}
                  disabled={endingSession}
                >
                  <Icon name="stop_circle" size={17}  /> Kết thúc buổi
                </button>
              )}
              <button type="button" className="leave-button" onClick={() => void handleLeave()}>
                <Icon name="call_end" size={18}  /> Rời lớp
              </button>
            </div>
          </div>
        </main>

        {sideOpen && (
          <aside className="class-side">
            <div className="class-side-head">
              <div className="side-tabs" role="group" aria-label="Bảng lớp học">
                <button
                  type="button"
                  aria-pressed={sideTab === 'participants'}
                  className={sideTab === 'participants' ? 'is-active' : ''}
                  onClick={() => setSideTab('participants')}
                >
                  <Icon name="group" size={15}  /> Thành viên
                </button>
                <button
                  type="button"
                  aria-pressed={sideTab === 'chat'}
                  className={sideTab === 'chat' ? 'is-active' : ''}
                  onClick={() => setSideTab('chat')}
                >
                  <Icon name="chat_bubble" size={15}  /> {isStaff ? 'Chat' : 'Hỏi đáp'}
                  {messages.length > 0 && <span className="side-badge">{messages.length}</span>}
                </button>
                <button
                  type="button"
                  aria-pressed={sideTab === 'tasks'}
                  className={sideTab === 'tasks' ? 'is-active' : ''}
                  onClick={() => setSideTab('tasks')}
                >
                  <Icon name="assignment_turned_in" size={15}  /> Bình chọn
                </button>
              </div>
              <button
                type="button"
                className="side-close"
                onClick={() => setSideOpen(false)}
                aria-label="Đóng bảng bên"
              >
                <Icon name="close" size={16}  />
              </button>
            </div>

            {sideTab === 'participants' && (
              <div className="side-body">
                {loadingState && participants.length === 0 ? (
                  <p className="side-empty-note">Đang tải danh sách thành viên...</p>
                ) : (
                  <>
                    <div className="side-section-head">
                      <span>Giáo viên &amp; trợ giảng</span>
                      <Badge tone="soft">{staffParticipants.length}</Badge>
                    </div>
                    <div className="participant-list">
                      {staffParticipants.length === 0 ? (
                        <p className="side-empty-note">Chưa có giáo viên trong phòng.</p>
                      ) : (
                        staffParticipants.map((person) => (
                          <div className="participant" key={person.id}>
                            <Avatar name={person.name} size="sm" />
                            <span className="participant-copy">
                              <strong>
                                {person.name}
                                {Number(person.id) === user.id ? ' (Bạn)' : ''}
                              </strong>
                              <small>
                                {String(person.role).toLowerCase() === 'assistant'
                                  ? 'Trợ giảng'
                                  : 'Giáo viên'}
                              </small>
                            </span>
                            <span className={`participant-mic ${person.mic ? 'is-on' : ''}`}>
                              {person.mic ? <Icon name="mic" size={13}  /> : <Icon name="mic_off" size={13}  />}
                            </span>
                          </div>
                        ))
                      )}
                    </div>

                    <div className="side-section-head participant-head">
                      <span>Học sinh</span>
                      <span className="side-count">
                        {capacity != null
                          ? `${studentParticipants.length}/${capacity}`
                          : studentParticipants.length}
                      </span>
                    </div>
                    <div className="participant-list">
                      {studentParticipants.length === 0 ? (
                        <p className="side-empty-note">Chưa có học sinh tham gia buổi học này.</p>
                      ) : (
                        studentParticipants.map((person) => {
                          const normalizedStatus = normalizeAttendanceStatus(person.attendanceStatus)
                          const isMarking = markingUserId === Number(person.id)
                          const studentTrophies = trophiesByUser[String(person.id)] ?? 0
                          const studentHasPen =
                            allowStudentDraw || allowedStudentIds.includes(Number(person.id))
                          return (
                            <div className="participant participant-student" key={person.id}>
                              <Avatar name={person.name} size="sm" />
                              <span className="participant-copy">
                                <strong>
                                  {person.name}
                                  {Number(person.id) === user.id ? ' (Bạn)' : ''}
                                  {studentTrophies > 0 ? ` • 🏆${studentTrophies}` : ''}
                                </strong>
                                <small>
                                  {person.hand
                                    ? 'Đang giơ tay • '
                                    : ''}
                                  {studentHasPen ? '✏️ Có bút bảng • ' : ''}
                                  {attendanceStatusLabel(normalizedStatus)}
                                  {person.durationMinutes > 0
                                    ? ` • ${person.durationMinutes}p`
                                    : ''}
                                </small>
                              </span>
                              {person.hand && (
                                <span className="participant-hand" title="Đang giơ tay">
                                  <Icon name="back_hand" size={13}  />
                                </span>
                              )}
                              {isStaff && (
                                <div className="participant-classin-tools">
                                  <button
                                    type="button"
                                    className="participant-mini-btn"
                                    onClick={() => handleAwardTrophy(person)}
                                    title={`Tặng cúp cho ${person.name}`}
                                  >
                                    🏆
                                  </button>
                                  <button
                                    type="button"
                                    className={`participant-mini-btn ${studentHasPen ? 'is-active' : ''}`}
                                    onClick={() => void handleToggleStudentPen(person)}
                                    title={studentHasPen ? 'Thu bút bảng đen' : 'Cấp bút bảng đen'}
                                  >
                                    ✏️
                                  </button>
                                </div>
                              )}
                              {isStaff ? (
                                <select
                                  className="participant-attendance-select"
                                  aria-label={`Điểm danh ${person.name}`}
                                  value={normalizedStatus}
                                  disabled={isMarking}
                                  onChange={(event) =>
                                    void handleMarkAttendance(
                                      person,
                                      event.target.value as AttendanceStatus,
                                    )
                                  }
                                >
                                  {ATTENDANCE_OPTIONS.map((opt) => (
                                    <option key={opt.value} value={opt.value}>
                                      {opt.label}
                                    </option>
                                  ))}
                                </select>
                              ) : (
                                <span className={`participant-mic ${person.mic ? 'is-on' : ''}`}>
                                  {person.mic ? <Icon name="mic" size={13}  /> : <Icon name="mic_off" size={13}  />}
                                </span>
                              )}
                            </div>
                          )
                        })
                      )}
                    </div>
                  </>
                )}

                {isStudent && (
                  <div className="side-consent-box">
                    <div className="side-consent-head">
                      <Icon name="verified_user" size={15}  />
                      <strong>Đồng thuận ghi hình (BR-10)</strong>
                    </div>
                    <p>
                      Trạng thái:{' '}
                      <b>{recordingConsent ? 'Đã đồng ý ghi hình' : 'Chưa đồng ý ghi hình'}</b>
                    </p>
                    <button
                      type="button"
                      className="side-action-button"
                      onClick={() => void handleToggleConsent()}
                      disabled={consentBusy}
                    >
                      {consentBusy
                        ? 'Đang lưu...'
                        : recordingConsent
                          ? 'Rút lại đồng thuận ghi hình'
                          : 'Đồng ý ghi hình buổi học này'}
                    </button>
                  </div>
                )}
              </div>
            )}

            {sideTab === 'chat' && (
              <div className="side-body side-chat">
                <div className="side-section-head">
                  <span>Trò chuyện lớp học</span>
                  <span className="side-count">{messages.length} tin nhắn</span>
                </div>
                <div className="class-chat-list" ref={chatListRef}>
                  {messages.length === 0 ? (
                    <p className="side-empty-note">
                      Chưa có tin nhắn nào trong buổi học này. Hãy bắt đầu cuộc trò chuyện!
                    </p>
                  ) : (
                    messages.map((message) => (
                      <div
                        className={`class-chat-message ${message.mine ? 'is-mine' : ''}`}
                        key={message.id}
                      >
                        {!message.mine && <Avatar name={message.author} size="xs" />}
                        <div>
                          <span className="class-chat-author">
                            {message.mine ? 'Bạn' : message.author} <small>{message.time}</small>
                          </span>
                          <p>{message.text}</p>
                        </div>
                      </div>
                    ))
                  )}
                </div>
                <div className="class-chat-compose">
                  <input
                    value={draft}
                    onChange={(event) => setDraft(event.target.value)}
                    onKeyDown={(event) => {
                      if (event.key === 'Enter' && !event.shiftKey) {
                        event.preventDefault()
                        void handleSendMessage()
                      }
                    }}
                    placeholder="Nhắn cho lớp..."
                    aria-label="Nhắn cho lớp"
                    disabled={sendingMessage}
                  />
                  <button
                    type="button"
                    className="class-chat-send"
                    onClick={() => void handleSendMessage()}
                    disabled={!draft.trim() || sendingMessage}
                    aria-label="Gửi tin nhắn"
                  >
                    <Icon name="send" size={15}  />
                  </button>
                </div>
              </div>
            )}

            {sideTab === 'tasks' && (
              <div className="side-body">
                <div className="side-section-head">
                  <span>Khảo sát nhanh</span>
                  {activePoll && (
                    <Badge tone={activePoll.status === 'OPEN' ? 'live' : 'closed'} dot>
                      {activePoll.status === 'OPEN' ? 'Đang mở' : 'Đã đóng'}
                    </Badge>
                  )}
                </div>

                {activePoll ? (
                  <div className="poll-card">
                    <div className="poll-head">
                      <span className="poll-icon">
                        <Icon name="bar_chart" size={16}  />
                      </span>
                      <div>
                        <strong>Câu hỏi khảo sát</strong>
                        <small>{activePoll.question}</small>
                      </div>
                    </div>
                    <div className="poll-options">
                      {activePoll.options.map((option) => {
                        const percent =
                          activePoll.totalVotes > 0
                            ? Math.round((option.votes / activePoll.totalVotes) * 100)
                            : 0
                        return (
                          <button
                            type="button"
                            key={option.id}
                            className={`poll-option ${option.selectedByMe ? 'is-selected' : ''}`}
                            disabled={activePoll.status !== 'OPEN' || pollBusy}
                            onClick={() => void handleVotePoll(activePoll.id, option.id)}
                          >
                            <span className="poll-letter">{option.letter}</span>
                            <span className="poll-text">{option.text}</span>
                            <span className="poll-votes">
                              {option.votes} ({percent}%)
                            </span>
                            <span className="poll-bar" style={{ width: `${percent}%` }} />
                            {option.selectedByMe && <Icon name="check" size={14} className="poll-check"  />}
                          </button>
                        )
                      })}
                    </div>
                    <div className="poll-footer">
                      <span>
                        {activePoll.answeredCount}/{activePoll.totalStudents || studentParticipants.length}{' '}
                        học sinh đã trả lời
                      </span>
                      {isStaff && activePoll.status === 'OPEN' && (
                        <button
                          type="button"
                          onClick={() => void handleClosePoll(activePoll.id)}
                          disabled={pollBusy}
                        >
                          Đóng khảo sát
                        </button>
                      )}
                    </div>
                  </div>
                ) : (
                  <p className="side-empty-note">Chưa có khảo sát nào được mở trong buổi học này.</p>
                )}

                {isStaff && (
                  <>
                    {!pollFormOpen ? (
                      <button
                        type="button"
                        className="side-action-button"
                        onClick={() => setPollFormOpen(true)}
                      >
                        <Icon name="add" size={15}  /> Tạo khảo sát mới
                      </button>
                    ) : (
                      <form className="poll-create-form" onSubmit={(event) => void handleCreatePoll(event)}>
                        <div className="poll-create-head">
                          <strong>Tạo khảo sát mới</strong>
                          <button
                            type="button"
                            onClick={() => setPollFormOpen(false)}
                            aria-label="Đóng biểu mẫu khảo sát"
                          >
                            <Icon name="close" size={14}  />
                          </button>
                        </div>
                        <input
                          value={pollQuestion}
                          onChange={(event) => setPollQuestion(event.target.value)}
                          placeholder="Nhập câu hỏi khảo sát..."
                          aria-label="Câu hỏi khảo sát"
                        />
                        <div className="poll-create-options">
                          {pollOptionInputs.map((opt, idx) => (
                            <div className="poll-create-option-row" key={idx}>
                              <input
                                value={opt}
                                onChange={(event) => {
                                  const next = [...pollOptionInputs]
                                  next[idx] = event.target.value
                                  setPollOptionInputs(next)
                                }}
                                placeholder={`Phương án ${String.fromCharCode(65 + idx)}`}
                                aria-label={`Phương án ${String.fromCharCode(65 + idx)}`}
                              />
                              {pollOptionInputs.length > 2 && (
                                <button
                                  type="button"
                                  onClick={() =>
                                    setPollOptionInputs((curr) => curr.filter((_, i) => i !== idx))
                                  }
                                  aria-label="Xóa phương án"
                                >
                                  <Icon name="close" size={13}  />
                                </button>
                              )}
                            </div>
                          ))}
                        </div>
                        {pollOptionInputs.length < 6 && (
                          <button
                            type="button"
                            className="poll-add-option"
                            onClick={() => setPollOptionInputs((curr) => [...curr, ''])}
                          >
                            <Icon name="add" size={13}  /> Thêm phương án
                          </button>
                        )}
                        <div className="poll-create-actions">
                          <button
                            type="button"
                            className="poll-cancel-btn"
                            onClick={() => setPollFormOpen(false)}
                            disabled={pollBusy}
                          >
                            Hủy
                          </button>
                          <button type="submit" className="poll-submit-btn" disabled={pollBusy}>
                            {pollBusy ? 'Đang tạo...' : 'Mở khảo sát'}
                          </button>
                        </div>
                      </form>
                    )}
                  </>
                )}

                <div className="side-note">
                  <Icon name="verified_user" size={15}  />
                  <span>
                    {session?.recording
                      ? 'Buổi học đang được ghi hình theo chính sách đồng thuận BR-10.'
                      : 'Buổi học hiện không bật ghi hình.'}
                  </span>
                </div>
              </div>
            )}
          </aside>
        )}
      </div>

      {handRaised && (
        <div className="raised-hand-toast">
          <Icon name="back_hand" size={15}  /> Bạn đã giơ tay
        </div>
      )}

      {confirmEndOpen && (
        <div className="classroom-modal-overlay" onClick={() => setConfirmEndOpen(false)}>
          <div
            className="classroom-modal-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="classroom-end-title"
            onClick={(event) => event.stopPropagation()}
          >
            <h3 id="classroom-end-title">Kết thúc buổi học?</h3>
            <p>
              Toàn bộ thời lượng tham gia của học sinh sẽ được chốt vào bảng điểm danh và buổi học
              chuyển sang trạng thái <strong>Đã kết thúc</strong>.
            </p>
            <div className="classroom-modal-actions">
              <button
                type="button"
                className="classroom-modal-cancel"
                onClick={() => setConfirmEndOpen(false)}
                disabled={endingSession}
              >
                Hủy
              </button>
              <button
                type="button"
                className="classroom-modal-danger"
                onClick={() => void handleEndSession()}
                disabled={endingSession}
              >
                {endingSession ? 'Đang kết thúc...' : 'Xác nhận kết thúc'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}
