import { useCallback, useEffect, useRef, useState } from 'react'

export type AnnotationTool =
  | 'cursor'
  | 'pen'
  | 'highlight'
  | 'line'
  | 'arrow'
  | 'rect'
  | 'ellipse'
  | 'laser'
  | 'control'

export interface RemoteControlEvent {
  kind: 'move' | 'down' | 'up' | 'wheel' | 'key'
  x?: number
  y?: number
  button?: 'left' | 'right' | 'middle'
  deltaY?: number
  key?: string
}

export interface NormalizedPoint {
  x: number
  y: number
}

export interface ScreenAnnotationStroke {
  id: string
  tool: Exclude<AnnotationTool, 'cursor' | 'laser'>
  color: string
  width: number
  points: NormalizedPoint[]
  authorId: string
  authorName: string
}

export interface RemoteLaserPoint {
  x: number
  y: number
  color: string
  authorId: string
  authorName: string
  ts: number
}

interface ScreenAnnotationOverlayProps {
  strokes: ScreenAnnotationStroke[]
  canAnnotate: boolean
  canRemoteControl?: boolean
  canUndo?: boolean
  canRedo?: boolean
  isReplaying?: boolean
  defaultTool?: AnnotationTool
  authorId: string
  authorName: string
  remoteLaser?: RemoteLaserPoint | null
  onAddStroke?: (stroke: ScreenAnnotationStroke) => void
  onUndo?: () => void
  onRedo?: () => void
  onReplay?: () => void
  onClear?: () => void
  onLaserMove?: (point: NormalizedPoint, color: string) => void
  onRemoteControl?: (event: RemoteControlEvent) => void
}

const ANNOTATE_COLORS = ['#ff4d4f', '#facc15', '#22c55e', '#38bdf8', '#ffffff']

function drawStroke(
  ctx: CanvasRenderingContext2D,
  stroke: Pick<ScreenAnnotationStroke, 'tool' | 'color' | 'width' | 'points'>,
  width: number,
  height: number,
) {
  if (!stroke.points.length) return
  ctx.save()
  ctx.strokeStyle = stroke.color
  ctx.lineCap = 'round'
  ctx.lineJoin = 'round'

  if (stroke.tool === 'highlight') {
    ctx.globalAlpha = 0.38
    ctx.lineWidth = Math.max(12, stroke.width * 4.5)
  } else {
    ctx.globalAlpha = 1
    ctx.lineWidth = stroke.width
  }

  const p0 = stroke.points[0]
  const pLast = stroke.points[stroke.points.length - 1]

  if (stroke.tool === 'line') {
    ctx.beginPath()
    ctx.moveTo(p0.x * width, p0.y * height)
    ctx.lineTo(pLast.x * width, pLast.y * height)
    ctx.stroke()
  } else if (stroke.tool === 'arrow') {
    const x1 = p0.x * width
    const y1 = p0.y * height
    const x2 = pLast.x * width
    const y2 = pLast.y * height
    const headLen = Math.max(12, stroke.width * 4)
    const angle = Math.atan2(y2 - y1, x2 - x1)
    ctx.beginPath()
    ctx.moveTo(x1, y1)
    ctx.lineTo(x2, y2)
    ctx.stroke()
    ctx.beginPath()
    ctx.moveTo(x2, y2)
    ctx.lineTo(x2 - headLen * Math.cos(angle - Math.PI / 6), y2 - headLen * Math.sin(angle - Math.PI / 6))
    ctx.lineTo(x2 - headLen * Math.cos(angle + Math.PI / 6), y2 - headLen * Math.sin(angle + Math.PI / 6))
    ctx.closePath()
    ctx.fillStyle = stroke.color
    ctx.fill()
  } else if (stroke.tool === 'rect') {
    ctx.strokeRect(
      p0.x * width,
      p0.y * height,
      (pLast.x - p0.x) * width,
      (pLast.y - p0.y) * height,
    )
  } else if (stroke.tool === 'ellipse') {
    const cx = ((p0.x + pLast.x) / 2) * width
    const cy = ((p0.y + pLast.y) / 2) * height
    const rx = Math.abs((pLast.x - p0.x) * width) / 2
    const ry = Math.abs((pLast.y - p0.y) * height) / 2
    ctx.beginPath()
    ctx.ellipse(cx, cy, Math.max(1, rx), Math.max(1, ry), 0, 0, Math.PI * 2)
    ctx.stroke()
  } else {
    ctx.beginPath()
    ctx.moveTo(p0.x * width, p0.y * height)
    for (let i = 1; i < stroke.points.length; i += 1) {
      ctx.lineTo(stroke.points[i].x * width, stroke.points[i].y * height)
    }
    if (stroke.points.length === 1) {
      ctx.lineTo(p0.x * width + 0.5, p0.y * height + 0.5)
    }
    ctx.stroke()
  }
  ctx.restore()
}

export function ScreenAnnotationOverlay({
  strokes,
  canAnnotate,
  canRemoteControl = false,
  canUndo,
  canRedo = false,
  isReplaying = false,
  defaultTool = 'pen',
  authorId,
  authorName,
  remoteLaser = null,
  onAddStroke,
  onUndo,
  onRedo,
  onReplay,
  onClear,
  onLaserMove,
  onRemoteControl,
}: ScreenAnnotationOverlayProps) {
  const [tool, setTool] = useState<AnnotationTool>(defaultTool)
  const [color, setColor] = useState<string>(ANNOTATE_COLORS[0])
  const [toolbarOpen, setToolbarOpen] = useState(true)
  const [localLaser, setLocalLaser] = useState<NormalizedPoint | null>(null)
  const [draft, setDraft] = useState<ScreenAnnotationStroke | null>(null)

  const canvasRef = useRef<HTMLCanvasElement>(null)
  const containerRef = useRef<HTMLDivElement>(null)
  const drawingRef = useRef<ScreenAnnotationStroke | null>(null)
  const lastLaserEmitRef = useRef(0)
  const lastControlMoveRef = useRef(0)

  const repaint = useCallback(() => {
    const canvas = canvasRef.current
    if (!canvas) return
    const ctx = canvas.getContext('2d')
    if (!ctx) return
    const rect = canvas.getBoundingClientRect()
    const dpr = window.devicePixelRatio || 1
    const targetW = Math.max(1, Math.round(rect.width * dpr))
    const targetH = Math.max(1, Math.round(rect.height * dpr))
    if (canvas.width !== targetW || canvas.height !== targetH) {
      canvas.width = targetW
      canvas.height = targetH
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    ctx.clearRect(0, 0, rect.width, rect.height)

    for (const s of strokes) {
      drawStroke(ctx, s, rect.width, rect.height)
    }
    if (draft) {
      drawStroke(ctx, draft, rect.width, rect.height)
    }
  }, [strokes, draft])

  useEffect(() => {
    repaint()
  }, [repaint])

  useEffect(() => {
    const el = containerRef.current
    if (!el || typeof ResizeObserver === 'undefined') return
    const ro = new ResizeObserver(() => repaint())
    ro.observe(el)
    return () => ro.disconnect()
  }, [repaint])

  const getNormalizedPoint = (e: React.PointerEvent<HTMLCanvasElement>): NormalizedPoint | null => {
    const canvas = canvasRef.current
    if (!canvas) return null
    const rect = canvas.getBoundingClientRect()
    if (rect.width <= 0 || rect.height <= 0) return null
    const x = Math.min(1, Math.max(0, (e.clientX - rect.left) / rect.width))
    const y = Math.min(1, Math.max(0, (e.clientY - rect.top) / rect.height))
    return { x, y }
  }

  const handlePointerDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!canAnnotate || tool === 'cursor') return
    const pt = getNormalizedPoint(e)
    if (!pt) return
    e.stopPropagation()

    if (tool === 'control') {
      canvasRef.current?.focus()
      const button = e.button === 2 ? 'right' : e.button === 1 ? 'middle' : 'left'
      onRemoteControl?.({ kind: 'down', x: pt.x, y: pt.y, button })
      return
    }

    if (tool === 'laser') {
      setLocalLaser(pt)
      onLaserMove?.(pt, color)
      return
    }

    e.currentTarget.setPointerCapture(e.pointerId)
    const stroke: ScreenAnnotationStroke = {
      id: `${authorId}-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
      tool,
      color,
      width: 3,
      points: [pt],
      authorId,
      authorName,
    }
    drawingRef.current = stroke
    setDraft(stroke)
  }

  const handlePointerMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!canAnnotate || tool === 'cursor') return
    const pt = getNormalizedPoint(e)
    if (!pt) return

    if (tool === 'control') {
      const now = Date.now()
      if (now - lastControlMoveRef.current > 35) {
        lastControlMoveRef.current = now
        onRemoteControl?.({ kind: 'move', x: pt.x, y: pt.y })
      }
      return
    }

    if (tool === 'laser') {
      setLocalLaser(pt)
      const now = Date.now()
      if (now - lastLaserEmitRef.current > 45) {
        lastLaserEmitRef.current = now
        onLaserMove?.(pt, color)
      }
      return
    }

    const current = drawingRef.current
    if (!current) return
    e.stopPropagation()

    const nextPoints =
      current.tool === 'line' ||
      current.tool === 'arrow' ||
      current.tool === 'rect' ||
      current.tool === 'ellipse'
        ? [current.points[0], pt]
        : [...current.points, pt]
    const updated: ScreenAnnotationStroke = { ...current, points: nextPoints }
    drawingRef.current = updated
    setDraft(updated)
  }

  const finishDrawing = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (tool === 'control') {
      const pt = getNormalizedPoint(e)
      if (pt) {
        const button = e.button === 2 ? 'right' : e.button === 1 ? 'middle' : 'left'
        onRemoteControl?.({ kind: 'up', x: pt.x, y: pt.y, button })
      }
      return
    }
    if (tool === 'laser') {
      setLocalLaser(null)
      return
    }
    const current = drawingRef.current
    if (!current) return
    e.stopPropagation()
    try {
      e.currentTarget.releasePointerCapture(e.pointerId)
    } catch {
      // Ignore if pointer capture already released
    }
    drawingRef.current = null
    setDraft(null)
    onAddStroke?.(current)
  }

  const interactive = canAnnotate && tool !== 'cursor'

  return (
    <div ref={containerRef} className="screen-annotate-layer">
      <canvas
        ref={canvasRef}
        tabIndex={tool === 'control' ? 0 : -1}
        className={`screen-annotate-canvas ${interactive ? 'is-drawing' : ''}`}
        style={{
          cursor: interactive
            ? tool === 'laser'
              ? 'none'
              : tool === 'control'
                ? 'pointer'
                : 'crosshair'
            : 'default',
        }}
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={finishDrawing}
        onPointerCancel={finishDrawing}
        onContextMenu={(e) => {
          if (tool === 'control') e.preventDefault()
        }}
        onWheel={(e) => {
          if (tool !== 'control') return
          e.stopPropagation()
          onRemoteControl?.({ kind: 'wheel', deltaY: e.deltaY })
        }}
        onKeyDown={(e) => {
          if (tool !== 'control') return
          e.stopPropagation()
          onRemoteControl?.({ kind: 'key', key: e.key })
        }}
        onPointerLeave={() => {
          if (tool === 'laser') setLocalLaser(null)
        }}
      />

      {tool === 'control' && canAnnotate && (
        <div className="screen-control-badge">
          Đang điều khiển qua Desktop Helper (học sinh phải bật quyền · Ctrl+Shift+Q để dừng)
        </div>
      )}

      {localLaser && (
        <span
          className="screen-laser-dot"
          style={{
            left: `${localLaser.x * 100}%`,
            top: `${localLaser.y * 100}%`,
            backgroundColor: color,
            boxShadow: `0 0 12px 4px ${color}`,
          }}
        />
      )}

      {remoteLaser && (
        <span
          className="screen-laser-dot is-remote"
          style={{
            left: `${remoteLaser.x * 100}%`,
            top: `${remoteLaser.y * 100}%`,
            backgroundColor: remoteLaser.color,
            boxShadow: `0 0 12px 4px ${remoteLaser.color}`,
          }}
          title={remoteLaser.authorName}
        >
          <span className="screen-laser-label">{remoteLaser.authorName}</span>
        </span>
      )}

      {canAnnotate && (
        <div
          className="screen-annotate-toolbar"
          onClick={(e) => e.stopPropagation()}
          onPointerDown={(e) => e.stopPropagation()}
        >
          <button
            type="button"
            className={`annotate-tool-btn ${toolbarOpen ? 'is-active' : ''}`}
            onClick={() => setToolbarOpen((v) => !v)}
            title={toolbarOpen ? 'Thu gọn thanh chú thích' : 'Mở thanh vẽ trên màn hình share'}
          >
            ✏️
          </button>
          {toolbarOpen && (
            <>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'cursor' ? 'is-active' : ''}`}
                onClick={() => setTool('cursor')}
                title="Chuột (tạm tắt vẽ)"
              >
                ↖
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'pen' ? 'is-active' : ''}`}
                onClick={() => setTool('pen')}
                title="Bút vẽ"
              >
                Bút
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'highlight' ? 'is-active' : ''}`}
                onClick={() => setTool('highlight')}
                title="Dạ quang"
              >
                Highlight
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'line' ? 'is-active' : ''}`}
                onClick={() => setTool('line')}
                title="Đường thẳng"
              >
                ╱
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'arrow' ? 'is-active' : ''}`}
                onClick={() => setTool('arrow')}
                title="Mũi tên"
              >
                ➜
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'rect' ? 'is-active' : ''}`}
                onClick={() => setTool('rect')}
                title="Khung chữ nhật"
              >
                ▭
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'ellipse' ? 'is-active' : ''}`}
                onClick={() => setTool('ellipse')}
                title="Hình tròn / Elip"
              >
                ◯
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${tool === 'laser' ? 'is-active' : ''}`}
                onClick={() => setTool('laser')}
                title="Con trỏ Laser"
              >
                Laser
              </button>
              {canRemoteControl && (
                <button
                  type="button"
                  className={`annotate-tool-btn is-control ${tool === 'control' ? 'is-active' : ''}`}
                  onClick={() => setTool('control')}
                  title="Điều khiển chuột & bàn phím máy học sinh qua EduZoom Desktop Helper"
                >
                  Điều khiển
                </button>
              )}
              <span className="annotate-divider" />
              {ANNOTATE_COLORS.map((c) => (
                <button
                  key={c}
                  type="button"
                  className={`annotate-color-dot ${color === c ? 'is-active' : ''}`}
                  style={{ backgroundColor: c }}
                  onClick={() => setColor(c)}
                  aria-label={`Chọn màu ${c}`}
                />
              ))}
              <span className="annotate-divider" />
              <button
                type="button"
                className="annotate-tool-btn"
                onClick={() => onUndo?.()}
                title="Quay lại bước trước (Undo)"
                disabled={!(canUndo ?? strokes.length > 0)}
              >
                ↶ Trước
              </button>
              <button
                type="button"
                className="annotate-tool-btn"
                onClick={() => onRedo?.()}
                title="Tiến tới bước sau (Redo)"
                disabled={!canRedo}
              >
                ↷ Sau
              </button>
              <button
                type="button"
                className={`annotate-tool-btn ${isReplaying ? 'is-active' : ''}`}
                onClick={() => onReplay?.()}
                title={isReplaying ? 'Dừng phát lại' : 'Phát lại từng nét vẽ từ đầu (Replay)'}
                disabled={!isReplaying && strokes.length === 0 && !canRedo}
              >
                {isReplaying ? '⏹ Dừng' : '▶ Replay'}
              </button>
              <button
                type="button"
                className="annotate-tool-btn is-danger"
                onClick={() => onClear?.()}
                title="Xóa tất cả nét chú thích"
                disabled={strokes.length === 0}
              >
                Xóa
              </button>
            </>
          )}
        </div>
      )}
    </div>
  )
}
