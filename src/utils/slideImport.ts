import { uploadMultipartFile } from '../api/client'

export interface UploadedSlideItem {
  id: string
  title: string
  downloadUrl: string
}

const MAX_PDF_PAGES = 40
const TARGET_WIDTH = 1600

function naturalSortFiles(files: File[]): File[] {
  return [...files].sort((a, b) =>
    a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' }),
  )
}

function baseNameOf(filename: string): string {
  return filename.replace(/\.[^.]+$/, '').trim() || 'Slide'
}

async function renderPdfToImageFiles(pdfFile: File): Promise<File[]> {
  const [pdfjsLib, workerMod] = await Promise.all([
    import('pdfjs-dist'),
    import('pdfjs-dist/build/pdf.worker.min.mjs?url'),
  ])

  pdfjsLib.GlobalWorkerOptions.workerSrc = workerMod.default

  const buffer = await pdfFile.arrayBuffer()
  const loadingTask = pdfjsLib.getDocument({ data: buffer })
  const pdf = await loadingTask.promise
  const pageCount = Math.min(pdf.numPages, MAX_PDF_PAGES)
  const prefix = baseNameOf(pdfFile.name)
  const out: File[] = []

  for (let pageNo = 1; pageNo <= pageCount; pageNo += 1) {
    const page = await pdf.getPage(pageNo)
    const rawViewport = page.getViewport({ scale: 1 })
    const scale = Math.min(2.2, Math.max(1, TARGET_WIDTH / Math.max(1, rawViewport.width)))
    const viewport = page.getViewport({ scale })

    const canvas = document.createElement('canvas')
    canvas.width = Math.round(viewport.width)
    canvas.height = Math.round(viewport.height)
    const ctx = canvas.getContext('2d')
    if (!ctx) continue

    ctx.fillStyle = '#ffffff'
    ctx.fillRect(0, 0, canvas.width, canvas.height)

    await page.render({ canvasContext: ctx, viewport, canvas }).promise

    const blob = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob((b) => resolve(b), 'image/jpeg', 0.88),
    )
    if (!blob) continue

    const fileName = `${prefix}-trang-${String(pageNo).padStart(2, '0')}.jpg`
    out.push(new File([blob], fileName, { type: 'image/jpeg' }))
  }

  return out
}

/**
 * Chuyển danh sách tệp ảnh (PNG/JPG/WebP) hoặc PDF thành từng trang slide,
 * tải lên `/api/files/upload` (thư mục `whiteboard/session-<id>`) và trả về danh sách slide.
 */
export async function importSlidesForSession(
  sessionId: string | number,
  selectedFiles: FileList | File[],
  onProgress?: (message: string) => void,
): Promise<UploadedSlideItem[]> {
  const files = naturalSortFiles(Array.from(selectedFiles))
  const imageFiles: File[] = []

  for (const file of files) {
    const lower = file.name.toLowerCase()
    if (file.type === 'application/pdf' || lower.endsWith('.pdf')) {
      onProgress?.(`Đang tách trang PDF "${file.name}"...`)
      const rendered = await renderPdfToImageFiles(file)
      imageFiles.push(...rendered)
    } else if (file.type.startsWith('image/') || /\.(png|jpe?g|webp|gif)$/i.test(lower)) {
      imageFiles.push(file)
    }
  }

  if (imageFiles.length === 0) {
    throw new Error('Chỉ hỗ trợ tệp ảnh (PNG, JPG, WebP) hoặc PDF xuất từ PowerPoint / Canva.')
  }

  const folder = `whiteboard/session-${sessionId}`
  const uploaded: UploadedSlideItem[] = []
  for (let i = 0; i < imageFiles.length; i += 1) {
    onProgress?.(`Đang tải slide ${i + 1} / ${imageFiles.length}...`)
    const dto = await uploadMultipartFile(imageFiles[i], folder)
    uploaded.push({
      id: `${Date.now()}-${i}-${Math.random().toString(36).slice(2, 6)}`,
      title: `Slide ${i + 1} · ${baseNameOf(imageFiles[i].name)}`,
      downloadUrl: dto.downloadUrl,
    })
  }
  return uploaded
}
