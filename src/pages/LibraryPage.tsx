import { useMemo, useState } from 'react'
import { Icon } from '../components/Icon'
import {
  ApiError,
  deleteMaterial,
  downloadAuthenticatedBlob,
  uploadMaterialFile,
} from '../api/client'
import { useDialogFocus } from '../hooks/useDialogFocus'
import type { AuthUser, ClassItem, FileType, LibraryFile } from '../types'

const fileIcons: Record<FileType, string> = {
  pdf: 'picture_as_pdf',
  doc: 'description',
  video: 'movie',
  slide: 'slideshow',
  image: 'image',
  other: 'description',
}

const fileTypeLabels: Record<FileType, string> = {
  pdf: 'Tài liệu PDF',
  slide: 'Bài giảng Slide',
  doc: 'Văn bản / Đề thi',
  video: 'Video bài giảng',
  image: 'Hình ảnh',
  other: 'Tệp khác',
}

const folders = ['Tất cả', 'Bài giảng', 'Đề & Tài liệu', 'Video', 'Hình ảnh', 'Khác'] as const
type Folder = (typeof folders)[number]

/** Dung lượng một tệp: ưu tiên sizeBytes số học, thiếu thì parse chuỗi đã format từ backend (ví dụ "2.1 MB"). */
function fileSizeBytes(file: LibraryFile): number {
  if (file.sizeBytes != null) return file.sizeBytes
  const match = /([\d.]+)\s*(KB|MB|GB|B)/i.exec(file.size ?? '')
  if (!match) return 0
  const value = parseFloat(match[1])
  const unit = match[2].toUpperCase()
  if (unit === 'GB') return value * 1024 * 1024 * 1024
  if (unit === 'MB') return value * 1024 * 1024
  if (unit === 'KB') return value * 1024
  return value
}

function inferFileType(file: File): FileType {
  const name = file.name.toLowerCase()
  const mime = file.type.toLowerCase()
  if (mime === 'application/pdf' || name.endsWith('.pdf')) return 'pdf'
  if (
    mime.includes('presentation') ||
    name.endsWith('.ppt') ||
    name.endsWith('.pptx') ||
    name.endsWith('.key')
  ) {
    return 'slide'
  }
  if (
    mime.includes('word') ||
    mime.startsWith('text/') ||
    name.endsWith('.doc') ||
    name.endsWith('.docx') ||
    name.endsWith('.txt') ||
    name.endsWith('.md')
  ) {
    return 'doc'
  }
  if (mime.startsWith('video/') || /\.(mp4|webm|mov|avi|mkv)$/.test(name)) return 'video'
  if (mime.startsWith('image/') || /\.(png|jpe?g|gif|webp|svg)$/.test(name)) return 'image'
  return 'other'
}

function formatFileSize(bytes: number): string {
  if (bytes >= 1024 * 1024) return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
  if (bytes >= 1024) return `${Math.round(bytes / 1024)} KB`
  return `${bytes} B`
}

function matchesFolderFilter(file: LibraryFile, folder: Folder): boolean {
  if (folder === 'Tất cả') return true
  if (folder === 'Bài giảng') return file.type === 'pdf' || file.type === 'slide'
  if (folder === 'Đề & Tài liệu') return file.type === 'doc'
  if (folder === 'Video') return file.type === 'video'
  if (folder === 'Hình ảnh') return file.type === 'image'
  if (folder === 'Khác') return file.type === 'other'
  return true
}

export function LibraryPage({
  user,
  classes,
  files,
  onReloadData,
  onNotify,
}: {
  user: AuthUser
  classes: ClassItem[]
  files: LibraryFile[]
  onReloadData: () => Promise<void>
  onNotify: (message: string) => void
}) {
  const canManage = user.role === 'ADMIN' || user.role === 'TEACHER'
  const isStudent = user.role === 'STUDENT'

  const [folder, setFolder] = useState<Folder>('Tất cả')
  const [search, setSearch] = useState('')

  // Modal thêm tài liệu
  const [createOpen, setCreateOpen] = useState(false)
  const [name, setName] = useState('')
  const [type, setType] = useState<FileType>('pdf')
  const [uploadFile, setUploadFile] = useState<File | null>(null)
  const [classId, setClassId] = useState('')
  const [creating, setCreating] = useState(false)
  const [createError, setCreateError] = useState<string | null>(null)

  // Modal chi tiết tài liệu
  const [selectedFile, setSelectedFile] = useState<LibraryFile | null>(null)
  const [deletingId, setDeletingId] = useState<string | null>(null)
  const [downloadingId, setDownloadingId] = useState<string | null>(null)

  const createDialogRef = useDialogFocus(createOpen, () => setCreateOpen(false))
  const detailDialogRef = useDialogFocus(Boolean(selectedFile), () => setSelectedFile(null))

  const visible = useMemo(() => {
    const term = search.trim().toLowerCase()
    return files.filter((file) => {
      const matchesFolder = matchesFolderFilter(file, folder)
      const matchesSearch =
        !term ||
        file.name.toLowerCase().includes(term) ||
        file.owner.toLowerCase().includes(term) ||
        file.type.toLowerCase().includes(term)
      return matchesFolder && matchesSearch
    })
  }, [files, folder, search])

  // Tổng dung lượng thật từ sizeBytes của danh sách tài liệu (không có hạn mức gói ở đợt này).
  const totalBytes = files.reduce((sum, file) => sum + fileSizeBytes(file), 0)
  const totalSizeLabel =
    totalBytes >= 1024 * 1024
      ? `${(totalBytes / (1024 * 1024)).toFixed(1)} MB`
      : `${Math.round(totalBytes / 1024)} KB`

  const openCreateModal = () => {
    setName('')
    setType('pdf')
    setUploadFile(null)
    setClassId('')
    setCreateError(null)
    setCreateOpen(true)
  }

  const handleFilePicked = (file: File | null) => {
    setUploadFile(file)
    if (file) {
      if (!name.trim()) {
        setName(file.name)
      }
      setType(inferFileType(file))
      setCreateError(null)
    }
  }

  const handleCreateMaterial = async (event: React.FormEvent) => {
    event.preventDefault()
    if (!uploadFile) {
      setCreateError('Vui lòng chọn tệp tài liệu để tải lên.')
      return
    }
    const finalName = name.trim() || uploadFile.name
    setCreating(true)
    setCreateError(null)
    try {
      await uploadMaterialFile(uploadFile, {
        name: finalName,
        type,
        classId: classId ? Number(classId) : null,
      })
      setCreateOpen(false)
      await onReloadData()
      onNotify('Đã tải lên tài liệu mới vào kho.')
    } catch (error) {
      setCreateError(error instanceof ApiError ? error.message : 'Không thể tải lên tài liệu.')
    } finally {
      setCreating(false)
    }
  }

  const handleDownloadMaterial = async (file: LibraryFile) => {
    const targetPath =
      file.downloadUrl ||
      (file.storageKey ? `/api/files/download?key=${encodeURIComponent(file.storageKey)}` : '')
    if (!targetPath) {
      onNotify('Tài liệu này chỉ có siêu dữ liệu, chưa có tệp đính kèm để tải xuống.')
      return
    }
    if (downloadingId) return
    setDownloadingId(file.id)
    try {
      await downloadAuthenticatedBlob(targetPath, file.name)
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không thể tải xuống tài liệu.')
    } finally {
      setDownloadingId(null)
    }
  }

  const handleDeleteMaterial = async (file: LibraryFile) => {
    if (deletingId) return
    setDeletingId(file.id)
    try {
      await deleteMaterial(file.id)
      if (selectedFile?.id === file.id) {
        setSelectedFile(null)
      }
      await onReloadData()
      onNotify(`Đã xóa tài liệu “${file.name}”.`)
    } catch (error) {
      onNotify(error instanceof ApiError ? error.message : 'Không thể xóa tài liệu.')
    } finally {
      setDeletingId(null)
    }
  }

  return (
    <div className="page library-page">
      <div className="page-heading">
        <div>
          <span className="eyebrow">
            {isStudent ? 'Góc học tập' : 'Tài nguyên giảng dạy'}
          </span>
          <h1>{isStudent ? 'Tài liệu học tập' : 'Kho tài liệu'}</h1>
          <p>
            {isStudent
              ? 'Tra cứu nhanh bài giảng, slide và tài liệu ôn tập của các lớp bạn đang tham gia.'
              : 'Bài giảng, slide, đề kiểm tra và học liệu được chia sẻ trong không gian EduRoom.'}
          </p>
        </div>
        {canManage && (
          <div className="heading-actions">
            <button type="button" className="button button-primary" onClick={openCreateModal}>
              <Icon name="add" size={16}  /> Thêm tài liệu
            </button>
          </div>
        )}
      </div>

      {isStudent ? (
        <div className="student-library-banner panel">
          <div className="student-library-banner-copy">
            <span className="storage-icon storage-icon-large">
              <Icon name="menu_book" size={18}  />
            </span>
            <div>
              <strong>Tài liệu học tập của bạn</strong>
              <span>
                {files.length} bài giảng, slide và tài liệu sẵn sàng để xem theo danh mục bên dưới.
              </span>
            </div>
          </div>
          <span className="library-storage-note">{classes.length} lớp đang học</span>
        </div>
      ) : (
        <div className="library-storage panel">
          <div className="library-storage-copy">
            <span className="storage-icon storage-icon-large">
              <Icon name="storage" size={18}  />
            </span>
            <div>
              <strong>Tài nguyên của không gian</strong>
              <span>
                {files.length} tài liệu đã được chia sẻ • {totalSizeLabel}
              </span>
            </div>
          </div>
          <span className="library-storage-note">Lưu trữ tệp nhị phân</span>
        </div>
      )}

      <div className="library-toolbar">
        <div className="filter-tabs filter-tabs-compact" role="group" aria-label="Lọc tài liệu">
          {folders.map((item) => (
            <button
              type="button"
              key={item}
              aria-pressed={folder === item}
              className={folder === item ? 'is-active' : ''}
              onClick={() => setFolder(item)}
            >
              {item}
            </button>
          ))}
        </div>
        <label className="inline-search">
          <Icon name="search" size={15}  />
          <input
            value={search}
            onChange={(event) => setSearch(event.target.value)}
            placeholder="Tìm tài liệu..."
            aria-label="Tìm tài liệu"
          />
        </label>
      </div>

      <nav className="library-breadcrumb" aria-label="Thư mục tài liệu">
        <Icon name="home" size={15} />
        <span>Trang chủ</span>
        <Icon name="chevron_right" size={14} />
        <strong>{folder}</strong>
        <span className="library-breadcrumb-count">{visible.length} tệp</span>
      </nav>

      <div className="file-grid">
        {visible.map((file) => {
          const iconName = fileIcons[file.type] ?? 'description'
          return (
            <article
              className="file-card file-card-clickable"
              key={file.id}
              onClick={() => setSelectedFile(file)}
            >
              <div className="file-card-top">
                <span
                  className="file-icon"
                  style={{ background: `${file.color}18`, color: file.color }}
                >
                  <Icon name={iconName} size={22} />
                </span>
                <div className="file-actions">
                  {(file.downloadUrl || file.storageKey) && (
                    <button
                      type="button"
                      aria-label={`Tải xuống ${file.name}`}
                      disabled={downloadingId === file.id}
                      onClick={(event) => {
                        event.stopPropagation()
                        void handleDownloadMaterial(file)
                      }}
                    >
                      <Icon name="download" size={15}  />
                    </button>
                  )}
                  <button
                    type="button"
                    aria-label={`Xem chi tiết ${file.name}`}
                    onClick={(event) => {
                      event.stopPropagation()
                      setSelectedFile(file)
                    }}
                  >
                    <Icon name="info" size={15}  />
                  </button>
                  {canManage && (
                    <button
                      type="button"
                      className="file-action-danger"
                      aria-label={`Xóa ${file.name}`}
                      disabled={deletingId === file.id}
                      onClick={(event) => {
                        event.stopPropagation()
                        void handleDeleteMaterial(file)
                      }}
                    >
                      <Icon name="delete" size={15}  />
                    </button>
                  )}
                </div>
              </div>
              <div className="file-card-body">
                <span className="file-type">{file.type.toUpperCase()}</span>
                <h3>{file.name}</h3>
                <p>
                  {file.size} <span>•</span> {file.modified}
                </p>
              </div>
              <div className="file-card-footer">
                <span className="file-owner">{file.owner}</span>
                <button
                  type="button"
                  className="text-link"
                  onClick={(event) => {
                    event.stopPropagation()
                    setSelectedFile(file)
                  }}
                >
                  Chi tiết
                </button>
              </div>
            </article>
          )
        })}
      </div>

      {visible.length === 0 && (
        <div className="empty-state">
          <div className="empty-icon">
            <Icon name="description" size={22}  />
          </div>
          <h3>Không tìm thấy tài liệu</h3>
          <p>Thử đổi thư mục hoặc từ khóa tìm kiếm.</p>
        </div>
      )}

      {/* Modal thêm tài liệu */}
      {createOpen && (
        <div className="modal-overlay" onClick={() => setCreateOpen(false)} role="presentation">
          <div
            ref={createDialogRef}
            className="modal-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="create-material-title"
            onClick={(event) => event.stopPropagation()}
          >
            <div className="modal-head">
              <div>
                <span className="modal-kicker">
                  <Icon name="description" size={13}  /> Chia sẻ học liệu
                </span>
                <h2 id="create-material-title">Thêm tài liệu</h2>
                <p>Lưu thông tin học liệu để giáo viên và học sinh tra cứu nhanh.</p>
              </div>
              <button
                type="button"
                className="modal-close"
                onClick={() => setCreateOpen(false)}
                aria-label="Đóng"
              >
                <Icon name="close" size={18}  />
              </button>
            </div>

            <form onSubmit={(event) => void handleCreateMaterial(event)}>
              {createError && (
                <div className="inline-alert inline-alert-error" role="alert">
                  <Icon name="warning" size={16}  />
                  <span>{createError}</span>
                </div>
              )}

              <label className="form-field">
                <span>Chọn tệp tải lên</span>
                <input
                  type="file"
                  onChange={(e) => handleFilePicked(e.target.files?.[0] ?? null)}
                  required
                />
                {uploadFile && (
                  <small style={{ color: 'var(--muted)', marginTop: '4px' }}>
                    {uploadFile.name} • {formatFileSize(uploadFile.size)}
                  </small>
                )}
              </label>

              <label className="form-field">
                <span>Tên tài liệu</span>
                <input
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Ví dụ: Slide Chương II – Hàm số bậc hai.pptx"
                  required
                />
              </label>

              <div className="form-row">
                <label className="form-field">
                  <span>Định dạng</span>
                  <select value={type} onChange={(e) => setType(e.target.value as FileType)}>
                    <option value="pdf">PDF (Bài giảng)</option>
                    <option value="slide">Slide (Bài giảng)</option>
                    <option value="doc">DOC (Đề &amp; Tài liệu)</option>
                    <option value="video">Video</option>
                    <option value="image">Hình ảnh</option>
                    <option value="other">Khác</option>
                  </select>
                </label>
                <label className="form-field">
                  <span>Gắn với lớp học (tùy chọn)</span>
                  <select value={classId} onChange={(e) => setClassId(e.target.value)}>
                    <option value="">Dùng chung toàn không gian</option>
                    {classes.map((cls) => (
                      <option key={cls.id} value={cls.id}>
                        {cls.title} ({cls.grade})
                      </option>
                    ))}
                  </select>
                </label>
              </div>

              <div className="modal-actions">
                <button
                  type="button"
                  className="button button-muted"
                  onClick={() => setCreateOpen(false)}
                >
                  Hủy
                </button>
                <button type="submit" className="button button-primary" disabled={creating}>
                  <Icon name="add" size={16}  /> {creating ? 'Đang lưu...' : 'Thêm tài liệu'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal chi tiết tài liệu */}
      {selectedFile && (
        <div className="modal-overlay" onClick={() => setSelectedFile(null)} role="presentation">
          <div
            ref={detailDialogRef}
            className="modal-card"
            role="dialog"
            aria-modal="true"
            aria-labelledby="material-detail-title"
            onClick={(event) => event.stopPropagation()}
          >
            <div className="modal-head">
              <div>
                <span className="modal-kicker">
                  {fileTypeLabels[selectedFile.type] ?? selectedFile.type.toUpperCase()}
                </span>
                <h2 id="material-detail-title">{selectedFile.name}</h2>
                <p>Chi tiết siêu dữ liệu tài liệu trong kho học liệu EduRoom.</p>
              </div>
              <button
                type="button"
                className="modal-close"
                onClick={() => setSelectedFile(null)}
                aria-label="Đóng"
              >
                <Icon name="close" size={18}  />
              </button>
            </div>

            <div className="modal-section-stack">
              <div className="info-grid">
                <div className="info-tile">
                  <span>Định dạng</span>
                  <strong>{selectedFile.type.toUpperCase()}</strong>
                </div>
                <div className="info-tile">
                  <span>Dung lượng</span>
                  <strong>{selectedFile.size}</strong>
                </div>
                <div className="info-tile">
                  <span>Người đăng</span>
                  <strong>{selectedFile.owner}</strong>
                </div>
                <div className="info-tile">
                  <span>Cập nhật</span>
                  <strong>{selectedFile.modified}</strong>
                </div>
              </div>

              <div className="modal-actions modal-actions-spread">
                <div style={{ display: 'flex', gap: '8px' }}>
                  <button
                    type="button"
                    className="button button-muted"
                    onClick={() => setSelectedFile(null)}
                  >
                    Đóng
                  </button>
                  {(selectedFile.downloadUrl || selectedFile.storageKey) && (
                    <button
                      type="button"
                      className="button button-primary"
                      disabled={downloadingId === selectedFile.id}
                      onClick={() => void handleDownloadMaterial(selectedFile)}
                    >
                      <Icon name="download" size={15}  />{' '}
                      {downloadingId === selectedFile.id ? 'Đang tải...' : 'Tải xuống'}
                    </button>
                  )}
                </div>
                {canManage && (
                  <button
                    type="button"
                    className="button button-danger-soft"
                    disabled={deletingId === selectedFile.id}
                    onClick={() => void handleDeleteMaterial(selectedFile)}
                  >
                    <Icon name="delete" size={15}  />{' '}
                    {deletingId === selectedFile.id ? 'Đang xóa...' : 'Xóa tài liệu'}
                  </button>
                )}
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}
