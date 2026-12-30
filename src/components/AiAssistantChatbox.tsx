import { useEffect, useMemo, useRef, useState } from 'react'
import {
  ApiError,
  createClassRemote,
  createQuestion,
  createSession,
  fetchAiStatus,
} from '../api/client'
import type { AuthUser, ClassItem, Page } from '../types'
import {
  askAiAssistant,
  toCreateClassPayload,
  toCreateQuestionPayload,
  toCreateSessionPayload,
  type AiClassDraft,
  type AiProposedAction,
  type AiQuestionDraft,
  type AiSessionDraft,
} from '../utils/aiAssistant'
import { Icon } from './Icon'

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  text: string
  provider?: 'nvidia' | 'local'
  warning?: string
  action?: AiProposedAction
  status?: 'idle' | 'saving' | 'done' | 'error'
  statusMessage?: string
}

const STORAGE_KEY_API = 'eduroom.ai.nvidiaApiKey'
const STORAGE_KEY_MODEL = 'eduroom.ai.nvidiaModel'

const QUICK_PROMPTS = [
  'Tạo 3 câu hỏi trắc nghiệm Toán 10 về hàm số bậc hai',
  'Tạo lớp học Toán 10 nâng cao, khối 10A2, Thứ 3 và Thứ 5 lúc 19:00',
  'Lập lịch buổi học ngày mai lúc 19:30, 90 phút, chủ đề Ôn tập giữa kỳ',
  'Tạo 3 câu hỏi Tiếng Anh về ngữ pháp lớp 10',
]

const QUESTION_TYPE_LABELS: Record<string, string> = {
  SINGLE_CHOICE: '1 đáp án',
  MULTIPLE_CHOICE: 'Nhiều đáp án',
  TRUE_FALSE: 'Đúng / Sai',
  FILL_IN_BLANK: 'Điền khuyết',
  ESSAY: 'Tự luận',
}

const DIFFICULTY_LABELS: Record<string, string> = {
  EASY: 'Dễ',
  MEDIUM: 'Trung bình',
  HARD: 'Khó',
}

function makeWelcomeMessage(userName: string): ChatMessage {
  return {
    id: 'welcome',
    role: 'assistant',
    provider: 'local',
    text:
      `Chào ${userName}! Mình là Trợ lý AI EduRoom.\n` +
      'Bạn chỉ cần nhắn yêu cầu, mình sẽ soạn sẵn để bạn duyệt và tạo chỉ với 1 bấm:\n' +
      '• Tạo câu hỏi vào Ngân hàng đề\n' +
      '• Tạo phòng học / lớp học mới\n' +
      '• Lập lịch buổi học trực tuyến',
  }
}

export function AiAssistantChatbox({
  user,
  classes,
  activeOrgId,
  onReloadData,
  onNavigate,
  onNotify,
}: {
  user: AuthUser
  classes: ClassItem[]
  activeOrgId?: number
  onReloadData: () => Promise<void>
  onNavigate: (page: Page) => void
  onNotify: (message: string) => void
}) {
  const [open, setOpen] = useState(false)
  const [settingsOpen, setSettingsOpen] = useState(false)
  const [serverAiConfigured, setServerAiConfigured] = useState(true)
  const [apiKey, setApiKey] = useState(() => localStorage.getItem(STORAGE_KEY_API) ?? '')
  const [model, setModel] = useState(
    () => localStorage.getItem(STORAGE_KEY_MODEL) ?? 'qwen/qwen4-35b-a3b',
  )
  const [messages, setMessages] = useState<ChatMessage[]>(() => [
    makeWelcomeMessage(user.fullName),
  ])
  const [input, setInput] = useState('')
  const [thinking, setThinking] = useState(false)
  const scrollRef = useRef<HTMLDivElement | null>(null)

  // Giáo viên chỉ được tạo buổi học cho các lớp mình phụ trách (Admin được tạo cho mọi lớp).
  const manageableClasses = useMemo(() => {
    if (user.role === 'ADMIN') return classes
    const myName = user.fullName.trim().toLowerCase()
    const owned = classes.filter((c) => c.teacher.trim().toLowerCase() === myName)
    return owned.length > 0 ? owned : classes
  }, [classes, user.fullName, user.role])

  useEffect(() => {
    let cancelled = false
    fetchAiStatus()
      .then((res) => {
        if (cancelled) return
        setServerAiConfigured(res.configured)
        if (!localStorage.getItem(STORAGE_KEY_MODEL) && res.model) {
          setModel(res.model)
        }
      })
      .catch(() => {
        if (!cancelled) setServerAiConfigured(false)
      })
    return () => {
      cancelled = true
    }
  }, [])

  useEffect(() => {
    if (!open) return
    const el = scrollRef.current
    if (el) el.scrollTop = el.scrollHeight
  }, [messages, open, thinking])

  const saveSettings = (nextKey: string, nextModel: string) => {
    setApiKey(nextKey)
    setModel(nextModel)
    if (nextKey.trim()) {
      localStorage.setItem(STORAGE_KEY_API, nextKey.trim())
    } else {
      localStorage.removeItem(STORAGE_KEY_API)
    }
    localStorage.setItem(STORAGE_KEY_MODEL, nextModel)
  }

  const updateMessage = (id: string, updater: (msg: ChatMessage) => ChatMessage) => {
    setMessages((prev) => prev.map((m) => (m.id === id ? updater(m) : m)))
  }

  const sendPrompt = async (rawPrompt: string) => {
    const prompt = rawPrompt.trim()
    if (!prompt || thinking) return
    setInput('')

    const userMsg: ChatMessage = {
      id: `u-${Date.now()}`,
      role: 'user',
      text: prompt,
    }
    setMessages((prev) => [...prev, userMsg])
    setThinking(true)

    try {
      const result = await askAiAssistant(prompt, manageableClasses, {
        nvidiaApiKey: apiKey,
        nvidiaModel: model,
        useServerAi: serverAiConfigured,
      })
      const assistantMsg: ChatMessage = {
        id: `a-${Date.now()}-${Math.random().toString(36).slice(2, 5)}`,
        role: 'assistant',
        text: result.reply,
        provider: result.provider,
        warning: result.warning,
        action: result.action,
        status: 'idle',
      }
      setMessages((prev) => [...prev, assistantMsg])
    } catch (error) {
      setMessages((prev) => [
        ...prev,
        {
          id: `e-${Date.now()}`,
          role: 'assistant',
          text:
            error instanceof Error
              ? `Có lỗi khi xử lý yêu cầu: ${error.message}`
              : 'Có lỗi khi xử lý yêu cầu. Bạn thử lại nhé.',
        },
      ])
    } finally {
      setThinking(false)
    }
  }

  const handleToggleQuestion = (msgId: string, qId: string) => {
    updateMessage(msgId, (m) => {
      if (m.action?.kind !== 'questions') return m
      return {
        ...m,
        action: {
          kind: 'questions',
          items: m.action.items.map((q) => (q.id === qId ? { ...q, selected: !q.selected } : q)),
        },
      }
    })
  }

  const handleSaveQuestions = async (msgId: string, items: AiQuestionDraft[]) => {
    const chosen = items.filter((q) => q.selected)
    if (chosen.length === 0) {
      onNotify('Hãy chọn ít nhất 1 câu hỏi để lưu.')
      return
    }
    updateMessage(msgId, (m) => ({ ...m, status: 'saving', statusMessage: undefined }))
    try {
      let createdCount = 0
      for (const q of chosen) {
        await createQuestion(toCreateQuestionPayload(q, activeOrgId))
        createdCount += 1
      }
      window.dispatchEvent(new CustomEvent('eduroom:data-changed', { detail: { scope: 'questions' } }))
      await onReloadData()
      updateMessage(msgId, (m) => ({
        ...m,
        status: 'done',
        statusMessage: `Đã lưu thành công ${createdCount} câu hỏi vào Ngân hàng đề.`,
      }))
      onNotify(`Đã lưu ${createdCount} câu hỏi vào Ngân hàng đề.`)
    } catch (error) {
      const msg = error instanceof ApiError ? error.message : 'Không thể lưu câu hỏi.'
      updateMessage(msgId, (m) => ({ ...m, status: 'error', statusMessage: msg }))
    }
  }

  const handleUpdateClassDraft = (msgId: string, patch: Partial<AiClassDraft>) => {
    updateMessage(msgId, (m) => {
      if (m.action?.kind !== 'class') return m
      return {
        ...m,
        action: { kind: 'class', item: { ...m.action.item, ...patch } },
      }
    })
  }

  const handleCreateClass = async (msgId: string, draft: AiClassDraft) => {
    if (!draft.title.trim()) {
      onNotify('Vui lòng nhập tên lớp học.')
      return
    }
    updateMessage(msgId, (m) => ({ ...m, status: 'saving', statusMessage: undefined }))
    try {
      const created = await createClassRemote(toCreateClassPayload(draft, activeOrgId))
      await onReloadData()
      updateMessage(msgId, (m) => ({
        ...m,
        status: 'done',
        statusMessage: `Đã tạo lớp học “${created.title}” (${created.grade}).`,
      }))
      onNotify(`Đã tạo lớp học “${created.title}”.`)
    } catch (error) {
      const msg = error instanceof ApiError ? error.message : 'Không thể tạo lớp học.'
      updateMessage(msgId, (m) => ({ ...m, status: 'error', statusMessage: msg }))
    }
  }

  const handleUpdateSessionDraft = (msgId: string, patch: Partial<AiSessionDraft>) => {
    updateMessage(msgId, (m) => {
      if (m.action?.kind !== 'session') return m
      return {
        ...m,
        action: { kind: 'session', item: { ...m.action.item, ...patch } },
      }
    })
  }

  const handleCreateSession = async (msgId: string, draft: AiSessionDraft) => {
    if (!draft.classId) {
      onNotify('Vui lòng chọn lớp học cho buổi học.')
      return
    }
    updateMessage(msgId, (m) => ({ ...m, status: 'saving', statusMessage: undefined }))
    try {
      await createSession(toCreateSessionPayload(draft))
      window.dispatchEvent(new CustomEvent('eduroom:data-changed', { detail: { scope: 'schedule' } }))
      await onReloadData()
      updateMessage(msgId, (m) => ({
        ...m,
        status: 'done',
        statusMessage: `Đã tạo buổi học “${draft.title}” (${draft.date} · ${draft.startTime}–${draft.endTime}).`,
      }))
      onNotify(`Đã tạo buổi học “${draft.title}”.`)
    } catch (error) {
      const msg = error instanceof ApiError ? error.message : 'Không thể tạo buổi học.'
      updateMessage(msgId, (m) => ({ ...m, status: 'error', statusMessage: msg }))
    }
  }

  return (
    <div className="ai-chatbox-root">
      {open && (
        <section className="ai-chatbox-panel" aria-label="Trợ lý AI EduRoom">
          <header className="ai-chatbox-head">
            <div className="ai-chatbox-brand">
              <span className="ai-chatbox-avatar">
                <Icon name="auto_awesome" size={18} />
              </span>
              <div>
                <strong>Trợ lý AI EduRoom</strong>
                <span className="ai-chatbox-badge">
                  {serverAiConfigured || apiKey.trim()
                    ? `NVIDIA · ${model}`
                    : 'Chế độ nhanh tích hợp'}
                </span>
              </div>
            </div>

            <div className="ai-chatbox-head-actions">
              <button
                type="button"
                className={`ai-icon-btn ${settingsOpen ? 'is-active' : ''}`}
                title="Cấu hình NVIDIA API Key & Model"
                onClick={() => setSettingsOpen((v) => !v)}
              >
                <Icon name="settings" size={17} />
              </button>
              <button
                type="button"
                className="ai-icon-btn"
                title="Làm mới hội thoại"
                onClick={() => setMessages([makeWelcomeMessage(user.fullName)])}
              >
                <Icon name="delete_sweep" size={17} />
              </button>
              <button
                type="button"
                className="ai-icon-btn"
                title="Thu gọn"
                onClick={() => setOpen(false)}
              >
                <Icon name="close" size={18} />
              </button>
            </div>
          </header>

          {settingsOpen && (
            <div className="ai-settings-bar">
              <label className="ai-settings-field">
                <span>
                  NVIDIA API Key{' '}
                  {serverAiConfigured
                    ? '(đã cấu hình sẵn trên máy chủ — để trống để dùng mặc định)'
                    : '(tùy chọn — lưu cục bộ trên trình duyệt)'}
                </span>
                <input
                  type="password"
                  value={apiKey}
                  onChange={(e) => saveSettings(e.target.value, model)}
                  placeholder="nvapi-... (để trống để dùng key máy chủ)"
                />
              </label>
              <label className="ai-settings-field">
                <span>Mô hình NVIDIA NIM</span>
                <input
                  value={model}
                  onChange={(e) => saveSettings(apiKey, e.target.value)}
                  placeholder="qwen/qwen4-35b-a3b"
                />
              </label>
            </div>
          )}

          <div className="ai-chatbox-body" ref={scrollRef}>
            {messages.map((msg) => (
              <div key={msg.id} className={`ai-msg ai-msg-${msg.role}`}>
                <div className="ai-msg-bubble">
                  <p className="ai-msg-text">{msg.text}</p>
                  {msg.warning && <p className="ai-msg-warn">{msg.warning}</p>}
                </div>

                {msg.action?.kind === 'questions' && (
                  <div className="ai-action-card">
                    <div className="ai-action-card-head">
                      <span>
                        <Icon name="quiz" size={15} /> Đề xuất câu hỏi ({msg.action.items.filter((q) => q.selected).length}/{msg.action.items.length})
                      </span>
                    </div>

                    <div className="ai-question-list">
                      {msg.action.items.map((q, idx) => (
                        <label key={q.id} className="ai-question-item">
                          <input
                            type="checkbox"
                            checked={q.selected}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={() => handleToggleQuestion(msg.id, q.id)}
                          />
                          <div className="ai-question-body">
                            <div className="ai-question-meta">
                              <span className="ai-tag">{QUESTION_TYPE_LABELS[q.type] ?? q.type}</span>
                              <span className="ai-tag ai-tag-muted">
                                {DIFFICULTY_LABELS[q.difficulty] ?? q.difficulty}
                              </span>
                              <span className="ai-tag ai-tag-muted">{q.points}đ</span>
                            </div>
                            <strong>
                              Câu {idx + 1}: {q.content}
                            </strong>
                            {q.options.length > 0 && (
                              <ul className="ai-question-options">
                                {q.options.map((opt) => (
                                  <li
                                    key={opt}
                                    className={opt === q.correctAnswer ? 'is-correct' : undefined}
                                  >
                                    {opt}
                                  </li>
                                ))}
                              </ul>
                            )}
                            {q.explanation && (
                              <small className="ai-question-exp">Giải thích: {q.explanation}</small>
                            )}
                          </div>
                        </label>
                      ))}
                    </div>

                    {msg.statusMessage && (
                      <div className={`ai-action-status is-${msg.status ?? 'idle'}`}>
                        {msg.statusMessage}
                      </div>
                    )}

                    <div className="ai-action-footer">
                      {msg.status === 'done' ? (
                        <button
                          type="button"
                          className="button button-small button-secondary"
                          onClick={() => {
                            onNavigate('exams')
                            setOpen(false)
                          }}
                        >
                          <Icon name="open_in_new" size={14} /> Mở Ngân hàng đề
                        </button>
                      ) : (
                        <button
                          type="button"
                          className="button button-small button-primary"
                          disabled={msg.status === 'saving'}
                          onClick={() =>
                            msg.action?.kind === 'questions' &&
                            void handleSaveQuestions(msg.id, msg.action.items)
                          }
                        >
                          <Icon name="add" size={15} />
                          {msg.status === 'saving'
                            ? 'Đang lưu...'
                            : `Lưu ${msg.action.items.filter((q) => q.selected).length} câu vào ngân hàng đề`}
                        </button>
                      )}
                    </div>
                  </div>
                )}

                {msg.action?.kind === 'class' && (
                  <div className="ai-action-card">
                    <div className="ai-action-card-head">
                      <span>
                        <Icon name="school" size={15} /> Đề xuất phòng học / lớp học mới
                      </span>
                    </div>

                    <div className="ai-mini-form">
                      <label>
                        <span>Tên lớp học</span>
                        <input
                          value={msg.action.item.title}
                          disabled={msg.status === 'done' || msg.status === 'saving'}
                          onChange={(e) =>
                            handleUpdateClassDraft(msg.id, { title: e.target.value })
                          }
                        />
                      </label>
                      <div className="ai-mini-row">
                        <label>
                          <span>Môn học</span>
                          <input
                            value={msg.action.item.subject}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateClassDraft(msg.id, { subject: e.target.value })
                            }
                          />
                        </label>
                        <label>
                          <span>Khối / Lớp</span>
                          <input
                            value={msg.action.item.grade}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateClassDraft(msg.id, { grade: e.target.value })
                            }
                          />
                        </label>
                      </div>
                      <div className="ai-mini-row">
                        <label>
                          <span>Lịch học</span>
                          <input
                            value={msg.action.item.schedule}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateClassDraft(msg.id, { schedule: e.target.value })
                            }
                          />
                        </label>
                        <label>
                          <span>Giờ học</span>
                          <input
                            value={msg.action.item.time}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateClassDraft(msg.id, { time: e.target.value })
                            }
                          />
                        </label>
                      </div>
                    </div>

                    {msg.statusMessage && (
                      <div className={`ai-action-status is-${msg.status ?? 'idle'}`}>
                        {msg.statusMessage}
                      </div>
                    )}

                    <div className="ai-action-footer">
                      {msg.status === 'done' ? (
                        <button
                          type="button"
                          className="button button-small button-secondary"
                          onClick={() => {
                            onNavigate('classes')
                            setOpen(false)
                          }}
                        >
                          <Icon name="open_in_new" size={14} /> Xem danh sách lớp
                        </button>
                      ) : (
                        <button
                          type="button"
                          className="button button-small button-primary"
                          disabled={msg.status === 'saving'}
                          onClick={() =>
                            msg.action?.kind === 'class' &&
                            void handleCreateClass(msg.id, msg.action.item)
                          }
                        >
                          <Icon name="add" size={15} />
                          {msg.status === 'saving' ? 'Đang tạo...' : 'Tạo lớp học ngay'}
                        </button>
                      )}
                    </div>
                  </div>
                )}

                {msg.action?.kind === 'session' && (
                  <div className="ai-action-card">
                    <div className="ai-action-card-head">
                      <span>
                        <Icon name="calendar_month" size={15} /> Đề xuất buổi học mới
                      </span>
                    </div>

                    <div className="ai-mini-form">
                      <label>
                        <span>Lớp học</span>
                        <select
                          value={String(msg.action.item.classId)}
                          disabled={msg.status === 'done' || msg.status === 'saving'}
                          onChange={(e) => {
                            const cls = manageableClasses.find(
                              (c) => Number(c.id) === Number(e.target.value),
                            )
                            handleUpdateSessionDraft(msg.id, {
                              classId: Number(e.target.value),
                              className: cls ? `${cls.title} (${cls.grade})` : '',
                            })
                          }}
                        >
                          {manageableClasses.map((cls) => (
                            <option key={cls.id} value={cls.id}>
                              {cls.title} ({cls.grade})
                            </option>
                          ))}
                        </select>
                      </label>
                      <label>
                        <span>Tiêu đề buổi học</span>
                        <input
                          value={msg.action.item.title}
                          disabled={msg.status === 'done' || msg.status === 'saving'}
                          onChange={(e) =>
                            handleUpdateSessionDraft(msg.id, { title: e.target.value })
                          }
                        />
                      </label>
                      <div className="ai-mini-row">
                        <label>
                          <span>Ngày học</span>
                          <input
                            type="date"
                            value={msg.action.item.date}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateSessionDraft(msg.id, { date: e.target.value })
                            }
                          />
                        </label>
                        <label>
                          <span>Phòng học</span>
                          <input
                            value={msg.action.item.room}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateSessionDraft(msg.id, { room: e.target.value })
                            }
                          />
                        </label>
                      </div>
                      <div className="ai-mini-row">
                        <label>
                          <span>Bắt đầu (24h)</span>
                          <input
                            value={msg.action.item.startTime}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateSessionDraft(msg.id, { startTime: e.target.value })
                            }
                          />
                        </label>
                        <label>
                          <span>Kết thúc (24h)</span>
                          <input
                            value={msg.action.item.endTime}
                            disabled={msg.status === 'done' || msg.status === 'saving'}
                            onChange={(e) =>
                              handleUpdateSessionDraft(msg.id, { endTime: e.target.value })
                            }
                          />
                        </label>
                      </div>
                    </div>

                    {msg.statusMessage && (
                      <div className={`ai-action-status is-${msg.status ?? 'idle'}`}>
                        {msg.statusMessage}
                      </div>
                    )}

                    <div className="ai-action-footer">
                      {msg.status === 'done' ? (
                        <button
                          type="button"
                          className="button button-small button-secondary"
                          onClick={() => {
                            onNavigate('schedule')
                            setOpen(false)
                          }}
                        >
                          <Icon name="open_in_new" size={14} /> Mở Lịch học
                        </button>
                      ) : (
                        <button
                          type="button"
                          className="button button-small button-primary"
                          disabled={msg.status === 'saving'}
                          onClick={() =>
                            msg.action?.kind === 'session' &&
                            void handleCreateSession(msg.id, msg.action.item)
                          }
                        >
                          <Icon name="add" size={15} />
                          {msg.status === 'saving' ? 'Đang tạo...' : 'Tạo buổi học ngay'}
                        </button>
                      )}
                    </div>
                  </div>
                )}
              </div>
            ))}

            {thinking && (
              <div className="ai-msg ai-msg-assistant">
                <div className="ai-msg-bubble ai-typing">
                  <span />
                  <span />
                  <span />
                </div>
              </div>
            )}
          </div>

          <div className="ai-quick-chips">
            {QUICK_PROMPTS.map((q) => (
              <button
                key={q}
                type="button"
                className="ai-chip"
                disabled={thinking}
                onClick={() => void sendPrompt(q)}
              >
                {q}
              </button>
            ))}
          </div>

          <form
            className="ai-chatbox-input"
            onSubmit={(e) => {
              e.preventDefault()
              void sendPrompt(input)
            }}
          >
            <textarea
              rows={2}
              value={input}
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && !e.shiftKey) {
                  e.preventDefault()
                  void sendPrompt(input)
                }
              }}
              placeholder="Nhắn yêu cầu tạo câu hỏi, phòng học hoặc buổi học..."
            />
            <button
              type="submit"
              className="ai-send-btn"
              disabled={thinking || !input.trim()}
              aria-label="Gửi yêu cầu AI"
            >
              <Icon name="send" size={18} />
            </button>
          </form>
        </section>
      )}

      <button
        type="button"
        className={`ai-chatbox-fab ${open ? 'is-open' : ''}`}
        onClick={() => setOpen((v) => !v)}
        aria-label="Mở Trợ lý AI EduRoom"
      >
        <Icon name={open ? 'close' : 'auto_awesome'} size={20} />
        <span>{open ? 'Đóng AI' : 'Trợ lý AI'}</span>
      </button>
    </div>
  )
}
