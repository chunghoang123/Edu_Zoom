import { requestAiChat } from '../api/client'
import type {
  ClassItem,
  CreateClassInput,
  CreateQuestionInput,
  CreateSessionInput,
  QuestionDifficulty,
  QuestionType,
} from '../types'

export interface AiQuestionDraft {
  id: string
  selected: boolean
  type: QuestionType
  difficulty: QuestionDifficulty
  subject: string
  grade?: string
  topic?: string
  content: string
  options: string[]
  correctAnswer: string
  correctAnswers?: string[]
  explanation: string
  points: number
}

export interface AiClassDraft {
  title: string
  subject: string
  grade: string
  time: string
  schedule: string
  capacity: number
}

export interface AiSessionDraft {
  classId: number
  className: string
  title: string
  date: string // YYYY-MM-DD
  startTime: string // HH:mm
  endTime: string // HH:mm
  room: string
}

export type AiProposedAction =
  | { kind: 'questions'; items: AiQuestionDraft[] }
  | { kind: 'class'; item: AiClassDraft }
  | { kind: 'session'; item: AiSessionDraft }

export interface AiAssistantResult {
  reply: string
  action?: AiProposedAction
  provider: 'nvidia' | 'local'
  model?: string
  warning?: string
}

export interface AiAssistantConfig {
  nvidiaApiKey?: string
  nvidiaModel?: string
  useServerAi?: boolean
}

function makeDraftId(prefix: string, idx: number): string {
  return `${prefix}-${Date.now()}-${idx}-${Math.random().toString(36).slice(2, 6)}`
}

function pad2(n: number): string {
  return String(n).padStart(2, '0')
}

function toIsoDate(d: Date): string {
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
}

function addDays(base: Date, days: number): Date {
  const next = new Date(base)
  next.setDate(next.getDate() + days)
  return next
}

function addMinutes(hhmm: string, minutes: number): string {
  const [h = 8, m = 0] = hhmm.split(':').map((v) => Number(v))
  const total = Math.min(23 * 60 + 55, Math.max(0, h * 60 + m + minutes))
  return `${pad2(Math.floor(total / 60))}:${pad2(total % 60)}`
}

export function buildLocalIsoDateTime(date: string, time: string): string {
  const cleanTime = time.length === 5 ? `${time}:00` : time
  return `${date}T${cleanTime}`
}

export function toCreateQuestionPayload(
  draft: AiQuestionDraft,
  organizationId?: number | null,
): CreateQuestionInput {
  return {
    organizationId: organizationId ?? null,
    subject: draft.subject.trim() || null,
    grade: draft.grade?.trim() || null,
    topic: draft.topic?.trim() || null,
    type: draft.type,
    difficulty: draft.difficulty,
    content: draft.content.trim(),
    prompt: draft.content.trim(),
    options:
      draft.type === 'SINGLE_CHOICE' || draft.type === 'MULTIPLE_CHOICE'
        ? draft.options.filter((o) => o.trim().length > 0)
        : draft.type === 'TRUE_FALSE'
          ? ['Đúng', 'Sai']
          : undefined,
    correctAnswer:
      draft.type === 'ESSAY' ? null : draft.correctAnswer.trim() || null,
    correctAnswers:
      draft.type === 'MULTIPLE_CHOICE'
        ? (draft.correctAnswers?.length ? draft.correctAnswers : [draft.correctAnswer]).filter(Boolean)
        : null,
    explanation: draft.explanation.trim() || null,
    points: Math.max(0.25, Number(draft.points) || 1),
  }
}

export function toCreateClassPayload(
  draft: AiClassDraft,
  organizationId?: number,
): CreateClassInput {
  return {
    title: draft.title.trim(),
    subject: draft.subject.trim() || 'Toán học',
    grade: draft.grade.trim() || 'Lớp 10A1',
    time: draft.time.trim() || '19:00',
    schedule: draft.schedule.trim() || 'Thứ 3, Thứ 5',
    capacity: Math.max(1, Math.min(500, Number(draft.capacity) || 35)),
    organizationId,
  }
}

export function toCreateSessionPayload(draft: AiSessionDraft): CreateSessionInput {
  return {
    classId: draft.classId,
    title: draft.title.trim() || 'Buổi học trực tuyến',
    startsAt: buildLocalIsoDateTime(draft.date, draft.startTime),
    endsAt: buildLocalIsoDateTime(draft.date, draft.endTime),
    room: draft.room.trim() || 'Phòng trực tuyến 01',
  }
}

// ---------------------------------------------------------------------------
// Built-in Vietnamese Question Bank Templates (Zero-Key Smart Mode)
// ---------------------------------------------------------------------------

interface QuestionSeed {
  subject: string
  keywords: string[]
  grade: string
  topic: string
  type: QuestionType
  difficulty: QuestionDifficulty
  content: string
  options: string[]
  correctAnswer: string
  explanation: string
  points: number
}

const BUILTIN_QUESTION_SEEDS: QuestionSeed[] = [
  // Toán học
  {
    subject: 'Toán học',
    keywords: ['toan', 'ham so', 'bac hai', 'parabol', 'phuong trinh', 'dai so'],
    grade: 'Lớp 10',
    topic: 'Hàm số bậc hai',
    type: 'SINGLE_CHOICE',
    difficulty: 'EASY',
    content: 'Tọa độ đỉnh của parabol y = x² - 4x + 3 là điểm nào sau đây?',
    options: ['I(2; -1)', 'I(-2; -1)', 'I(2; 1)', 'I(4; 3)'],
    correctAnswer: 'I(2; -1)',
    explanation: 'Hoành độ đỉnh x = -b/(2a) = 4/2 = 2; tung độ y = 2² - 4·2 + 3 = -1.',
    points: 1,
  },
  {
    subject: 'Toán học',
    keywords: ['toan', 'ham so', 'bac hai', 'parabol', 'dong bien', 'nghich bien'],
    grade: 'Lớp 10',
    topic: 'Hàm số bậc hai',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'Hàm số y = -x² + 2x + 5 đồng biến trên khoảng nào dưới đây?',
    options: ['(-∞; 1)', '(1; +∞)', '(-∞; -1)', '(-1; +∞)'],
    correctAnswer: '(-∞; 1)',
    explanation: 'Vì a = -1 < 0 và hoành độ đỉnh x = -b/(2a) = 1 nên hàm số đồng biến trên (-∞; 1).',
    points: 1,
  },
  {
    subject: 'Toán học',
    keywords: ['toan', 'tap xac dinh', 'ham so', 'can'],
    grade: 'Lớp 10',
    topic: 'Tập xác định hàm số',
    type: 'SINGLE_CHOICE',
    difficulty: 'EASY',
    content: 'Tập xác định của hàm số y = √(2x - 6) là:',
    options: ['[3; +∞)', '(3; +∞)', '(-∞; 3]', 'ℝ \\ {3}'],
    correctAnswer: '[3; +∞)',
    explanation: 'Biểu thức dưới dấu căn không âm khi 2x - 6 ≥ 0 ⇔ x ≥ 3.',
    points: 1,
  },
  {
    subject: 'Toán học',
    keywords: ['toan', 'vecto', 'hinh hoc', 'toa do'],
    grade: 'Lớp 10',
    topic: 'Vectơ trong mặt phẳng',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'Cho hai vectơ a = (2; -1) và b = (3; 4). Tích vô hướng a · b bằng bao nhiêu?',
    options: ['2', '10', '-2', '14'],
    correctAnswer: '2',
    explanation: 'a · b = 2·3 + (-1)·4 = 6 - 4 = 2.',
    points: 1,
  },
  {
    subject: 'Toán học',
    keywords: ['toan', 'bat phuong trinh', 'tam thuc', 'bac hai'],
    grade: 'Lớp 10',
    topic: 'Bất phương trình bậc hai',
    type: 'SINGLE_CHOICE',
    difficulty: 'HARD',
    content: 'Tập nghiệm của bất phương trình x² - 5x + 6 ≤ 0 là:',
    options: ['[2; 3]', '(2; 3)', '(-∞; 2] ∪ [3; +∞)', '[1; 6]'],
    correctAnswer: '[2; 3]',
    explanation: 'Tam thức có hai nghiệm x = 2 và x = 3, hệ số a = 1 > 0 nên x² - 5x + 6 ≤ 0 trên [2; 3].',
    points: 1.5,
  },

  // Vật lý
  {
    subject: 'Vật lý',
    keywords: ['ly', 'vat ly', 'chuyen dong', 'van toc', 'gia toc', 'newton', 'luc'],
    grade: 'Lớp 10',
    topic: 'Động học',
    type: 'SINGLE_CHOICE',
    difficulty: 'EASY',
    content: 'Trong chuyển động thẳng biến đổi đều, đại lượng nào sau đây không đổi theo thời gian?',
    options: ['Gia tốc', 'Vận tốc tức thời', 'Quãng đường đi được', 'Tọa độ của vật'],
    correctAnswer: 'Gia tốc',
    explanation: 'Chuyển động thẳng biến đổi đều có vectơ gia tốc không đổi về cả hướng và độ lớn.',
    points: 1,
  },
  {
    subject: 'Vật lý',
    keywords: ['ly', 'vat ly', 'newton', 'luc', 'khoi luong'],
    grade: 'Lớp 10',
    topic: 'Định luật Newton',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'Một vật khối lượng 2 kg chịu tác dụng của hợp lực 6 N. Gia tốc của vật có độ lớn là:',
    options: ['3 m/s²', '12 m/s²', '0,33 m/s²', '4 m/s²'],
    correctAnswer: '3 m/s²',
    explanation: 'Theo định luật II Newton: a = F / m = 6 / 2 = 3 m/s².',
    points: 1,
  },
  {
    subject: 'Vật lý',
    keywords: ['ly', 'vat ly', 'roi tu do', 'gia toc'],
    grade: 'Lớp 10',
    topic: 'Sự rơi tự do',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'Một vật rơi tự do không vận tốc đầu từ độ cao h với g = 10 m/s². Sau 3 giây vật đi được quãng đường là:',
    options: ['45 m', '30 m', '90 m', '15 m'],
    correctAnswer: '45 m',
    explanation: 'Quãng đường rơi tự do: s = ½gt² = 0,5 · 10 · 3² = 45 m.',
    points: 1,
  },

  // Tiếng Anh
  {
    subject: 'Tiếng Anh',
    keywords: ['anh', 'tieng anh', 'english', 'thi', 'ngu phap', 'tense', 'grammar'],
    grade: 'Lớp 10',
    topic: 'Ngữ pháp tiếng Anh',
    type: 'SINGLE_CHOICE',
    difficulty: 'EASY',
    content: 'Choose the correct verb form: She ______ in Hanoi since 2020.',
    options: ['has lived', 'lived', 'is living', 'lives'],
    correctAnswer: 'has lived',
    explanation: 'Dấu hiệu "since 2020" dùng thì hiện tại hoàn thành (has/have + V3/ed).',
    points: 1,
  },
  {
    subject: 'Tiếng Anh',
    keywords: ['anh', 'tieng anh', 'english', 'dieu kien', 'conditional', 'ngu phap'],
    grade: 'Lớp 10',
    topic: 'Câu điều kiện',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'If it ______ tomorrow, we will stay at home and review our lessons.',
    options: ['rains', 'will rain', 'rained', 'is raining'],
    correctAnswer: 'rains',
    explanation: 'Câu điều kiện loại 1: If + S + V(hiện tại đơn), S + will + V(nguyên mẫu).',
    points: 1,
  },
  {
    subject: 'Tiếng Anh',
    keywords: ['anh', 'tieng anh', 'english', 'bi dong', 'passive', 'ngu phap'],
    grade: 'Lớp 10',
    topic: 'Câu bị động',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'The new science library ______ by the school principal last month.',
    options: ['was opened', 'opened', 'is opened', 'has opened'],
    correctAnswer: 'was opened',
    explanation: 'Câu bị động thì quá khứ đơn ("last month"): was/were + V3/ed.',
    points: 1,
  },

  // Hóa học
  {
    subject: 'Hóa học',
    keywords: ['hoa', 'hoa hoc', 'nguyen tu', 'bang tuan hoan', 'mol', 'axit'],
    grade: 'Lớp 10',
    topic: 'Cấu tạo nguyên tử',
    type: 'SINGLE_CHOICE',
    difficulty: 'EASY',
    content: 'Hạt nhân nguyên tử được cấu tạo bởi những loại hạt cơ bản nào?',
    options: ['Proton và neutron', 'Proton và electron', 'Neutron và electron', 'Chỉ có proton'],
    correctAnswer: 'Proton và neutron',
    explanation: 'Hạt nhân nguyên tử gồm proton mang điện dương và neutron không mang điện.',
    points: 1,
  },
  {
    subject: 'Hóa học',
    keywords: ['hoa', 'hoa hoc', 'electron', 'lop vo', 'nguyen tu'],
    grade: 'Lớp 10',
    topic: 'Cấu hình electron',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'Số electron tối đa có thể chứa trong phân lớp p là bao nhiêu?',
    options: ['6', '2', '10', '14'],
    correctAnswer: '6',
    explanation: 'Phân lớp s tối đa 2e, p tối đa 6e, d tối đa 10e, f tối đa 14e.',
    points: 1,
  },

  // Tin học / Lập trình
  {
    subject: 'Tin học',
    keywords: ['tin', 'tin hoc', 'lap trinh', 'python', 'java', 'thuat toan', 'code', 'it'],
    grade: 'Lớp 10',
    topic: 'Lập trình cơ bản',
    type: 'SINGLE_CHOICE',
    difficulty: 'EASY',
    content: 'Trong ngôn ngữ lập trình Python, kiểu dữ liệu nào dùng để lưu trữ giá trị đúng/sai?',
    options: ['bool', 'int', 'str', 'float'],
    correctAnswer: 'bool',
    explanation: 'Kiểu bool trong Python nhận một trong hai giá trị True hoặc False.',
    points: 1,
  },
  {
    subject: 'Tin học',
    keywords: ['tin', 'tin hoc', 'lap trinh', 'thuat toan', 'vong lap', 'python'],
    grade: 'Lớp 10',
    topic: 'Cấu trúc lặp',
    type: 'SINGLE_CHOICE',
    difficulty: 'MEDIUM',
    content: 'Độ phức tạp thời gian của thuật toán tìm kiếm nhị phân (Binary Search) trên mảng đã sắp xếp n phần tử là:',
    options: ['O(log n)', 'O(n)', 'O(n²)', 'O(1)'],
    correctAnswer: 'O(log n)',
    explanation: 'Mỗi bước tìm kiếm nhị phân chia đôi khoảng tìm kiếm nên mất tối đa ⌈log₂ n⌉ bước.',
    points: 1,
  },
]

function normalizeVi(input: string): string {
  return input
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
}

function detectSubject(norm: string): string {
  if (/\b(toan|ham so|parabol|vecto|hinh hoc|dai so|giai tich|phuong trinh)\b/.test(norm)) return 'Toán học'
  if (/\b(vat ly|ly|newton|dong hoc|dien|quang|co hoc)\b/.test(norm)) return 'Vật lý'
  if (/\b(hoa hoc|hoa|nguyen tu|axit|bazo|huu co)\b/.test(norm)) return 'Hóa học'
  if (/\b(tieng anh|english|anh van|ngu phap|tense|ielts)\b/.test(norm)) return 'Tiếng Anh'
  if (/\b(tin hoc|lap trinh|python|java|thuat toan|web|react)\b/.test(norm)) return 'Tin học'
  if (/\b(ngu van|van hoc|van|tho|truyen)\b/.test(norm)) return 'Ngữ văn'
  if (/\b(lich su|su)\b/.test(norm)) return 'Lịch sử'
  if (/\b(sinh hoc|sinh|te bao|di truyen)\b/.test(norm)) return 'Sinh học'
  return 'Tổng hợp'
}

function detectGrade(raw: string): string {
  const m = raw.match(/(?:lớp|khối)\s*([0-9]{1,2}[a-zA-Z0-9]*)/i)
  if (m) return `Lớp ${m[1].toUpperCase()}`
  const numOnly = raw.match(/\b(6|7|8|9|10|11|12)\b/)
  if (numOnly) return `Lớp ${numOnly[1]}`
  return 'Lớp 10A1'
}

function detectDifficulty(norm: string): QuestionDifficulty {
  if (/\b(kho|nang cao|van dung cao|hard)\b/.test(norm)) return 'HARD'
  if (/\b(de|co ban|nhan biet|easy)\b/.test(norm)) return 'EASY'
  return 'MEDIUM'
}

function detectQuestionType(norm: string): QuestionType {
  if (/\b(tu luan|essay)\b/.test(norm)) return 'ESSAY'
  if (/\b(dung sai|dung\/sai|true false)\b/.test(norm)) return 'TRUE_FALSE'
  if (/\b(nhieu dap an|multi)\b/.test(norm)) return 'MULTIPLE_CHOICE'
  if (/\b(tra loi ngan|dien khuyet|short|fill)\b/.test(norm)) return 'FILL_IN_BLANK'
  return 'SINGLE_CHOICE'
}

function extractTopic(raw: string): string {
  const match = raw.match(/(?:về|chủ đề|bài|chương|phần)\s+([^,.;\n]+)/i)
  if (match && match[1].trim().length >= 2) {
    return match[1].trim().replace(/^(là|của)\s+/i, '')
  }
  return ''
}

function parseTimeFromText(raw: string): string | null {
  const m = raw.match(/\b([01]?\d|2[0-3])\s*(?::|h|giờ)\s*([0-5]\d)?\b/i)
  if (!m) return null
  const h = pad2(Number(m[1]))
  const min = pad2(m[2] ? Number(m[2]) : 0)
  return `${h}:${min}`
}

function parseDateFromText(raw: string, norm: string): string {
  const now = new Date()
  const dmy = raw.match(/\b(\d{1,2})[/-](\d{1,2})(?:[/-](\d{2,4}))?\b/)
  if (dmy) {
    const day = Number(dmy[1])
    const month = Number(dmy[2])
    const year = dmy[3]
      ? dmy[3].length === 2
        ? 2000 + Number(dmy[3])
        : Number(dmy[3])
      : now.getFullYear()
    if (month >= 1 && month <= 12 && day >= 1 && day <= 31) {
      return `${year}-${pad2(month)}-${pad2(day)}`
    }
  }
  if (/\b(ngay kia)\b/.test(norm)) return toIsoDate(addDays(now, 2))
  if (/\b(ngay mai|mai)\b/.test(norm)) return toIsoDate(addDays(now, 1))
  if (/\b(hom nay|nay)\b/.test(norm)) return toIsoDate(now)

  const weekdayMatch = norm.match(/\bthu\s*([2-7])\b/)
  if (weekdayMatch) {
    const targetJsDay = Number(weekdayMatch[1]) - 1 // Thu 2 -> 1 .. Thu 7 -> 6
    const diff = (targetJsDay - now.getDay() + 7) % 7 || 7
    return toIsoDate(addDays(now, diff))
  }
  if (/\bchu nhat\b/.test(norm)) {
    const diff = (0 - now.getDay() + 7) % 7 || 7
    return toIsoDate(addDays(now, diff))
  }
  return toIsoDate(addDays(now, 1))
}

function generateLocalQuestions(raw: string, norm: string): AiQuestionDraft[] {
  const countMatch = raw.match(/\b(\d{1,2})\s*(?:câu|cau|question)/i)
  const count = Math.max(1, Math.min(10, countMatch ? Number(countMatch[1]) : 3))
  const subject = detectSubject(norm)
  const grade = detectGrade(raw)
  const difficulty = detectDifficulty(norm)
  const qType = detectQuestionType(norm)
  const topic = extractTopic(raw) || subject

  const drafts: AiQuestionDraft[] = []

  // First pull matching curated seeds when SINGLE_CHOICE
  if (qType === 'SINGLE_CHOICE') {
    const matched = BUILTIN_QUESTION_SEEDS.filter(
      (s) =>
        s.subject === subject ||
        s.keywords.some((kw) => norm.includes(kw)),
    )
    for (let i = 0; i < Math.min(count, matched.length); i++) {
      const s = matched[i]
      drafts.push({
        id: makeDraftId('q', i),
        selected: true,
        type: s.type,
        difficulty: norm.includes('kho') || norm.includes('de') ? difficulty : s.difficulty,
        subject: s.subject,
        grade,
        topic: topic || s.topic,
        content: s.content,
        options: [...s.options],
        correctAnswer: s.correctAnswer,
        explanation: s.explanation,
        points: s.points,
      })
    }
  }

  // Fill remaining count with clean structured templates tailored to topic & type
  const aspectLabels = [
    'khái niệm trọng tâm',
    'tính chất đặc trưng',
    'ứng dụng thực tế',
    'bài tập vận dụng',
    'phân tích tình huống',
    'so sánh và nhận biết',
    'tổng hợp kiến thức',
    'kiểm tra nhanh',
    'mở rộng nâng cao',
    'ôn tập củng cố',
  ]

  while (drafts.length < count) {
    const idx = drafts.length
    const aspect = aspectLabels[idx % aspectLabels.length]
    if (qType === 'TRUE_FALSE') {
      drafts.push({
        id: makeDraftId('q', idx),
        selected: true,
        type: 'TRUE_FALSE',
        difficulty,
        subject,
        grade,
        topic,
        content: `Nhận định về ${topic} (${aspect}): Phát biểu chuẩn theo sách giáo khoa ${subject} ${grade} là đúng hay sai?`,
        options: ['Đúng', 'Sai'],
        correctAnswer: 'Đúng',
        explanation: `Ôn lại phần ${aspect} của chủ đề ${topic} (${subject}).`,
        points: 1,
      })
    } else if (qType === 'ESSAY') {
      drafts.push({
        id: makeDraftId('q', idx),
        selected: true,
        type: 'ESSAY',
        difficulty,
        subject,
        grade,
        topic,
        content: `Trình bày chi tiết ${aspect} của chủ đề "${topic}" (${subject} – ${grade}) và nêu một ví dụ minh họa.`,
        options: [],
        correctAnswer: '',
        explanation: `Học sinh cần nêu rõ lý thuyết cốt lõi về ${topic} và phân tích được ví dụ cụ thể.`,
        points: 2,
      })
    } else if (qType === 'FILL_IN_BLANK') {
      drafts.push({
        id: makeDraftId('q', idx),
        selected: true,
        type: 'FILL_IN_BLANK',
        difficulty,
        subject,
        grade,
        topic,
        content: `Điền từ khóa / công thức chính liên quan đến ${aspect} trong chủ đề "${topic}" (${subject}): ______`,
        options: [],
        correctAnswer: topic,
        explanation: `Đáp án cần nêu chính xác khái niệm cốt lõi của ${topic}.`,
        points: 1,
      })
    } else {
      const optA = `Đáp án đúng về ${aspect} của ${topic}`
      const optB = `Phát biểu chưa đầy đủ về ${topic}`
      const optC = `Nhầm lẫn thường gặp khi học ${topic}`
      const optD = `Khái niệm thuộc chuyên đề khác trong ${subject}`
      drafts.push({
        id: makeDraftId('q', idx),
        selected: true,
        type: qType,
        difficulty,
        subject,
        grade,
        topic,
        content: `Câu hỏi ${idx + 1} (${subject} – ${grade}): Nhận định nào sau đây là chính xác nhất về ${aspect} của "${topic}"?`,
        options: [optA, optB, optC, optD],
        correctAnswer: optA,
        correctAnswers: qType === 'MULTIPLE_CHOICE' ? [optA] : undefined,
        explanation: `Bạn có thể chỉnh sửa nhanh nội dung hoặc nhập Gemini API Key trong nút ⚙ để AI sinh câu hỏi chuyên sâu hơn.`,
        points: 1,
      })
    }
  }

  return drafts
}

function generateLocalClass(raw: string, norm: string): AiClassDraft {
  const subject = detectSubject(norm) === 'Tổng hợp' ? 'Toán học' : detectSubject(norm)
  const grade = detectGrade(raw)
  const time = parseTimeFromText(raw) ?? '19:00'

  // Extract schedule days
  const days: string[] = []
  const dayMatches = norm.matchAll(/\bthu\s*([2-7])\b/g)
  for (const m of dayMatches) {
    const label = `Thứ ${m[1]}`
    if (!days.includes(label)) days.push(label)
  }
  if (/\bchu nhat\b/.test(norm)) days.push('Chủ nhật')
  const schedule = days.length > 0 ? days.join(', ') : 'Thứ 3, Thứ 5'

  const capMatch = raw.match(/(?:sĩ số|tối đa|sức chứa)\s*(\d{1,3})/i)
  const capacity = capMatch ? Math.max(5, Math.min(200, Number(capMatch[1]))) : 35

  const topic = extractTopic(raw)
  const quoted = raw.match(/[“"]([^”"]+)[”"]/)
  const title = quoted
    ? quoted[1].trim()
    : topic
      ? `${subject} – ${topic}`
      : `${subject} ${grade.replace(/^Lớp\s+/i, '')} – Lớp tương tác`

  return {
    title,
    subject,
    grade,
    time,
    schedule,
    capacity,
  }
}

function generateLocalSession(raw: string, norm: string, classes: ClassItem[]): AiSessionDraft | null {
  if (classes.length === 0) return null

  // Try matching a class by title, subject, or grade
  let matchedClass = classes[0]
  let bestScore = -1
  for (const cls of classes) {
    const tokens = normalizeVi(`${cls.title} ${cls.subject} ${cls.grade}`).split(/\s+/).filter((t) => t.length >= 2)
    let score = 0
    for (const tk of tokens) {
      if (norm.includes(tk)) score += 1
    }
    if (score > bestScore) {
      bestScore = score
      matchedClass = cls
    }
  }

  const date = parseDateFromText(raw, norm)
  const startTime = parseTimeFromText(raw) ?? '19:00'
  const durMatch = raw.match(/(\d{2,3})\s*(?:phút|phut|p\b)/i)
  const duration = durMatch ? Math.max(15, Math.min(240, Number(durMatch[1]))) : 90
  const endTime = addMinutes(startTime, duration)

  const roomMatch = raw.match(/phòng\s+([^,.;\n]+)/i)
  const room = roomMatch ? `Phòng ${roomMatch[1].trim()}` : 'Phòng trực tuyến 01'

  const topic = extractTopic(raw)
  const quoted = raw.match(/[“"]([^”"]+)[”"]/)
  const title = quoted
    ? quoted[1].trim()
    : topic
      ? topic
      : `Buổi học ${matchedClass.title}`

  return {
    classId: Number(matchedClass.id),
    className: `${matchedClass.title} (${matchedClass.grade})`,
    title,
    date,
    startTime,
    endTime,
    room,
  }
}

function runLocalAssistant(prompt: string, classes: ClassItem[]): AiAssistantResult {
  const norm = normalizeVi(prompt)

  const wantsQuestion = /\b(cau hoi|trac nghiem|ngan hang|de thi|tu luan|dung sai|quiz|sinh cau|tao cau)\b/.test(norm)
  const wantsSession = /\b(buoi hoc|lich hoc|lap lich|len lich|ca hoc|tiet hoc|lich day)\b/.test(norm)
  const wantsClass = /\b(lop hoc|phong hoc|tao lop|mo lop|lop moi|tao phong)\b/.test(norm)

  if (wantsQuestion) {
    const items = generateLocalQuestions(prompt, norm)
    return {
      provider: 'local',
      reply: `Mình đã soạn sẵn **${items.length} câu hỏi** theo yêu cầu của bạn. Bạn kiểm tra lại, tích chọn câu muốn dùng rồi bấm **Lưu vào ngân hàng đề** nhé!`,
      action: { kind: 'questions', items },
    }
  }

  if (wantsSession) {
    const draft = generateLocalSession(prompt, norm, classes)
    if (!draft) {
      return {
        provider: 'local',
        reply: 'Hiện chưa có lớp học nào để gắn buổi học. Bạn hãy nhắn **"Tạo lớp học mới..."** trước để mình lập lớp rồi tạo buổi học nhé!',
      }
    }
    return {
      provider: 'local',
      reply: `Mình đã chuẩn bị lịch **buổi học** cho lớp **${draft.className}**. Bạn có thể chỉnh nhanh thông tin ngay trên thẻ bên dưới rồi bấm **Tạo buổi học**!`,
      action: { kind: 'session', item: draft },
    }
  }

  if (wantsClass) {
    const draft = generateLocalClass(prompt, norm)
    return {
      provider: 'local',
      reply: `Mình đã điền sẵn thông tin **phòng học / lớp học mới**. Bạn kiểm tra hoặc sửa lại trực tiếp rồi bấm **Tạo lớp học** nhé!`,
      action: { kind: 'class', item: draft },
    }
  }

  return {
    provider: 'local',
    reply:
      'Xin chào! Mình là **Trợ lý AI EduRoom**. Mình có thể giúp bạn tạo nhanh:\n' +
      '• **Câu hỏi ngân hàng đề**: *"Tạo 3 câu hỏi trắc nghiệm Toán 10 về hàm số bậc hai"*\n' +
      '• **Phòng học / Lớp học**: *"Tạo lớp Toán 10 nâng cao, khối 10A2, Thứ 3 và Thứ 5 lúc 19:00"*\n' +
      '• **Buổi học**: *"Lập lịch buổi học lớp Toán 10 ngày mai lúc 19:30, 90 phút, chủ đề Ôn tập giữa kỳ"*',
  }
}

// ---------------------------------------------------------------------------
// NVIDIA NIM (Qwen 4) Integration via Backend Proxy (/api/ai/chat)
// ---------------------------------------------------------------------------

interface AiStructuredJsonResponse {
  reply?: string
  intent?: 'questions' | 'class' | 'session' | 'chat'
  questions?: Array<{
    type?: QuestionType
    difficulty?: QuestionDifficulty
    subject?: string
    grade?: string
    topic?: string
    content?: string
    options?: string[]
    correctAnswer?: string
    explanation?: string
    points?: number
  }>
  classDraft?: Partial<AiClassDraft>
  sessionDraft?: Partial<AiSessionDraft>
}

function extractJsonObject(raw: string): AiStructuredJsonResponse {
  const cleaned = raw
    .replace(/<think>[\s\S]*?<\/think>/gi, '')
    .replace(/```json\s*/gi, '')
    .replace(/```/g, '')
    .trim()
  const firstBrace = cleaned.indexOf('{')
  const lastBrace = cleaned.lastIndexOf('}')
  if (firstBrace === -1 || lastBrace === -1 || lastBrace <= firstBrace) {
    throw new Error('AI không trả về đúng định dạng JSON.')
  }
  return JSON.parse(cleaned.slice(firstBrace, lastBrace + 1)) as AiStructuredJsonResponse
}

async function callNvidiaQwenAssistant(
  prompt: string,
  classes: ClassItem[],
  apiKey: string | undefined,
  model: string,
): Promise<AiAssistantResult> {
  const today = toIsoDate(new Date())
  const classSummary = classes
    .slice(0, 20)
    .map((c) => `{ "id": ${Number(c.id)}, "title": "${c.title}", "subject": "${c.subject}", "grade": "${c.grade}" }`)
    .join(', ')

  const systemInstruction = `Bạn là Trợ lý AI của hệ thống dạy học trực tuyến EduRoom.
Hôm nay là ngày ${today} (định dạng YYYY-MM-DD).
Danh sách lớp học hiện có của giáo viên: [${classSummary}].

Hãy phân tích yêu cầu tiếng Việt của giáo viên và CHỈ trả về DUY NHẤT 1 đối tượng JSON hợp lệ (không giải thích thêm bên ngoài JSON) theo schema sau:
{
  "reply": "Câu trả lời ngắn gọn, thân thiện bằng tiếng Việt",
  "intent": "questions" | "class" | "session" | "chat",
  "questions": [
    {
      "type": "SINGLE_CHOICE" | "MULTIPLE_CHOICE" | "TRUE_FALSE" | "FILL_IN_BLANK" | "ESSAY",
      "difficulty": "EASY" | "MEDIUM" | "HARD",
      "subject": "Tên môn học",
      "grade": "Lớp ...",
      "topic": "Chủ đề",
      "content": "Nội dung câu hỏi rõ ràng, chính xác học thuật",
      "options": ["Đáp án 1", "Đáp án 2", "Đáp án 3", "Đáp án 4"],
      "correctAnswer": "Nội dung khớp chính xác với 1 phần tử trong options (hoặc Đúng/Sai)",
      "explanation": "Giải thích ngắn gọn",
      "points": 1
    }
  ],
  "classDraft": {
    "title": "Tên lớp học",
    "subject": "Môn học",
    "grade": "Lớp 10A1",
    "time": "19:00",
    "schedule": "Thứ 3, Thứ 5",
    "capacity": 35
  },
  "sessionDraft": {
    "classId": 1,
    "className": "Tên lớp khớp danh sách",
    "title": "Tiêu đề buổi học",
    "date": "YYYY-MM-DD",
    "startTime": "HH:mm",
    "endTime": "HH:mm",
    "room": "Phòng trực tuyến 01"
  }
}
Quy tắc:
- Chỉ điền mảng/trường tương ứng với intent. Nếu là "questions", tạo đúng số lượng giáo viên yêu cầu (mặc định 3, tối đa 10), câu hỏi phải chuẩn kiến thức phổ thông/đại học Việt Nam.
- Nếu là "session", chọn classId đúng từ danh sách lớp học hiện có; giờ dùng định dạng 24h HH:mm.`

  const res = await requestAiChat({
    systemPrompt: systemInstruction,
    prompt,
    model,
    apiKey: apiKey?.trim() || undefined,
    temperature: 0.35,
    maxTokens: 3072,
  })

  const parsed = extractJsonObject(res.content)

  if (parsed.intent === 'questions' && Array.isArray(parsed.questions) && parsed.questions.length > 0) {
    const items: AiQuestionDraft[] = parsed.questions.map((q, idx) => ({
      id: makeDraftId('nq', idx),
      selected: true,
      type: q.type ?? 'SINGLE_CHOICE',
      difficulty: q.difficulty ?? 'MEDIUM',
      subject: q.subject ?? 'Tổng hợp',
      grade: q.grade ?? 'Lớp 10',
      topic: q.topic ?? '',
      content: q.content ?? `Câu hỏi ${idx + 1}`,
      options: Array.isArray(q.options) ? q.options : [],
      correctAnswer: q.correctAnswer ?? (Array.isArray(q.options) ? q.options[0] ?? '' : ''),
      explanation: q.explanation ?? '',
      points: Number(q.points) || 1,
    }))
    return {
      provider: 'nvidia',
      model: res.model,
      reply: parsed.reply || `Qwen 4 đã soạn sẵn ${items.length} câu hỏi. Bạn xem lại và lưu vào ngân hàng đề nhé!`,
      action: { kind: 'questions', items },
    }
  }

  if (parsed.intent === 'class' && parsed.classDraft) {
    const d = parsed.classDraft
    return {
      provider: 'nvidia',
      model: res.model,
      reply: parsed.reply || 'Qwen 4 đã chuẩn bị thông tin lớp học mới cho bạn.',
      action: {
        kind: 'class',
        item: {
          title: d.title || 'Lớp học mới',
          subject: d.subject || 'Toán học',
          grade: d.grade || 'Lớp 10A1',
          time: d.time || '19:00',
          schedule: d.schedule || 'Thứ 3, Thứ 5',
          capacity: Number(d.capacity) || 35,
        },
      },
    }
  }

  if (parsed.intent === 'session' && parsed.sessionDraft && classes.length > 0) {
    const d = parsed.sessionDraft
    const matched = classes.find((c) => Number(c.id) === Number(d.classId)) ?? classes[0]
    return {
      provider: 'nvidia',
      model: res.model,
      reply: parsed.reply || 'Qwen 4 đã chuẩn bị lịch buổi học mới cho bạn.',
      action: {
        kind: 'session',
        item: {
          classId: Number(matched.id),
          className: `${matched.title} (${matched.grade})`,
          title: d.title || `Buổi học ${matched.title}`,
          date: d.date || toIsoDate(addDays(new Date(), 1)),
          startTime: d.startTime || '19:00',
          endTime: d.endTime || '20:30',
          room: d.room || 'Phòng trực tuyến 01',
        },
      },
    }
  }

  return {
    provider: 'nvidia',
    model: res.model,
    reply: parsed.reply || 'Mình đã nhận yêu cầu nhưng chưa rõ bạn muốn tạo câu hỏi, lớp học hay buổi học. Bạn nói rõ hơn giúp mình nhé!',
  }
}

export async function askAiAssistant(
  prompt: string,
  classes: ClassItem[],
  config: AiAssistantConfig,
): Promise<AiAssistantResult> {
  const shouldCallNvidia = Boolean(config.useServerAi || config.nvidiaApiKey?.trim())
  if (shouldCallNvidia) {
    try {
      return await callNvidiaQwenAssistant(
        prompt,
        classes,
        config.nvidiaApiKey,
        config.nvidiaModel?.trim() || 'qwen/qwen4-35b-a3b',
      )
    } catch (err) {
      const fallback = runLocalAssistant(prompt, classes)
      return {
        ...fallback,
        warning:
          err instanceof Error
            ? `Không gọi được NVIDIA Qwen 4 (${err.message}). Đã tự chuyển sang Chế độ nhanh tích hợp.`
            : 'Không gọi được NVIDIA Qwen 4. Đã tự chuyển sang Chế độ nhanh tích hợp.',
      }
    }
  }
  return runLocalAssistant(prompt, classes)
}
