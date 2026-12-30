import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Icon } from '../components/Icon'
import { Badge } from '../components/ui'
import { useDialogFocus } from '../hooks/useDialogFocus'
import {
  ApiError,
  createExam,
  createQuestion,
  deleteExam,
  deleteQuestion,
  fetchExamAttemptDetail,
  fetchExamAttempts,
  fetchExamDetail,
  fetchExams,
  fetchQuestions,
  gradeExamAttempt,
  saveExamAnswers,
  startExamAttempt,
  submitExamAttempt,
  updateExamStatus,
  updateQuestion,
} from '../api/client'
import type {
  AuthUser,
  ClassItem,
  ExamAnswerInput,
  ExamAttemptItem,
  ExamItem,
  ExamQuestionItem,
  ExamStatus,
  ParentLinkItem,
  QuestionDifficulty,
  QuestionItem,
  QuestionType,
} from '../types'

export interface ExamsPageProps {
  user: AuthUser
  classes: ClassItem[]
  activeOrgId?: number | null
  activeChild?: ParentLinkItem | null
  search?: string
  onReloadData: () => Promise<void>
  onNotify: (message: string) => void
}

type StaffTab = 'exams' | 'questions'
type ExamFilter = 'ALL' | ExamStatus

const examStatusMeta: Record<
  ExamStatus,
  { label: string; tone: 'open' | 'grading' | 'closed' | 'urgent' }
> = {
  DRAFT: { label: 'Bản nháp', tone: 'closed' },
  PUBLISHED: { label: 'Đã phát hành', tone: 'open' },
  OPEN: { label: 'Đang mở', tone: 'open' },
  CLOSED: { label: 'Đã đóng', tone: 'closed' },
  RESULTS_PUBLISHED: { label: 'Đã công bố điểm', tone: 'grading' },
  ARCHIVED: { label: 'Lưu trữ', tone: 'closed' },
}

const questionTypeLabels: Record<QuestionType, string> = {
  SINGLE_CHOICE: 'Một đáp án',
  MULTIPLE_CHOICE: 'Nhiều đáp án',
  TRUE_FALSE: 'Đúng / Sai',
  FILL_IN_BLANK: 'Điền khuyết',
  ESSAY: 'Tự luận',
}

const difficultyLabels: Record<string, string> = {
  EASY: 'Dễ',
  MEDIUM: 'Trung bình',
  HARD: 'Khó',
}

function formatSeconds(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds))
  const mins = Math.floor(safe / 60)
  const secs = safe % 60
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}

function formatDateTime(iso?: string | null): string {
  if (!iso) return '—'
  try {
    return new Intl.DateTimeFormat('vi-VN', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    }).format(new Date(iso))
  } catch {
    return iso
  }
}

function resolveQuestionType(q: ExamQuestionItem): QuestionType {
  return q.type ?? q.question?.type ?? 'SINGLE_CHOICE'
}

function resolveQuestionPrompt(q: ExamQuestionItem): string {
  return q.content ?? q.prompt ?? q.question?.content ?? q.question?.prompt ?? ''
}

function resolveQuestionOptions(q: ExamQuestionItem): string[] {
  const opts = q.options ?? q.question?.options
  if (Array.isArray(opts) && opts.length > 0) return opts
  if (resolveQuestionType(q) === 'TRUE_FALSE') return ['TRUE', 'FALSE']
  return []
}

export function ExamsPage({
  user,
  classes,
  activeOrgId,
  activeChild,
  search = '',
  onNotify,
}: ExamsPageProps) {
  const canManage = user.role === 'ADMIN' || user.role === 'TEACHER'
  const isParent = user.role === 'PARENT'
  const isStudent = user.role === 'STUDENT'

  const [staffTab, setStaffTab] = useState<StaffTab>('exams')
  const [statusFilter, setStatusFilter] = useState<ExamFilter>('ALL')
  const [localSearch, setLocalSearch] = useState('')

  const [exams, setExams] = useState<ExamItem[]>([])
  const [questions, setQuestions] = useState<QuestionItem[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<string | null>(null)

  // Modal tạo kỳ thi
  const [createExamOpen, setCreateExamOpen] = useState(false)
  const [examClassId, setExamClassId] = useState('')
  const [examTitle, setExamTitle] = useState('')
  const [examDesc, setExamDesc] = useState('')
  const [examDuration, setExamDuration] = useState('45')
  const [examMaxAttempts, setExamMaxAttempts] = useState('1')
  const [examShuffle, setExamShuffle] = useState(true)
  const [examInitialStatus, setExamInitialStatus] = useState<ExamStatus>('OPEN')
  const [selectedQuestionIds, setSelectedQuestionIds] = useState<number[]>([])
  const [creatingExam, setCreatingExam] = useState(false)
  const [createExamError, setCreateExamError] = useState<string | null>(null)

  // Modal thêm / sửa câu hỏi
  const [createQuestionOpen, setCreateQuestionOpen] = useState(false)
  const [editingQuestion, setEditingQuestion] = useState<QuestionItem | null>(null)
  const [qType, setQType] = useState<QuestionType>('SINGLE_CHOICE')
  const [qDifficulty, setQDifficulty] = useState<QuestionDifficulty>('MEDIUM')
  const [qPoints, setQPoints] = useState('1')
  const [qPrompt, setQPrompt] = useState('')
  const [qOptionsText, setQOptionsText] = useState('Đáp án A\nĐáp án B\nĐáp án C\nĐáp án D')
  const [qCorrectText, setQCorrectText] = useState('Đáp án A')
  const [qExplanation, setQExplanation] = useState('')
  const [creatingQuestion, setCreatingQuestion] = useState(false)
  const [createQuestionError, setCreateQuestionError] = useState<string | null>(null)

  // Modal quản lý kỳ thi & chấm bài (Staff)
  const [managedExam, setManagedExam] = useState<ExamItem | null>(null)
  const [attempts, setAttempts] = useState<ExamAttemptItem[]>([])
  const [attemptsLoading, setAttemptsLoading] = useState(false)
  const [selectedAttempt, setSelectedAttempt] = useState<ExamAttemptItem | null>(null)
  const [essayScoreDrafts, setEssayScoreDrafts] = useState<Record<number, string>>({})
  const [attemptFeedbackDraft, setAttemptFeedbackDraft] = useState('')
  const [gradingAttempt, setGradingAttempt] = useState(false)
  const [updatingStatus, setUpdatingStatus] = useState(false)
  const [deletingExamId, setDeletingExamId] = useState<number | null>(null)

  // Modal làm bài / xem kết quả (Student)
  const [takingExam, setTakingExam] = useState<ExamItem | null>(null)
  const [activeAttempt, setActiveAttempt] = useState<ExamAttemptItem | null>(null)
  const [examQuestions, setExamQuestions] = useState<ExamQuestionItem[]>([])
  const [answerMap, setAnswerMap] = useState<
    Record<number, { answer?: string; selectedOptions?: string[]; textAnswer?: string }>
  >({})
  const [remainingSeconds, setRemainingSeconds] = useState<number | null>(null)
  const [savingDraft, setSavingDraft] = useState(false)
  const [submittingAttempt, setSubmittingAttempt] = useState(false)
  const [attemptError, setAttemptError] = useState<string | null>(null)

  const createExamDialogRef = useDialogFocus(createExamOpen, () => setCreateExamOpen(false))
  const createQuestionDialogRef = useDialogFocus(createQuestionOpen, () =>
    setCreateQuestionOpen(false),
  )
  const manageDialogRef = useDialogFocus(Boolean(managedExam), () => {
    setManagedExam(null)
    setSelectedAttempt(null)
  })
  const takeDialogRef = useDialogFocus(Boolean(takingExam), () => {
    setTakingExam(null)
    setActiveAttempt(null)
  })

  const refreshAll = useCallback(async () => {
    const params = activeOrgId != null ? { organizationId: activeOrgId } : undefined
    const [examsRes, questionsRes] = await Promise.allSettled([
      fetchExams(params),
      canManage ? fetchQuestions(params) : Promise.resolve([] as QuestionItem[]),
    ])
    if (examsRes.status === 'fulfilled') {
      setExams(examsRes.value)
      setLoadError(null)
    } else {
      setLoadError(
        examsRes.reason instanceof ApiError
          ? examsRes.reason.message
          : 'Không tải được danh sách kỳ thi.',
      )
    }
    if (questionsRes.status === 'fulfilled') {
      setQuestions(questionsRes.value)
    }
    setLoading(false)
  }, [activeOrgId, canManage])

  useEffect(() => {
    const onDataChanged = (event: Event) => {
      const detail = (event as CustomEvent<{ scope?: string }>).detail
      if (!detail?.scope || detail.scope === 'questions' || detail.scope === 'exams') {
        void refreshAll()
      }
    }
    window.addEventListener('eduroom:data-changed', onDataChanged)
    return () => window.removeEventListener('eduroom:data-changed', onDataChanged)
  }, [refreshAll])

  useEffect(() => {
    let cancelled = false
    const params = activeOrgId != null ? { organizationId: activeOrgId } : undefined
    Promise.allSettled([
      fetchExams(params),
      canManage ? fetchQuestions(params) : Promise.resolve([] as QuestionItem[]),
    ]).then(([examsRes, questionsRes]) => {
      if (cancelled) return
      if (examsRes.status === 'fulfilled') {
        setExams(examsRes.value)
        setLoadError(null)
      } else {
        setLoadError(
          examsRes.reason instanceof ApiError
            ? examsRes.reason.message
            : 'Không tải được danh sách kỳ thi.',
        )
      }
      if (questionsRes.status === 'fulfilled') {
        setQuestions(questionsRes.value)
      }
      setLoading(false)
    })
    return () => {
      cancelled = true
    }
  }, [activeOrgId, canManage])

  const buildAnswersPayload = useCallback((): ExamAnswerInput[] => {
    return examQuestions.map((q) => {
      const entry = answerMap[q.questionId] ?? {}
      return {
        questionId: q.questionId,
        answer: entry.answer ?? null,
        selectedOptions: entry.selectedOptions ?? null,
        textAnswer: entry.textAnswer ?? null,
      }
    })
  }, [answerMap, examQuestions])

  const buildAnswersPayloadRef = useRef(buildAnswersPayload)
  useEffect(() => {
    buildAnswersPayloadRef.current = buildAnswersPayload
  })

  // Đếm ngược thời gian làm bài & tự động lưu mỗi 30 giây khi đang IN_PROGRESS
  const attemptId = activeAttempt?.id ?? null
  const attemptStatus = activeAttempt?.status ?? null

  useEffect(() => {
    if (!attemptId || attemptStatus !== 'IN_PROGRESS') return

    const tick = setInterval(() => {
      setRemainingSeconds((prev) => {
        if (prev == null) return null
        return prev > 0 ? prev - 1 : 0
      })
    }, 1000)

    const autosave = setInterval(() => {
      void saveExamAnswers(attemptId, buildAnswersPayloadRef.current())
        .then(() => {
          setAttemptError((prev) =>
            prev?.startsWith('Tự động lưu nháp thất bại') ? null : prev,
          )
        })
        .catch((error: unknown) => {
          // Không nuốt lỗi lưu nháp: học sinh cần biết đáp án chưa được lưu lên máy chủ.
          setAttemptError(
            error instanceof ApiError
              ? `Tự động lưu nháp thất bại: ${error.message}`
              : 'Tự động lưu nháp thất bại. Kiểm tra kết nối và thử lưu lại.',
          )
        })
    }, 30000)

    return () => {
      clearInterval(tick)
      clearInterval(autosave)
    }
  }, [attemptId, attemptStatus])

  // Hết giờ làm bài (đếm ngược về 0) -> tự động nộp bài một lần cho lượt hiện tại.
  const autoSubmittedAttemptRef = useRef<string | number | null>(null)
  useEffect(() => {
    if (!attemptId || attemptStatus !== 'IN_PROGRESS' || remainingSeconds !== 0) return
    if (autoSubmittedAttemptRef.current === attemptId) return
    autoSubmittedAttemptRef.current = attemptId
    void (async () => {
      try {
        const submitted = await submitExamAttempt(attemptId, buildAnswersPayloadRef.current())
        setActiveAttempt(submitted)
        setRemainingSeconds(null)
        await refreshAll()
        onNotify('Đã hết thời gian làm bài. Bài thi đã được tự động nộp.')
      } catch (error) {
        setAttemptError(error instanceof ApiError ? error.message : 'Không thể tự động nộp bài thi khi hết giờ.')
      }
    })()
  }, [attemptId, attemptStatus, remainingSeconds, refreshAll, onNotify])

  const effectiveSearch = (localSearch || search).trim().toLowerCase()

  const visibleExams = useMemo(() => {
    return exams.filter((exam) => {
      const matchesStatus = statusFilter === 'ALL' || exam.status === statusFilter
      const matchesSearch =
        !effectiveSearch ||
        [exam.title, exam.className ?? '', exam.description ?? '']
          .join(' ')
          .toLowerCase()
          .includes(effectiveSearch)
      return matchesStatus && matchesSearch
    })
  }, [exams, statusFilter, effectiveSearch])

  const visibleQuestions = useMemo(() => {
    if (!effectiveSearch) return questions
    return questions.filter((q) =>
      [q.content, q.prompt ?? '', q.subject ?? '', q.topic ?? '', questionTypeLabels[q.type]]
        .join(' ')
        .toLowerCase()
        .includes(effectiveSearch),
    )
  }, [questions, effectiveSearch])

  const openCreateExamModal = () => {
    setExamClassId(classes[0]?.id ?? '')
    setExamTitle('')
    setExamDesc('')
    setExamDuration('45')
    setExamMaxAttempts('1')
    setExamShuffle(true)
    setExamInitialStatus('OPEN')
    setSelectedQuestionIds([])
    setCreateExamError(null)
    setCreateExamOpen(true)
  }

  const handleCreateExam = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!examClassId || !examTitle.trim()) {
      setCreateExamError('Vui lòng chọn lớp học và nhập tên kỳ thi.')
      return
    }
    const duration = Number(examDuration)
    const maxAttempts = Number(examMaxAttempts)
    if (!Number.isFinite(duration) || duration <= 0) {
      setCreateExamError('Thời lượng thi phải lớn hơn 0 phút.')
      return
    }
    setCreatingExam(true)
    setCreateExamError(null)
    try {
      await createExam({
        organizationId: activeOrgId ?? undefined,
        classId: Number(examClassId),
        title: examTitle.trim(),
        description: examDesc.trim() || null,
        durationMinutes: Math.round(duration),
        maxAttempts: Number.isFinite(maxAttempts) && maxAttempts > 0 ? Math.round(maxAttempts) : 1,
        shuffleQuestions: examShuffle,
        status: examInitialStatus,
        questionIds: selectedQuestionIds,
      })
      setCreateExamOpen(false)
      await refreshAll()
      onNotify('Đã tạo kỳ thi mới.')
    } catch (error) {
      setCreateExamError(error instanceof ApiError ? error.message : 'Không thể tạo kỳ thi.')
    } finally {
      setCreatingExam(false)
    }
  }

  const openCreateQuestionModal = () => {
    setEditingQuestion(null)
    setQType('SINGLE_CHOICE')
    setQDifficulty('MEDIUM')
    setQPoints('1')
    setQPrompt('')
    setQOptionsText('Đáp án A\nĐáp án B\nĐáp án C\nĐáp án D')
    setQCorrectText('Đáp án A')
    setQExplanation('')
    setCreateQuestionError(null)
    setCreateQuestionOpen(true)
  }

  const openEditQuestionModal = (q: QuestionItem) => {
    setEditingQuestion(q)
    setQType(q.type)
    setQDifficulty((q.difficulty as QuestionDifficulty) ?? 'MEDIUM')
    setQPoints(String(q.points ?? 1))
    setQPrompt(q.content ?? '')
    setQOptionsText(q.options && q.options.length > 0 ? q.options.join('\n') : '')
    setQCorrectText(
      q.type === 'MULTIPLE_CHOICE'
        ? (q.correctAnswers?.join(', ') ?? q.correctAnswer ?? '')
        : (q.correctAnswer ?? ''),
    )
    setQExplanation(q.explanation ?? '')
    setCreateQuestionError(null)
    setCreateQuestionOpen(true)
  }

  const handleCreateQuestion = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!qPrompt.trim()) {
      setCreateQuestionError('Vui lòng nhập nội dung câu hỏi.')
      return
    }
    const points = Number(qPoints)
    if (!Number.isFinite(points) || points <= 0) {
      setCreateQuestionError('Điểm câu hỏi phải lớn hơn 0.')
      return
    }
    const options =
      qType === 'SINGLE_CHOICE' || qType === 'MULTIPLE_CHOICE'
        ? qOptionsText
            .split('\n')
            .map((line) => line.trim())
            .filter(Boolean)
        : qType === 'TRUE_FALSE'
          ? ['TRUE', 'FALSE']
          : undefined

    const correctAnswers =
      qType === 'MULTIPLE_CHOICE'
        ? qCorrectText
            .split(',')
            .map((item) => item.trim())
            .filter(Boolean)
        : undefined

    setCreatingQuestion(true)
    setCreateQuestionError(null)
    try {
      if (editingQuestion) {
        await updateQuestion(editingQuestion.id, {
          type: qType,
          difficulty: qDifficulty,
          content: qPrompt.trim(),
          points,
          options,
          correctAnswer:
            qType === 'MULTIPLE_CHOICE' || qType === 'ESSAY' ? null : qCorrectText.trim() || null,
          correctAnswers,
          explanation: qExplanation.trim() || null,
        })
        setCreateQuestionOpen(false)
        setEditingQuestion(null)
        await refreshAll()
        onNotify('Đã cập nhật câu hỏi.')
      } else {
        await createQuestion({
          organizationId: activeOrgId ?? undefined,
          type: qType,
          difficulty: qDifficulty,
          content: qPrompt.trim(),
          points,
          options,
          correctAnswer:
            qType === 'MULTIPLE_CHOICE' || qType === 'ESSAY' ? null : qCorrectText.trim() || null,
          correctAnswers,
          explanation: qExplanation.trim() || null,
        })
        setCreateQuestionOpen(false)
        await refreshAll()
        onNotify('Đã thêm câu hỏi vào ngân hàng đề.')
      }
    } catch (error) {
      setCreateQuestionError(
        error instanceof ApiError
          ? error.message
          : editingQuestion
            ? 'Không thể cập nhật câu hỏi.'
            : 'Không thể thêm câu hỏi.',
      )
    } finally {
      setCreatingQuestion(false)
    }
  }

  const handleDeleteQuestion = async (q: QuestionItem) => {
    try {
      await deleteQuestion(q.id)
      await refreshAll()
      onNotify('Đã xóa câu hỏi khỏi ngân hàng đề.')
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không thể xóa câu hỏi.')
    }
  }

  const openManageExamModal = async (exam: ExamItem) => {
    setManagedExam(exam)
    setSelectedAttempt(null)
    setAttempts([])
    setAttemptsLoading(true)
    try {
      const [detail, attemptList] = await Promise.all([
        fetchExamDetail(exam.id),
        fetchExamAttempts(exam.id),
      ])
      setManagedExam(detail)
      setAttempts(attemptList)
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không tải được chi tiết kỳ thi.')
    } finally {
      setAttemptsLoading(false)
    }
  }

  const handleChangeExamStatus = async (status: ExamStatus) => {
    if (!managedExam || updatingStatus) return
    setUpdatingStatus(true)
    try {
      const updated = await updateExamStatus(managedExam.id, status)
      setManagedExam(updated)
      await refreshAll()
      onNotify(`Đã cập nhật trạng thái kỳ thi thành “${examStatusMeta[status].label}”.`)
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không thể cập nhật trạng thái kỳ thi.')
    } finally {
      setUpdatingStatus(false)
    }
  }

  const handleDeleteExam = async (exam: ExamItem) => {
    if (deletingExamId) return
    setDeletingExamId(exam.id)
    try {
      await deleteExam(exam.id)
      if (managedExam?.id === exam.id) setManagedExam(null)
      await refreshAll()
      onNotify(`Đã xóa kỳ thi “${exam.title}”.`)
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không thể xóa kỳ thi.')
    } finally {
      setDeletingExamId(null)
    }
  }

  const handleSelectAttemptForGrading = async (attempt: ExamAttemptItem) => {
    try {
      const detail = await fetchExamAttemptDetail(attempt.id)
      setSelectedAttempt(detail)
      const drafts: Record<number, string> = {}
      for (const ans of detail.answers ?? []) {
        if (ans.score != null) {
          drafts[ans.questionId] = String(ans.score)
        }
      }
      setEssayScoreDrafts(drafts)
      setAttemptFeedbackDraft(detail.feedback ?? '')
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không tải được chi tiết bài làm.')
    }
  }

  const handleSaveAttemptGrade = async (publish: boolean) => {
    if (!selectedAttempt || gradingAttempt) return
    setGradingAttempt(true)
    try {
      const essayScores: Record<number, number> = {}
      const grades: { questionId: number; score: number }[] = []
      for (const [qIdStr, val] of Object.entries(essayScoreDrafts)) {
        const parsed = Number(val)
        if (val.trim() && Number.isFinite(parsed) && parsed >= 0) {
          const qId = Number(qIdStr)
          essayScores[qId] = parsed
          grades.push({ questionId: qId, score: parsed })
        }
      }
      const updated = await gradeExamAttempt(selectedAttempt.id, {
        essayScores,
        grades,
        feedback: attemptFeedbackDraft.trim() || null,
        publish,
      })
      setSelectedAttempt(updated)
      setAttempts((prev) => prev.map((a) => (a.id === updated.id ? updated : a)))
      onNotify(publish ? 'Đã chấm và công bố điểm bài thi.' : 'Đã lưu điểm chấm bài thi.')
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không thể lưu điểm bài thi.')
    } finally {
      setGradingAttempt(false)
    }
  }

  const handleOpenExamForStudent = async (exam: ExamItem) => {
    setAttemptError(null)
    setTakingExam(exam)
    setActiveAttempt(null)
    setExamQuestions([])
    setAnswerMap({})
    setRemainingSeconds(null)

    try {
      let attempt: ExamAttemptItem
      if (exam.myAttempt && exam.myAttempt.status !== 'IN_PROGRESS') {
        attempt = await fetchExamAttemptDetail(exam.myAttempt.id)
      } else {
        attempt = await startExamAttempt(exam.id)
      }

      const detail = attempt.questions?.length ? null : await fetchExamDetail(exam.id)
      const qList = attempt.questions ?? detail?.questions ?? []
      setExamQuestions(qList)
      setActiveAttempt(attempt)

      const initialAnswers: Record<
        number,
        { answer?: string; selectedOptions?: string[]; textAnswer?: string }
      > = {}
      for (const ans of attempt.answers ?? []) {
        initialAnswers[ans.questionId] = {
          answer: ans.answer ?? undefined,
          selectedOptions: ans.selectedOptions ?? undefined,
          textAnswer: ans.textAnswer ?? undefined,
        }
      }
      setAnswerMap(initialAnswers)

      if (attempt.status === 'IN_PROGRESS') {
        if (attempt.remainingSeconds != null) {
          setRemainingSeconds(attempt.remainingSeconds)
        } else if (attempt.expiresAt) {
          const diff = Math.max(
            0,
            Math.round((new Date(attempt.expiresAt).getTime() - Date.now()) / 1000),
          )
          setRemainingSeconds(diff)
        } else {
          setRemainingSeconds((exam.durationMinutes || 45) * 60)
        }
      }
    } catch (error) {
      setAttemptError(error instanceof ApiError ? error.message : 'Không thể mở bài thi.')
    }
  }

  const handleSaveDraftAttempt = async () => {
    if (!activeAttempt || savingDraft) return
    setSavingDraft(true)
    setAttemptError(null)
    try {
      const updated = await saveExamAnswers(activeAttempt.id, buildAnswersPayload())
      setActiveAttempt(updated)
      onNotify('Đã lưu nháp câu trả lời.')
    } catch (error) {
      setAttemptError(error instanceof ApiError ? error.message : 'Không thể lưu nháp bài thi.')
    } finally {
      setSavingDraft(false)
    }
  }

  const handleSubmitAttempt = async () => {
    if (!activeAttempt || submittingAttempt) return
    setSubmittingAttempt(true)
    setAttemptError(null)
    try {
      const submitted = await submitExamAttempt(activeAttempt.id, buildAnswersPayload())
      setActiveAttempt(submitted)
      setRemainingSeconds(null)
      await refreshAll()
      onNotify('Đã nộp bài thi thành công.')
    } catch (error) {
      setAttemptError(error instanceof ApiError ? error.message : 'Không thể nộp bài thi.')
    } finally {
      setSubmittingAttempt(false)
    }
  }

  return (
    <div className="page">
      <div className="page-heading">
        <div>
          <span className="eyebrow">
            {isParent
              ? 'Theo dõi kỳ thi của con'
              : isStudent
                ? 'Đánh giá năng lực'
                : 'Khảo thí & Ngân hàng đề'}
          </span>
          <h1>Thi trực tuyến</h1>
          <p>
            {isParent && activeChild
              ? `Theo dõi lịch thi và kết quả bài thi của ${activeChild.studentName}.`
              : isStudent
                ? `Danh sách kỳ thi trực tuyến của ${classes.length} lớp học bạn đang theo học.`
                : 'Quản lý ngân hàng câu hỏi 5 dạng thức, tổ chức thi bấm giờ và chấm tự luận.'}
          </p>
        </div>

        {canManage && (
          <div className="heading-actions" style={{ display: 'flex', gap: '8px' }}>
            <button
              type="button"
              className="button button-muted"
              onClick={openCreateQuestionModal}
            >
              <Icon name="add" size={16} /> Thêm câu hỏi
            </button>
            <button
              type="button"
              className="button button-primary"
              onClick={openCreateExamModal}
              disabled={classes.length === 0}
            >
              <Icon name="add" size={16} /> Tạo kỳ thi
            </button>
          </div>
        )}
      </div>

      {canManage && (
        <div className="library-toolbar" style={{ marginBottom: '12px' }}>
          <div className="filter-tabs filter-tabs-compact" role="tablist">
            <button
              type="button"
              role="tab"
              aria-selected={staffTab === 'exams'}
              className={staffTab === 'exams' ? 'is-active' : ''}
              onClick={() => setStaffTab('exams')}
            >
              Kỳ thi ({exams.length})
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={staffTab === 'questions'}
              className={staffTab === 'questions' ? 'is-active' : ''}
              onClick={() => setStaffTab('questions')}
            >
              Ngân hàng câu hỏi ({questions.length})
            </button>
          </div>

          <label className="inline-search">
            <Icon name="search" size={15} />
            <input
              value={localSearch}
              onChange={(e) => setLocalSearch(e.target.value)}
              placeholder={staffTab === 'exams' ? 'Tìm kỳ thi...' : 'Tìm câu hỏi...'}
              aria-label="Tìm kiếm"
            />
          </label>
        </div>
      )}

      {staffTab === 'exams' && (
        <div className="library-toolbar" style={{ marginBottom: '14px' }}>
          <div className="filter-tabs filter-tabs-compact" role="group" aria-label="Lọc trạng thái kỳ thi">
            {(['ALL', 'OPEN', 'DRAFT', 'CLOSED', 'RESULTS_PUBLISHED'] as ExamFilter[]).map((key) => (
              <button
                key={key}
                type="button"
                aria-pressed={statusFilter === key}
                className={statusFilter === key ? 'is-active' : ''}
                onClick={() => setStatusFilter(key)}
              >
                {key === 'ALL' ? 'Tất cả' : examStatusMeta[key].label}
              </button>
            ))}
          </div>
          {!canManage && (
            <label className="inline-search">
              <Icon name="search" size={15} />
              <input
                value={localSearch}
                onChange={(e) => setLocalSearch(e.target.value)}
                placeholder="Tìm kỳ thi..."
                aria-label="Tìm kỳ thi"
              />
            </label>
          )}
        </div>
      )}

      {loadError && (
        <div className="inline-alert inline-alert-error" role="alert" style={{ marginBottom: '14px' }}>
          <Icon name="warning" size={16} />
          <span>{loadError}</span>
        </div>
      )}

      {loading ? (
        <section className="panel" style={{ padding: '28px', textAlign: 'center' }}>
          <p style={{ color: 'var(--muted)' }}>Đang tải dữ liệu thi trực tuyến...</p>
        </section>
      ) : staffTab === 'exams' ? (
        visibleExams.length === 0 ? (
          <div className="empty-state">
            <div className="empty-icon">
              <Icon name="quiz" size={22} />
            </div>
            <h3>Chưa có kỳ thi nào</h3>
            <p>
              {canManage
                ? 'Nhấn “Tạo kỳ thi” để khởi tạo bài kiểm tra bấm giờ cho lớp học.'
                : 'Các kỳ thi đang mở của lớp học sẽ hiển thị tại đây.'}
            </p>
          </div>
        ) : (
          <div className="file-grid">
            {visibleExams.map((exam) => {
              const meta = examStatusMeta[exam.status] ?? {
                label: exam.status,
                tone: 'closed' as const,
              }
              const myAttempt = exam.myAttempt
              const hasScore =
                myAttempt &&
                (myAttempt.totalScore != null || myAttempt.score != null) &&
                (exam.resultsPublished || myAttempt.published || myAttempt.status === 'GRADED')

              return (
                <article className="file-card" key={exam.id}>
                  <div className="file-card-top">
                    <Badge tone={meta.tone} dot>
                      {meta.label}
                    </Badge>
                    <span className="modal-class-pill">{exam.className ?? `Lớp #${exam.classId}`}</span>
                  </div>

                  <div className="file-card-body">
                    <h3>{exam.title}</h3>
                    {exam.description && (
                      <p style={{ marginTop: '4px', color: 'var(--muted)' }}>{exam.description}</p>
                    )}
                    <p style={{ marginTop: '8px' }}>
                      {exam.durationMinutes} phút <span>•</span> {exam.questionCount ?? exam.questions?.length ?? 0} câu hỏi
                      {exam.totalPoints != null ? (
                        <>
                          {' '}
                          <span>•</span> {exam.totalPoints} điểm
                        </>
                      ) : null}
                    </p>
                    {hasScore && myAttempt && (
                      <p style={{ marginTop: '6px', color: 'var(--primary)', fontWeight: 600 }}>
                        Điểm của bạn: {myAttempt.totalScore ?? myAttempt.score} / {exam.totalPoints ?? myAttempt.maxScore ?? 10}
                      </p>
                    )}
                  </div>

                  <div className="file-card-footer">
                    <span className="file-owner">
                      {canManage
                        ? `${exam.attemptCount ?? 0} lượt làm`
                        : myAttempt
                          ? myAttempt.status === 'IN_PROGRESS'
                            ? 'Đang làm dở'
                            : 'Đã nộp bài'
                          : 'Chưa làm'}
                    </span>

                    {canManage ? (
                      <button
                        type="button"
                        className="text-link"
                        onClick={() => void openManageExamModal(exam)}
                      >
                        Quản lý &amp; chấm bài
                      </button>
                    ) : isStudent ? (
                      <button
                        type="button"
                        className="text-link"
                        disabled={
                          !myAttempt && exam.status !== 'OPEN' && exam.status !== 'PUBLISHED'
                        }
                        onClick={() => void handleOpenExamForStudent(exam)}
                      >
                        {myAttempt
                          ? myAttempt.status === 'IN_PROGRESS'
                            ? 'Tiếp tục làm bài'
                            : 'Xem kết quả'
                          : 'Bắt đầu làm bài'}
                      </button>
                    ) : (
                      <span style={{ fontSize: '12px', color: 'var(--muted)' }}>
                        {myAttempt ? 'Đã tham gia' : 'Chưa tham gia'}
                      </span>
                    )}
                  </div>
                </article>
              )
            })}
          </div>
        )
      ) : visibleQuestions.length === 0 ? (
        <div className="empty-state">
          <div className="empty-icon">
            <Icon name="quiz" size={22} />
          </div>
          <h3>Ngân hàng câu hỏi trống</h3>
          <p>Thêm câu hỏi trắc nghiệm hoặc tự luận để dùng khi tạo kỳ thi.</p>
        </div>
      ) : (
        <div className="submission-list">
          {visibleQuestions.map((q) => (
            <article className="submission-card" key={q.id}>
              <div className="submission-card-head">
                <div>
                  <strong>{q.content}</strong>
                  <small>
                    {questionTypeLabels[q.type]} • {difficultyLabels[q.difficulty ?? 'MEDIUM'] ?? q.difficulty} • {q.points} điểm
                  </small>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexShrink: 0 }}>
                  <button
                    type="button"
                    className="button button-small button-secondary"
                    onClick={() => openEditQuestionModal(q)}
                  >
                    <Icon name="edit" size={14} /> Sửa
                  </button>
                  <button
                    type="button"
                    className="button button-small button-danger-soft"
                    onClick={() => void handleDeleteQuestion(q)}
                  >
                    <Icon name="delete" size={14} /> Xóa
                  </button>
                </div>
              </div>
              {q.options && q.options.length > 0 && (
                <p style={{ fontSize: '13px', color: 'var(--muted)', marginTop: '6px' }}>
                  Lựa chọn: {q.options.join(' | ')}
                </p>
              )}
              {(q.correctAnswer || (q.correctAnswers && q.correctAnswers.length > 0)) && (
                <p style={{ fontSize: '13px', color: 'var(--primary)', marginTop: '4px' }}>
                  Đáp án đúng: {q.correctAnswers?.join(', ') || q.correctAnswer}
                </p>
              )}
            </article>
          ))}
        </div>
      )}

      {/* Modal tạo kỳ thi */}
      {createExamOpen && (
        <div className="modal-overlay" onClick={() => setCreateExamOpen(false)} role="presentation">
          <div
            ref={createExamDialogRef}
            className="modal-card modal-card-wide"
            role="dialog"
            aria-modal="true"
            aria-labelledby="create-exam-title"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="modal-head">
              <div>
                <span className="modal-kicker">Khảo thí</span>
                <h2 id="create-exam-title">Tạo kỳ thi mới</h2>
                <p>Thiết lập thời lượng, trạng thái và chọn câu hỏi từ ngân hàng đề.</p>
              </div>
              <button
                type="button"
                className="modal-close"
                onClick={() => setCreateExamOpen(false)}
                aria-label="Đóng"
              >
                <Icon name="close" size={18} />
              </button>
            </div>

            <form onSubmit={(e) => void handleCreateExam(e)}>
              {createExamError && (
                <div className="inline-alert inline-alert-error" role="alert">
                  <Icon name="warning" size={16} />
                  <span>{createExamError}</span>
                </div>
              )}

              <div className="form-row">
                <label className="form-field">
                  <span>Lớp học</span>
                  <select
                    value={examClassId}
                    onChange={(e) => setExamClassId(e.target.value)}
                    required
                  >
                    {classes.map((cls) => (
                      <option key={cls.id} value={cls.id}>
                        {cls.title} ({cls.grade})
                      </option>
                    ))}
                  </select>
                </label>

                <label className="form-field">
                  <span>Trạng thái ban đầu</span>
                  <select
                    value={examInitialStatus}
                    onChange={(e) => setExamInitialStatus(e.target.value as ExamStatus)}
                  >
                    <option value="OPEN">Đang mở (Học sinh làm được ngay)</option>
                    <option value="DRAFT">Bản nháp</option>
                  </select>
                </label>
              </div>

              <label className="form-field">
                <span>Tên kỳ thi</span>
                <input
                  value={examTitle}
                  onChange={(e) => setExamTitle(e.target.value)}
                  placeholder="Ví dụ: Kiểm tra giữa kỳ I – Toán 10"
                  required
                />
              </label>

              <label className="form-field">
                <span>Mô tả / Hướng dẫn (tùy chọn)</span>
                <textarea
                  rows={2}
                  value={examDesc}
                  onChange={(e) => setExamDesc(e.target.value)}
                  placeholder="Lưu ý cho học sinh trước khi làm bài..."
                />
              </label>

              <div className="form-row">
                <label className="form-field">
                  <span>Thời lượng (phút)</span>
                  <input
                    type="number"
                    min={1}
                    max={300}
                    value={examDuration}
                    onChange={(e) => setExamDuration(e.target.value)}
                    required
                  />
                </label>
                <label className="form-field">
                  <span>Số lần làm tối đa</span>
                  <input
                    type="number"
                    min={1}
                    max={10}
                    value={examMaxAttempts}
                    onChange={(e) => setExamMaxAttempts(e.target.value)}
                    required
                  />
                </label>
              </div>

              <label className="form-checkbox-card">
                <input
                  type="checkbox"
                  checked={examShuffle}
                  onChange={(e) => setExamShuffle(e.target.checked)}
                />
                <span>Xáo trộn thứ tự câu hỏi khi học sinh làm bài</span>
              </label>

              <div className="form-field">
                <span>Chọn câu hỏi từ ngân hàng đề ({selectedQuestionIds.length} đã chọn)</span>
                {questions.length === 0 ? (
                  <div className="modal-note" style={{ margin: '2px 0 0' }}>
                    Ngân hàng câu hỏi đang trống. Bạn có thể tạo kỳ thi trước hoặc thêm câu hỏi sau.
                  </div>
                ) : (
                  <div
                    style={{
                      maxHeight: '190px',
                      overflowY: 'auto',
                      border: '1px solid var(--line)',
                      borderRadius: '12px',
                      background: 'var(--paper)',
                      padding: '10px',
                      display: 'grid',
                      gap: '8px',
                    }}
                  >
                    {questions.map((q) => {
                      const checked = selectedQuestionIds.includes(q.id)
                      return (
                        <label
                          key={q.id}
                          style={{
                            display: 'flex',
                            alignItems: 'flex-start',
                            gap: '8px',
                            fontSize: '13px',
                            lineHeight: 1.45,
                            cursor: 'pointer',
                          }}
                        >
                          <input
                            type="checkbox"
                            checked={checked}
                            style={{ width: '16px', height: '16px', marginTop: '2px', accentColor: 'var(--primary)', flexShrink: 0 }}
                            onChange={() =>
                              setSelectedQuestionIds((prev) =>
                                checked ? prev.filter((id) => id !== q.id) : [...prev, q.id],
                              )
                            }
                          />
                          <span>
                            <strong>[{questionTypeLabels[q.type]}]</strong> {q.content} ({q.points}đ)
                          </span>
                        </label>
                      )
                    })}
                  </div>
                )}
              </div>

              <div className="modal-actions">
                <button
                  type="button"
                  className="button button-muted"
                  onClick={() => setCreateExamOpen(false)}
                >
                  Hủy
                </button>
                <button type="submit" className="button button-primary" disabled={creatingExam}>
                  <Icon name="add" size={16} /> {creatingExam ? 'Đang tạo...' : 'Tạo kỳ thi'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal thêm câu hỏi */}
      {createQuestionOpen && (
        <div
          className="modal-overlay"
          onClick={() => setCreateQuestionOpen(false)}
          role="presentation"
        >
          <div
            ref={createQuestionDialogRef}
            className="modal-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="create-question-title"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="modal-head">
              <div>
                <span className="modal-kicker">Ngân hàng đề</span>
                <h2 id="create-question-title">
                  {editingQuestion ? 'Chỉnh sửa câu hỏi' : 'Thêm câu hỏi mới'}
                </h2>
                <p>
                  {editingQuestion
                    ? 'Cập nhật nội dung, lựa chọn, đáp án đúng hoặc điểm số cho câu hỏi.'
                    : 'Hỗ trợ 5 dạng câu hỏi trắc nghiệm và tự luận.'}
                </p>
              </div>
              <button
                type="button"
                className="modal-close"
                onClick={() => setCreateQuestionOpen(false)}
                aria-label="Đóng"
              >
                <Icon name="close" size={18} />
              </button>
            </div>

            <form onSubmit={(e) => void handleCreateQuestion(e)}>
              {createQuestionError && (
                <div className="inline-alert inline-alert-error" role="alert">
                  <Icon name="warning" size={16} />
                  <span>{createQuestionError}</span>
                </div>
              )}

              <div className="form-row">
                <label className="form-field">
                  <span>Dạng câu hỏi</span>
                  <select
                    value={qType}
                    onChange={(e) => {
                      const next = e.target.value as QuestionType
                      setQType(next)
                      if (next === 'TRUE_FALSE') setQCorrectText('TRUE')
                    }}
                  >
                    {Object.entries(questionTypeLabels).map(([val, label]) => (
                      <option key={val} value={val}>
                        {label}
                      </option>
                    ))}
                  </select>
                </label>

                <label className="form-field">
                  <span>Độ khó</span>
                  <select
                    value={qDifficulty}
                    onChange={(e) => setQDifficulty(e.target.value as QuestionDifficulty)}
                  >
                    <option value="EASY">Dễ</option>
                    <option value="MEDIUM">Trung bình</option>
                    <option value="HARD">Khó</option>
                  </select>
                </label>
              </div>

              <label className="form-field">
                <span>Nội dung câu hỏi</span>
                <textarea
                  rows={3}
                  value={qPrompt}
                  onChange={(e) => setQPrompt(e.target.value)}
                  placeholder="Nhập đề bài câu hỏi..."
                  required
                />
              </label>

              {(qType === 'SINGLE_CHOICE' || qType === 'MULTIPLE_CHOICE') && (
                <label className="form-field">
                  <span>Các lựa chọn (mỗi dòng 1 đáp án)</span>
                  <textarea
                    rows={4}
                    value={qOptionsText}
                    onChange={(e) => setQOptionsText(e.target.value)}
                  />
                </label>
              )}

              <div className="form-row">
                <label className="form-field">
                  <span>Điểm</span>
                  <input
                    type="number"
                    min={0.5}
                    step="0.5"
                    value={qPoints}
                    onChange={(e) => setQPoints(e.target.value)}
                    required
                  />
                </label>

                {qType !== 'ESSAY' && (
                  <label className="form-field">
                    <span>
                      {qType === 'MULTIPLE_CHOICE'
                        ? 'Đáp án đúng (cách nhau dấu phẩy)'
                        : qType === 'TRUE_FALSE'
                          ? 'Đáp án đúng (TRUE / FALSE)'
                          : 'Đáp án đúng'}
                    </span>
                    <input
                      value={qCorrectText}
                      onChange={(e) => setQCorrectText(e.target.value)}
                      placeholder={qType === 'TRUE_FALSE' ? 'TRUE hoặc FALSE' : 'Nhập đáp án đúng'}
                    />
                  </label>
                )}
              </div>

              <label className="form-field">
                <span>Giải thích (tùy chọn)</span>
                <input
                  value={qExplanation}
                  onChange={(e) => setQExplanation(e.target.value)}
                  placeholder="Giải thích ngắn gọn sau khi nộp bài..."
                />
              </label>

              <div className="modal-actions">
                <button
                  type="button"
                  className="button button-muted"
                  onClick={() => setCreateQuestionOpen(false)}
                >
                  Hủy
                </button>
                <button
                  type="submit"
                  className="button button-primary"
                  disabled={creatingQuestion}
                >
                  <Icon name={editingQuestion ? 'save' : 'add'} size={16} />{' '}
                  {creatingQuestion
                    ? 'Đang lưu...'
                    : editingQuestion
                      ? 'Lưu thay đổi'
                      : 'Thêm câu hỏi'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal quản lý kỳ thi & chấm bài (Staff) */}
      {managedExam && (
        <div
          className="modal-overlay"
          onClick={() => {
            setManagedExam(null)
            setSelectedAttempt(null)
          }}
          role="presentation"
        >
          <div
            ref={manageDialogRef}
            className="modal-card modal-card-wide"
            role="dialog"
            aria-modal="true"
            aria-labelledby="manage-exam-title"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="modal-head">
              <div>
                <div className="modal-badge-row">
                  <Badge tone={examStatusMeta[managedExam.status]?.tone ?? 'closed'} dot>
                    {examStatusMeta[managedExam.status]?.label ?? managedExam.status}
                  </Badge>
                  <span className="modal-class-pill">
                    {managedExam.className ?? `Lớp #${managedExam.classId}`}
                  </span>
                </div>
                <h2 id="manage-exam-title">{managedExam.title}</h2>
                <p>
                  {managedExam.durationMinutes} phút • {managedExam.questions?.length ?? managedExam.questionCount ?? 0} câu hỏi
                </p>
              </div>
              <button
                type="button"
                className="modal-close"
                onClick={() => {
                  setManagedExam(null)
                  setSelectedAttempt(null)
                }}
                aria-label="Đóng"
              >
                <Icon name="close" size={18} />
              </button>
            </div>

            <div className="modal-section-stack">
              <div className="grading-header-bar" style={{ flexWrap: 'wrap', gap: '8px' }}>
                <div style={{ display: 'flex', gap: '6px', flexWrap: 'wrap' }}>
                  {(['OPEN', 'CLOSED', 'RESULTS_PUBLISHED'] as ExamStatus[]).map((st) => (
                    <button
                      key={st}
                      type="button"
                      className={`button button-small ${
                        managedExam.status === st ? 'button-primary' : 'button-muted'
                      }`}
                      disabled={updatingStatus || managedExam.status === st}
                      onClick={() => void handleChangeExamStatus(st)}
                    >
                      {examStatusMeta[st].label}
                    </button>
                  ))}
                </div>
                <button
                  type="button"
                  className="button button-small button-danger-soft"
                  disabled={deletingExamId === managedExam.id}
                  onClick={() => void handleDeleteExam(managedExam)}
                >
                  <Icon name="delete" size={14} /> Xóa kỳ thi
                </button>
              </div>

              {selectedAttempt ? (
                <div className="submission-card">
                  <div className="submission-card-head">
                    <div>
                      <strong>{selectedAttempt.studentName ?? `Học sinh #${selectedAttempt.studentId}`}</strong>
                      <small>
                        Nộp lúc {formatDateTime(selectedAttempt.submittedAt)} • Trạng thái: {selectedAttempt.status}
                      </small>
                    </div>
                    <button
                      type="button"
                      className="button button-small button-muted"
                      onClick={() => setSelectedAttempt(null)}
                    >
                      Quay lại danh sách
                    </button>
                  </div>

                  <div className="info-grid" style={{ marginTop: '10px', marginBottom: '12px' }}>
                    <div className="info-tile">
                      <span>Trắc nghiệm</span>
                      <strong>{selectedAttempt.objectiveScore ?? 0}</strong>
                    </div>
                    <div className="info-tile">
                      <span>Tự luận</span>
                      <strong>{selectedAttempt.essayScore ?? 0}</strong>
                    </div>
                    <div className="info-tile">
                      <span>Tổng điểm</span>
                      <strong>{selectedAttempt.totalScore ?? selectedAttempt.score ?? 0}</strong>
                    </div>
                  </div>

                  <div style={{ display: 'grid', gap: '10px', marginBottom: '12px' }}>
                    {(selectedAttempt.answers ?? []).map((ans) => (
                      <div
                        key={ans.questionId}
                        style={{
                          padding: '10px',
                          borderRadius: '10px',
                          border: '1px solid var(--border)',
                        }}
                      >
                        <div style={{ fontSize: '13px', fontWeight: 600 }}>
                          Câu #{ans.questionId}
                        </div>
                        <div style={{ fontSize: '13px', marginTop: '4px' }}>
                          Trả lời:{' '}
                          {ans.selectedOptions?.join(', ') ||
                            ans.textAnswer ||
                            ans.answer ||
                            '(Chưa trả lời)'}
                        </div>
                        <div className="grading-row" style={{ marginTop: '8px' }}>
                          <label className="grading-score-field">
                            <span>Điểm câu này</span>
                            <input
                              type="number"
                              min={0}
                              max={ans.maxPoints ?? 10}
                              step="0.5"
                              value={essayScoreDrafts[ans.questionId] ?? ''}
                              onChange={(e) =>
                                setEssayScoreDrafts((prev) => ({
                                  ...prev,
                                  [ans.questionId]: e.target.value,
                                }))
                              }
                            />
                          </label>
                        </div>
                      </div>
                    ))}
                  </div>

                  <label className="form-field">
                    <span>Nhận xét chung</span>
                    <input
                      value={attemptFeedbackDraft}
                      onChange={(e) => setAttemptFeedbackDraft(e.target.value)}
                      placeholder="Nhập nhận xét cho bài thi..."
                    />
                  </label>

                  <div className="modal-actions">
                    <button
                      type="button"
                      className="button button-muted"
                      disabled={gradingAttempt}
                      onClick={() => void handleSaveAttemptGrade(false)}
                    >
                      Lưu điểm
                    </button>
                    <button
                      type="button"
                      className="button button-primary"
                      disabled={gradingAttempt}
                      onClick={() => void handleSaveAttemptGrade(true)}
                    >
                      Lưu &amp; Công bố điểm
                    </button>
                  </div>
                </div>
              ) : attemptsLoading ? (
                <div className="empty-state empty-state-compact">
                  <p>Đang tải danh sách bài làm...</p>
                </div>
              ) : attempts.length === 0 ? (
                <div className="empty-state empty-state-compact">
                  <h3>Chưa có học sinh làm bài</h3>
                  <p>Bài làm của học sinh sẽ xuất hiện tại đây.</p>
                </div>
              ) : (
                <div className="submission-list">
                  {attempts.map((att) => (
                    <article className="submission-card" key={att.id}>
                      <div className="submission-card-head">
                        <div>
                          <strong>{att.studentName ?? `Học sinh #${att.studentId}`}</strong>
                          <small>
                            Bắt đầu: {formatDateTime(att.startedAt)} • Trạng thái: {att.status}
                          </small>
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
                          <strong>
                            {att.totalScore ?? att.score ?? '—'} điểm
                          </strong>
                          <button
                            type="button"
                            className="button button-small button-primary"
                            onClick={() => void handleSelectAttemptForGrading(att)}
                          >
                            Xem &amp; Chấm
                          </button>
                        </div>
                      </div>
                    </article>
                  ))}
                </div>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Modal làm bài / xem kết quả (Student) */}
      {takingExam && (
        <div
          className="modal-overlay"
          onClick={() => {
            setTakingExam(null)
            setActiveAttempt(null)
          }}
          role="presentation"
        >
          <div
            ref={takeDialogRef}
            className="modal-card modal-card-wide"
            role="dialog"
            aria-modal="true"
            aria-labelledby="take-exam-title"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="modal-head">
              <div>
                <span className="modal-kicker">
                  {takingExam.className ?? `Lớp #${takingExam.classId}`}
                </span>
                <h2 id="take-exam-title">{takingExam.title}</h2>
                <p>
                  {activeAttempt?.status === 'IN_PROGRESS' && remainingSeconds != null
                    ? `Thời gian còn lại: ${formatSeconds(remainingSeconds)}`
                    : `Thời lượng: ${takingExam.durationMinutes} phút`}
                </p>
              </div>
              <button
                type="button"
                className="modal-close"
                onClick={() => {
                  setTakingExam(null)
                  setActiveAttempt(null)
                }}
                aria-label="Đóng"
              >
                <Icon name="close" size={18} />
              </button>
            </div>

            {attemptError && (
              <div className="inline-alert inline-alert-error" role="alert">
                <Icon name="warning" size={16} />
                <span>{attemptError}</span>
              </div>
            )}

            {!activeAttempt ? (
              <div className="empty-state empty-state-compact">
                <p>Đang khởi tạo bài thi...</p>
              </div>
            ) : activeAttempt.status !== 'IN_PROGRESS' ? (
              <div className="modal-section-stack">
                <div className="info-grid">
                  <div className="info-tile">
                    <span>Trạng thái</span>
                    <strong>{activeAttempt.status}</strong>
                  </div>
                  <div className="info-tile">
                    <span>Điểm trắc nghiệm</span>
                    <strong>{activeAttempt.objectiveScore ?? '—'}</strong>
                  </div>
                  <div className="info-tile">
                    <span>Điểm tự luận</span>
                    <strong>{activeAttempt.essayScore ?? '—'}</strong>
                  </div>
                  <div className="info-tile">
                    <span>Tổng điểm</span>
                    <strong>{activeAttempt.totalScore ?? activeAttempt.score ?? 'Chờ công bố'}</strong>
                  </div>
                </div>
                {activeAttempt.feedback && (
                  <div className="modal-note">
                    <span>Nhận xét của giáo viên</span>
                    {activeAttempt.feedback}
                  </div>
                )}
                <div className="modal-actions">
                  <button
                    type="button"
                    className="button button-primary"
                    onClick={() => {
                      setTakingExam(null)
                      setActiveAttempt(null)
                    }}
                  >
                    Đóng
                  </button>
                </div>
              </div>
            ) : (
              <div className="modal-section-stack">
                {examQuestions.length === 0 ? (
                  <div className="empty-state empty-state-compact">
                    <p>Đề thi chưa có câu hỏi nào.</p>
                  </div>
                ) : (
                  <div style={{ display: 'grid', gap: '14px', maxHeight: '55vh', overflowY: 'auto' }}>
                    {examQuestions.map((q, index) => {
                      const type = resolveQuestionType(q)
                      const prompt = resolveQuestionPrompt(q)
                      const options = resolveQuestionOptions(q)
                      const current = answerMap[q.questionId] ?? {}

                      return (
                        <article className="submission-card" key={q.questionId}>
                          <div style={{ fontWeight: 600, marginBottom: '8px' }}>
                            Câu {index + 1} ({q.points} điểm): {prompt}
                          </div>

                          {(type === 'SINGLE_CHOICE' || type === 'TRUE_FALSE') && (
                            <div style={{ display: 'grid', gap: '6px' }}>
                              {options.map((opt) => (
                                <label
                                  key={opt}
                                  style={{ display: 'flex', alignItems: 'center', gap: '8px', cursor: 'pointer' }}
                                >
                                  <input
                                    type="radio"
                                    name={`q-${q.questionId}`}
                                    checked={current.answer === opt}
                                    onChange={() =>
                                      setAnswerMap((prev) => ({
                                        ...prev,
                                        [q.questionId]: { ...current, answer: opt },
                                      }))
                                    }
                                  />
                                  <span>{type === 'TRUE_FALSE' ? (opt === 'TRUE' ? 'Đúng' : 'Sai') : opt}</span>
                                </label>
                              ))}
                            </div>
                          )}

                          {type === 'MULTIPLE_CHOICE' && (
                            <div style={{ display: 'grid', gap: '6px' }}>
                              {options.map((opt) => {
                                const selectedList = current.selectedOptions ?? []
                                const checked = selectedList.includes(opt)
                                return (
                                  <label
                                    key={opt}
                                    style={{ display: 'flex', alignItems: 'center', gap: '8px', cursor: 'pointer' }}
                                  >
                                    <input
                                      type="checkbox"
                                      checked={checked}
                                      onChange={() =>
                                        setAnswerMap((prev) => ({
                                          ...prev,
                                          [q.questionId]: {
                                            ...current,
                                            selectedOptions: checked
                                              ? selectedList.filter((item) => item !== opt)
                                              : [...selectedList, opt],
                                          },
                                        }))
                                      }
                                    />
                                    <span>{opt}</span>
                                  </label>
                                )
                              })}
                            </div>
                          )}

                          {type === 'FILL_IN_BLANK' && (
                            <input
                              type="text"
                              value={current.answer ?? ''}
                              placeholder="Nhập đáp án..."
                              onChange={(e) =>
                                setAnswerMap((prev) => ({
                                  ...prev,
                                  [q.questionId]: { ...current, answer: e.target.value },
                                }))
                              }
                            />
                          )}

                          {type === 'ESSAY' && (
                            <textarea
                              rows={4}
                              value={current.textAnswer ?? ''}
                              placeholder="Nhập câu trả lời tự luận..."
                              onChange={(e) =>
                                setAnswerMap((prev) => ({
                                  ...prev,
                                  [q.questionId]: { ...current, textAnswer: e.target.value },
                                }))
                              }
                            />
                          )}
                        </article>
                      )
                    })}
                  </div>
                )}

                <div className="modal-actions modal-actions-spread">
                  <button
                    type="button"
                    className="button button-muted"
                    disabled={savingDraft}
                    onClick={() => void handleSaveDraftAttempt()}
                  >
                    {savingDraft ? 'Đang lưu...' : 'Lưu nháp'}
                  </button>
                  <button
                    type="button"
                    className="button button-primary"
                    disabled={submittingAttempt}
                    onClick={() => void handleSubmitAttempt()}
                  >
                    <Icon name="send" size={15} />{' '}
                    {submittingAttempt ? 'Đang nộp...' : 'Nộp bài thi'}
                  </button>
                </div>
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  )
}
