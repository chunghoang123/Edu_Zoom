import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import AgoraRTC, {
  type IAgoraRTCClient,
  type IAgoraRTCRemoteUser,
  type ICameraVideoTrack,
  type ILocalTrack,
  type ILocalVideoTrack,
  type IMicrophoneAudioTrack,
} from 'agora-rtc-sdk-ng'
import { Icon } from './Icon'
import {
  ScreenAnnotationOverlay,
  type NormalizedPoint,
  type RemoteControlEvent,
  type RemoteLaserPoint,
  type ScreenAnnotationStroke,
} from './ScreenAnnotationOverlay'
import type { AuthUser, SessionParticipant } from '../types'

export type VideoViewMode = 'dock' | 'gallery'

interface VideoConferenceProps {
  sessionId: string
  user: AuthUser
  channelName: string
  token: string
  appId: string
  isVideoCallReady: boolean
  micOn: boolean
  cameraOn: boolean
  viewMode?: VideoViewMode
  screenShareRequested?: boolean
  isStaff?: boolean
  participants?: SessionParticipant[]
  screenAnnotations?: ScreenAnnotationStroke[]
  canUndoAnnotation?: boolean
  canRedoAnnotation?: boolean
  isReplayingAnnotation?: boolean
  remoteScreenSharerUid?: string | null
  remoteLaser?: RemoteLaserPoint | null
  onScreenAnnotationAdd?: (stroke: ScreenAnnotationStroke) => void
  onScreenAnnotationUndo?: () => void
  onScreenAnnotationRedo?: () => void
  onScreenAnnotationReplay?: () => void
  onScreenAnnotationClear?: () => void
  onScreenLaserMove?: (point: NormalizedPoint, color: string) => void
  onRemoteControl?: (event: RemoteControlEvent, targetUserId: string) => void
  onMicChange?: (next: boolean) => void
  onCameraChange?: (next: boolean) => void
  onScreenShareChange?: (next: boolean) => void
  onViewModeChange?: (mode: VideoViewMode) => void
  onOpenDesktopPen?: () => void
  onCloseDesktopPen?: () => void
  onTokenRefresh?: () => Promise<string | null>
  onError?: (message: string) => void
}

interface RemoteParticipant {
  uid: string
  user: IAgoraRTCRemoteUser
  audioOn: boolean
  videoOn: boolean
}

function initialsOf(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean)
  if (parts.length === 0) return 'U'
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase()
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase()
}

function formatAgoraError(err: unknown, fallback: string): string {
  const raw = err instanceof Error ? err.message : String(err ?? '')
  const code = typeof err === 'object' && err !== null && 'code' in err ? String((err as { code?: unknown }).code ?? '') : ''

  if (code === 'NOT_SUPPORTED' || /NotSupportedError|NOT_SUPPORTED/i.test(raw)) {
    return 'Trình duyệt/tab hiện tại không hỗ trợ chia sẻ màn hình hoặc WebRTC đầy đủ. Hãy mở http://localhost:5173 bằng Chrome hoặc Edge ngoài.'
  }
  if (code === 'PERMISSION_DENIED' || /NotAllowedError|PERMISSION_DENIED|Permission denied/i.test(raw)) {
    return 'Bạn đã hủy hoặc từ chối quyền truy cập thiết bị/màn hình.'
  }
  if (code === 'DEVICE_NOT_FOUND' || /NotFoundError|DEVICE_NOT_FOUND/i.test(raw)) {
    return 'Không tìm thấy Micro hoặc Camera trên thiết bị này.'
  }
  return raw || fallback
}

function RemoteVideoTile({
  participant,
  displayName,
  isSpeaking,
  isPinned,
  isSpotlight,
  isSharingScreen,
  annotationOverlay,
  onTogglePin,
}: {
  participant: RemoteParticipant
  displayName: string
  isSpeaking: boolean
  isPinned: boolean
  isSpotlight?: boolean
  isSharingScreen?: boolean
  annotationOverlay?: React.ReactNode
  onTogglePin: () => void
}) {
  const containerRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const el = containerRef.current
    const track = participant.user.videoTrack
    if (!el || !track || !participant.videoOn) return
    track.play(el)
    return () => {
      track.stop()
    }
  }, [participant.user.videoTrack, participant.videoOn])

  return (
    <div
      className={`video-tile remote-video ${isSpeaking ? 'is-speaking' : ''} ${isPinned ? 'is-pinned' : ''} ${isSpotlight ? 'is-spotlight' : ''} ${isSharingScreen ? 'is-sharing-screen' : ''}`}
    >
      <div className="video-user-label">
        {isPinned && <span className="video-pin-badge">📌</span>}
        <span>
          {displayName}
          {isSharingScreen ? ' • Đang chia sẻ màn hình' : ''}
        </span>
      </div>
      <button
        type="button"
        className={`video-tile-pin-btn ${isPinned ? 'is-active' : ''}`}
        onClick={onTogglePin}
        title={isPinned ? 'Bỏ ghim người này' : 'Ghim màn hình (Spotlight)'}
        aria-label={isPinned ? 'Bỏ ghim' : 'Ghim'}
      >
        <Icon name="push_pin" size={12} />
      </button>
      <div className="video-container">
        {participant.videoOn ? (
          <div ref={containerRef} className="agora-video-surface" />
        ) : (
          <div className="video-tile-off">
            <span className="video-tile-avatar">{initialsOf(displayName)}</span>
            <span>Camera tắt</span>
          </div>
        )}
        {annotationOverlay}
      </div>
      <div className="video-tile-badges">
        <span
          className={`video-status-dot ${participant.audioOn ? 'is-on' : 'is-muted'}`}
          title={participant.audioOn ? 'Mic đang bật' : 'Mic đang tắt'}
        >
          <Icon name={participant.audioOn ? 'mic' : 'mic_off'} size={13} />
        </span>
      </div>
    </div>
  )
}

export function VideoConference({
  sessionId,
  user,
  channelName,
  token,
  appId,
  isVideoCallReady,
  micOn,
  cameraOn,
  viewMode = 'dock',
  screenShareRequested = false,
  isStaff = false,
  participants = [],
  screenAnnotations = [],
  canUndoAnnotation,
  canRedoAnnotation = false,
  isReplayingAnnotation = false,
  remoteScreenSharerUid = null,
  remoteLaser = null,
  onScreenAnnotationAdd,
  onScreenAnnotationUndo,
  onScreenAnnotationRedo,
  onScreenAnnotationReplay,
  onScreenAnnotationClear,
  onScreenLaserMove,
  onRemoteControl,
  onMicChange,
  onCameraChange,
  onScreenShareChange,
  onViewModeChange,
  onOpenDesktopPen,
  onCloseDesktopPen,
  onTokenRefresh,
  onError,
}: VideoConferenceProps) {
  const [isScreenSharing, setIsScreenSharing] = useState(false)
  const [remoteUsers, setRemoteUsers] = useState<Map<string, RemoteParticipant>>(() => new Map())
  const [connectionError, setConnectionError] = useState<string | null>(null)
  const [joinedChannel, setJoinedChannel] = useState(false)
  const [activeSpeakers, setActiveSpeakers] = useState<Set<string>>(() => new Set())
  const [pinnedUid, setPinnedUid] = useState<string | null>(null)
  const [networkQuality, setNetworkQuality] = useState<'good' | 'fair' | 'poor'>('good')
  const [galleryLayout, setGalleryLayout] = useState<'grid' | 'speaker'>('grid')
  const [devicesOpen, setDevicesOpen] = useState(false)
  const [mics, setMics] = useState<MediaDeviceInfo[]>([])
  const [cameras, setCameras] = useState<MediaDeviceInfo[]>([])
  const [selectedMicId, setSelectedMicId] = useState<string>('')
  const [selectedCamId, setSelectedCamId] = useState<string>('')
  const [hasAudioTrack, setHasAudioTrack] = useState(false)
  const [hasVideoTrack, setHasVideoTrack] = useState(false)

  const clientRef = useRef<IAgoraRTCClient | null>(null)
  const localAudioTrackRef = useRef<IMicrophoneAudioTrack | null>(null)
  const localVideoTrackRef = useRef<ICameraVideoTrack | null>(null)
  const screenTrackRef = useRef<ILocalVideoTrack | null>(null)
  const localVideoElRef = useRef<HTMLDivElement>(null)

  const tokenRef = useRef(token)
  const micOnRef = useRef(micOn)
  const cameraOnRef = useRef(cameraOn)
  const isScreenSharingRef = useRef(isScreenSharing)
  const onErrorRef = useRef(onError)
  const onTokenRefreshRef = useRef(onTokenRefresh)
  const onScreenShareChangeRef = useRef(onScreenShareChange)
  const onViewModeChangeRef = useRef(onViewModeChange)
  const localUid = String(user.id)

  useEffect(() => {
    tokenRef.current = token
  }, [token])

  useEffect(() => {
    micOnRef.current = micOn
  }, [micOn])

  useEffect(() => {
    cameraOnRef.current = cameraOn
  }, [cameraOn])

  useEffect(() => {
    isScreenSharingRef.current = isScreenSharing
  }, [isScreenSharing])

  useEffect(() => {
    onErrorRef.current = onError
  }, [onError])

  useEffect(() => {
    onTokenRefreshRef.current = onTokenRefresh
  }, [onTokenRefresh])

  useEffect(() => {
    onScreenShareChangeRef.current = onScreenShareChange
  }, [onScreenShareChange])

  useEffect(() => {
    onViewModeChangeRef.current = onViewModeChange
  }, [onViewModeChange])

  const participantNameById = useMemo(() => {
    const map = new Map<string, string>()
    for (const person of participants) {
      map.set(String(person.id), person.name)
    }
    return map
  }, [participants])

  const stopLocalMediaTracks = useCallback(() => {
    if (screenTrackRef.current) {
      screenTrackRef.current.stop()
      screenTrackRef.current.close()
      screenTrackRef.current = null
    }
    if (localAudioTrackRef.current) {
      localAudioTrackRef.current.stop()
      localAudioTrackRef.current.close()
      localAudioTrackRef.current = null
    }
    if (localVideoTrackRef.current) {
      localVideoTrackRef.current.stop()
      localVideoTrackRef.current.close()
      localVideoTrackRef.current = null
    }
    setHasAudioTrack(false)
    setHasVideoTrack(false)
  }, [])

  // Load audio/video devices for Zoom-style device picker
  const refreshDevices = useCallback(async () => {
    try {
      const [micList, camList] = await Promise.all([
        AgoraRTC.getMicrophones().catch(() => [] as MediaDeviceInfo[]),
        AgoraRTC.getCameras().catch(() => [] as MediaDeviceInfo[]),
      ])
      setMics(micList)
      setCameras(camList)
    } catch {
      // Ignore device enumeration errors
    }
  }, [])

  // Join & leave Agora channel (NO `token` in deps — token renewal uses client.renewToken)
  useEffect(() => {
    if (!isVideoCallReady || !channelName || !appId || !tokenRef.current) return

    let cancelled = false
    const client = AgoraRTC.createClient({ mode: 'rtc', codec: 'vp8' })
    clientRef.current = client

    const refreshToken = async () => {
      if (!onTokenRefreshRef.current || cancelled) return
      try {
        const nextToken = await onTokenRefreshRef.current()
        if (nextToken && !cancelled && clientRef.current) {
          tokenRef.current = nextToken
          await clientRef.current.renewToken(nextToken)
        }
      } catch (err) {
        console.error('Failed to renew Agora token:', err)
      }
    }

    const handleUserPublished = async (
      remoteUser: IAgoraRTCRemoteUser,
      mediaType: 'audio' | 'video',
    ) => {
      await client.subscribe(remoteUser, mediaType)
      if (cancelled) return

      if (mediaType === 'audio') {
        remoteUser.audioTrack?.play()
      }

      const uid = String(remoteUser.uid)
      setRemoteUsers((prev) => {
        const next = new Map(prev)
        const existing = next.get(uid)
        next.set(uid, {
          uid,
          user: remoteUser,
          audioOn:
            mediaType === 'audio' ? true : (existing?.audioOn ?? Boolean(remoteUser.audioTrack)),
          videoOn:
            mediaType === 'video' ? true : (existing?.videoOn ?? Boolean(remoteUser.videoTrack)),
        })
        return next
      })
    }

    const handleUserUnpublished = (
      remoteUser: IAgoraRTCRemoteUser,
      mediaType: 'audio' | 'video',
    ) => {
      const uid = String(remoteUser.uid)
      setRemoteUsers((prev) => {
        const next = new Map(prev)
        const existing = next.get(uid)
        if (!existing) return prev
        next.set(uid, {
          ...existing,
          user: remoteUser,
          audioOn: mediaType === 'audio' ? false : existing.audioOn,
          videoOn: mediaType === 'video' ? false : existing.videoOn,
        })
        return next
      })
    }

    const handleUserLeft = (remoteUser: IAgoraRTCRemoteUser) => {
      const uid = String(remoteUser.uid)
      setRemoteUsers((prev) => {
        if (!prev.has(uid)) return prev
        const next = new Map(prev)
        next.delete(uid)
        return next
      })
      setPinnedUid((prev) => (prev === uid ? null : prev))
    }

    const handleVolumeIndicator = (volumes: Array<{ uid: string | number; level: number }>) => {
      const speaking = new Set<string>()
      for (const v of volumes) {
        if (v.level > 12) {
          speaking.add(v.uid === 0 ? localUid : String(v.uid))
        }
      }
      setActiveSpeakers(speaking)
    }

    const handleNetworkQuality = (stats: {
      uplinkNetworkQuality: number
      downlinkNetworkQuality: number
    }) => {
      const worst = Math.max(stats.uplinkNetworkQuality, stats.downlinkNetworkQuality)
      if (worst === 0 || worst <= 2) setNetworkQuality('good')
      else if (worst <= 4) setNetworkQuality('fair')
      else setNetworkQuality('poor')
    }

    const handleTokenExpiring = () => {
      void refreshToken()
    }

    const handleException = (event: { code: number; msg: string }) => {
      if (event.code === 401 || event.code === 109 || event.code === 110) {
        void refreshToken()
      }
    }

    client.on('user-published', handleUserPublished)
    client.on('user-unpublished', handleUserUnpublished)
    client.on('user-left', handleUserLeft)
    client.on('volume-indicator', handleVolumeIndicator)
    client.on('network-quality', handleNetworkQuality)
    client.on('token-privilege-will-expire', handleTokenExpiring)
    client.on('token-privilege-did-expire', handleTokenExpiring)
    client.on('exception', handleException)

    const initClient = async () => {
      try {
        setConnectionError(null)
        await client.join(appId, channelName, tokenRef.current, localUid)
        if (cancelled) {
          await client.leave()
          return
        }
        client.enableAudioVolumeIndicator()
        setJoinedChannel(true)

        const tracksToPublish: ILocalTrack[] = []
        const warnings: string[] = []

        // Create audio & video tracks independently so missing camera doesn't kill mic
        try {
          const audioTrack = await AgoraRTC.createMicrophoneAudioTrack()
          if (cancelled) {
            audioTrack.close()
            return
          }
          localAudioTrackRef.current = audioTrack
          setHasAudioTrack(true)
          await audioTrack.setEnabled(micOnRef.current)
          tracksToPublish.push(audioTrack)
        } catch {
          warnings.push('Không mở được Micro')
        }

        try {
          const videoTrack = await AgoraRTC.createCameraVideoTrack()
          if (cancelled) {
            videoTrack.close()
            return
          }
          localVideoTrackRef.current = videoTrack
          setHasVideoTrack(true)
          await videoTrack.setEnabled(cameraOnRef.current)
          tracksToPublish.push(videoTrack)
          if (cameraOnRef.current && localVideoElRef.current) {
            videoTrack.play(localVideoElRef.current)
          }
        } catch {
          warnings.push('Không mở được Camera')
        }

        if (warnings.length > 0 && !cancelled) {
          setConnectionError(`${warnings.join(' · ')} (kiểm tra quyền thiết bị hoặc HTTPS).`)
        }

        void refreshDevices()

        if (!cancelled && tracksToPublish.length > 0) {
          await client.publish(tracksToPublish)
        }
      } catch (err) {
        if (cancelled) return
        const msg = formatAgoraError(err, 'Không thể tham gia phòng học video.')
        console.error('Failed to join Agora channel:', err)
        setConnectionError(msg)
        onErrorRef.current?.(msg)
      }
    }

    void initClient()

    return () => {
      cancelled = true
      setJoinedChannel(false)
      setIsScreenSharing(false)
      setRemoteUsers(new Map())
      setActiveSpeakers(new Set())
      stopLocalMediaTracks()
      client.removeAllListeners()
      clientRef.current = null
      void client.leave().catch(() => undefined)
    }
  }, [sessionId, localUid, channelName, appId, isVideoCallReady, stopLocalMediaTracks, refreshDevices])

  // Sync micOn prop with Agora local audio track
  useEffect(() => {
    const track = localAudioTrackRef.current
    if (!track) return
    void track.setEnabled(micOn).catch(() => undefined)
  }, [micOn, joinedChannel, hasAudioTrack])

  // Sync cameraOn prop with Agora local video track & preview
  useEffect(() => {
    const track = localVideoTrackRef.current
    if (!track) return
    void track
      .setEnabled(cameraOn)
      .then(() => {
        if (cameraOn && !isScreenSharing && localVideoElRef.current) {
          track.play(localVideoElRef.current)
        }
      })
      .catch(() => undefined)
  }, [cameraOn, isScreenSharing, joinedChannel, hasVideoTrack, viewMode, galleryLayout, pinnedUid])

  // Re-attach screen share video when layout switches
  useEffect(() => {
    if (isScreenSharing && screenTrackRef.current && localVideoElRef.current) {
      screenTrackRef.current.play(localVideoElRef.current)
    }
  }, [isScreenSharing, viewMode, galleryLayout, pinnedUid])

  const stopScreenShare = useCallback(async () => {
    const client = clientRef.current
    const screenTrack = screenTrackRef.current
    if (!screenTrack) {
      setIsScreenSharing(false)
      onScreenShareChangeRef.current?.(false)
      return
    }
    screenTrackRef.current = null
    setIsScreenSharing(false)
    onScreenShareChangeRef.current?.(false)

    try {
      if (client) {
        await client.unpublish(screenTrack)
      }
    } catch (err) {
      console.error('Failed to unpublish screen share:', err)
    } finally {
      screenTrack.stop()
      screenTrack.close()
    }

    const camTrack = localVideoTrackRef.current
    if (client && camTrack) {
      try {
        await client.publish(camTrack)
        if (cameraOnRef.current && localVideoElRef.current) {
          camTrack.play(localVideoElRef.current)
        }
      } catch (err) {
        console.error('Failed to restore camera track:', err)
      }
    }
  }, [])

  const startScreenShare = useCallback(async () => {
    const client = clientRef.current
    if (!client || screenTrackRef.current) return
    if (typeof navigator === 'undefined' || !navigator.mediaDevices?.getDisplayMedia) {
      const msg =
        'Trình duyệt/tab hiện tại không hỗ trợ chia sẻ màn hình (getDisplayMedia). Hãy mở http://localhost:5173 bằng Chrome hoặc Edge ngoài.'
      setConnectionError(msg)
      onScreenShareChangeRef.current?.(false)
      onErrorRef.current?.(msg)
      return
    }
    try {
      setConnectionError(null)
      const screenTrack = await AgoraRTC.createScreenVideoTrack(
        { encoderConfig: '1080p_1' },
        'disable',
      )
      screenTrackRef.current = screenTrack

      if (localVideoTrackRef.current) {
        await client.unpublish(localVideoTrackRef.current)
      }
      await client.publish(screenTrack)
      if (localVideoElRef.current) {
        screenTrack.play(localVideoElRef.current)
      }
      setIsScreenSharing(true)
      setPinnedUid(localUid)
      onViewModeChangeRef.current?.('gallery')
      onScreenShareChangeRef.current?.(true)

      screenTrack.on('track-ended', () => {
        void stopScreenShare()
      })
    } catch (err) {
      onScreenShareChangeRef.current?.(false)
      const msg = formatAgoraError(err, 'Không thể chia sẻ màn hình.')
      setConnectionError(msg)
      onErrorRef.current?.(msg)
    }
  }, [stopScreenShare, localUid])

  // Sync external screenShareRequested prop from Classroom bottom dock
  useEffect(() => {
    if (!joinedChannel) return
    if (screenShareRequested && !isScreenSharingRef.current) {
      void startScreenShare()
    } else if (!screenShareRequested && isScreenSharingRef.current) {
      void stopScreenShare()
    }
  }, [screenShareRequested, joinedChannel, startScreenShare, stopScreenShare])

  const handleSwitchMic = async (deviceId: string) => {
    setSelectedMicId(deviceId)
    try {
      if (localAudioTrackRef.current) {
        await localAudioTrackRef.current.setDevice(deviceId)
      }
    } catch (err) {
      onErrorRef.current?.(err instanceof Error ? err.message : 'Không đổi được micro.')
    }
  }

  const handleSwitchCam = async (deviceId: string) => {
    setSelectedCamId(deviceId)
    try {
      if (localVideoTrackRef.current) {
        await localVideoTrackRef.current.setDevice(deviceId)
      }
    } catch (err) {
      onErrorRef.current?.(err instanceof Error ? err.message : 'Không đổi được camera.')
    }
  }

  if (!isVideoCallReady || !channelName || !token) {
    return null
  }

  const remoteList = Array.from(remoteUsers.values())
  const totalCount = remoteList.length + 1
  const isLocalSpeaking = activeSpeakers.has(localUid)
  const isLocalPinned = pinnedUid === localUid
  const isRemoteSharing = Boolean(remoteScreenSharerUid && remoteScreenSharerUid !== localUid)
  const effectiveSpotlightUid =
    pinnedUid ?? (isRemoteSharing ? remoteScreenSharerUid : null)
  const spotlightRemote =
    effectiveSpotlightUid && effectiveSpotlightUid !== localUid
      ? remoteUsers.get(effectiveSpotlightUid) ?? null
      : null
  const isSpeakerMode =
    viewMode === 'gallery' &&
    (galleryLayout === 'speaker' || Boolean(effectiveSpotlightUid) || isScreenSharing)
  const gridCols = totalCount <= 1 ? 1 : totalCount <= 2 ? 2 : totalCount <= 4 ? 2 : totalCount <= 9 ? 3 : 4

  const renderAnnotationOverlay = (targetUid?: string) => (
    <ScreenAnnotationOverlay
      strokes={screenAnnotations}
      canAnnotate={viewMode === 'gallery'}
      canRemoteControl={Boolean(isStaff && targetUid && targetUid !== localUid)}
      canUndo={canUndoAnnotation}
      canRedo={canRedoAnnotation}
      isReplaying={isReplayingAnnotation}
      defaultTool={isStaff ? 'pen' : 'cursor'}
      authorId={localUid}
      authorName={user.fullName}
      remoteLaser={remoteLaser}
      onAddStroke={onScreenAnnotationAdd}
      onUndo={onScreenAnnotationUndo}
      onRedo={onScreenAnnotationRedo}
      onReplay={onScreenAnnotationReplay}
      onClear={onScreenAnnotationClear}
      onLaserMove={onScreenLaserMove}
      onRemoteControl={
        targetUid ? (evt) => onRemoteControl?.(evt, targetUid) : undefined
      }
    />
  )

  const localTile = (isSpotlight = false) => (
    <div
      className={`video-tile local-video ${isLocalSpeaking ? 'is-speaking' : ''} ${isLocalPinned ? 'is-pinned' : ''} ${isSpotlight ? 'is-spotlight' : ''} ${isScreenSharing ? 'is-sharing-screen' : ''}`}
    >
      <div className="video-user-label">
        {isLocalPinned && <span className="video-pin-badge">📌</span>}
        <span>
          {user.fullName} (Bạn){isScreenSharing ? ' • Đang chia sẻ màn hình' : ''}
        </span>
      </div>
      <button
        type="button"
        className={`video-tile-pin-btn ${isLocalPinned ? 'is-active' : ''}`}
        onClick={() => setPinnedUid((prev) => (prev === localUid ? null : localUid))}
        title={isLocalPinned ? 'Bỏ ghim' : 'Ghim màn hình của bạn'}
        aria-label={isLocalPinned ? 'Bỏ ghim' : 'Ghim'}
      >
        <Icon name="push_pin" size={12} />
      </button>
      <div className="video-container">
        <div
          ref={localVideoElRef}
          className={`agora-video-surface ${!cameraOn && !isScreenSharing ? 'is-hidden' : ''}`}
        />
        {!cameraOn && !isScreenSharing && (
          <div className="video-tile-off">
            <span className="video-tile-avatar">{initialsOf(user.fullName)}</span>
            <span>{hasVideoTrack ? 'Camera đang tắt' : 'Chưa có camera'}</span>
          </div>
        )}
        {isScreenSharing && renderAnnotationOverlay()}
      </div>
      <div className="video-tile-badges">
        <span
          className={`video-status-dot ${micOn && hasAudioTrack ? 'is-on' : 'is-muted'}`}
          title={micOn ? 'Mic đang bật' : 'Mic đang tắt'}
        >
          <Icon name={micOn && hasAudioTrack ? 'mic' : 'mic_off'} size={13} />
        </span>
      </div>
      <div className="video-controls">
        <button
          type="button"
          className={`control-button ${micOn ? '' : 'is-muted'}`}
          onClick={() => onMicChange?.(!micOn)}
          aria-label={micOn ? 'Tắt micro' : 'Bật micro'}
          title={micOn ? 'Tắt micro' : 'Bật micro'}
        >
          <Icon name={micOn ? 'mic' : 'mic_off'} size={15} />
        </button>
        <button
          type="button"
          className={`control-button ${cameraOn ? '' : 'is-muted'}`}
          onClick={() => onCameraChange?.(!cameraOn)}
          aria-label={cameraOn ? 'Tắt camera' : 'Bật camera'}
          title={cameraOn ? 'Tắt camera' : 'Bật camera'}
        >
          <Icon name={cameraOn ? 'videocam' : 'videocam_off'} size={15} />
        </button>
        <button
          type="button"
          className={`control-button ${isScreenSharing ? 'is-active' : ''}`}
          onClick={() => void (isScreenSharing ? stopScreenShare() : startScreenShare())}
          aria-label={isScreenSharing ? 'Dừng chia sẻ màn hình' : 'Chia sẻ màn hình'}
          title={isScreenSharing ? 'Dừng chia sẻ màn hình' : 'Chia sẻ màn hình'}
        >
          <Icon name={isScreenSharing ? 'stop_screen_share' : 'present_to_all'} size={15} />
        </button>
        <button
          type="button"
          className={`control-button ${devicesOpen ? 'is-active' : ''}`}
          onClick={() => {
            void refreshDevices()
            setDevicesOpen((prev) => !prev)
          }}
          aria-label="Chọn thiết bị mic/camera"
          title="Cài đặt Micro / Camera"
        >
          <Icon name="settings" size={14} />
        </button>
      </div>
    </div>
  )

  return (
    <div className={`video-conference-container ${viewMode === 'gallery' ? 'is-gallery' : 'is-dock'}`}>
      <div className="video-header-bar">
        <span className={`video-net-dot is-${networkQuality}`} title={`Mạng: ${networkQuality}`} />
        <span className="video-header-title">
          EduZoom · {totalCount} người
          {joinedChannel ? '' : ' (đang nối...)'}
        </span>
        <div className="video-header-actions">
          {onOpenDesktopPen && (
            <button
              type="button"
              className="video-mode-btn"
              onClick={onOpenDesktopPen}
              title={
                isStaff
                  ? 'Mở thanh bút vẽ nổi ppInk trên toàn màn hình Desktop'
                  : 'Mở EduZoom Desktop Helper để thấy nét giáo viên chữa trên màn hình & cấp quyền điều khiển'
              }
            >
              <span>{isStaff ? '🖊️ Bút Desktop' : '🖥️ Tool Desktop'}</span>
            </button>
          )}
          {onCloseDesktopPen && (
            <button
              type="button"
              className="video-mode-btn"
              onClick={onCloseDesktopPen}
              title="Đóng thanh công cụ Desktop (Ctrl+Shift+X)"
            >
              <span>✕ Tắt</span>
            </button>
          )}
          <a
            href="/EduZoomHelper.exe"
            download="EduZoomHelper.exe"
            className="video-mode-btn"
            style={{ textDecoration: 'none' }}
            title="Tải EduZoomHelper.exe (dành cho máy Windows khác chưa cài Python — tải về mở 1 lần là dùng được ngay)"
          >
            <span>⬇️ Tải .exe</span>
          </a>
          {viewMode === 'gallery' && (
            <button
              type="button"
              className="video-mode-btn"
              onClick={() => setGalleryLayout((prev) => (prev === 'grid' ? 'speaker' : 'grid'))}
              title="Đổi giữa chế độ Lưới (Gallery) và Diễn giả (Speaker)"
            >
              <Icon name={galleryLayout === 'grid' ? 'featured_video' : 'grid_view'} size={14} />
              <span>{galleryLayout === 'grid' ? 'Diễn giả' : 'Lưới'}</span>
            </button>
          )}
          {onViewModeChange && (
            <button
              type="button"
              className="video-mode-btn"
              onClick={() => onViewModeChange(viewMode === 'gallery' ? 'dock' : 'gallery')}
              title={viewMode === 'gallery' ? 'Thu nhỏ để xem bảng đen' : 'Mở toàn màn hình kiểu Zoom'}
            >
              <Icon name={viewMode === 'gallery' ? 'picture_in_picture_alt' : 'open_in_full'} size={14} />
            </button>
          )}
        </div>
      </div>

      {connectionError && (
        <div className="video-connection-banner" role="status">
          <Icon name="warning" size={14} />
          <span>{connectionError}</span>
        </div>
      )}

      {devicesOpen && (
        <div className="video-device-popover" role="dialog" aria-label="Chọn thiết bị âm thanh và hình ảnh">
          <div className="video-device-head">
            <strong>Thiết bị EduZoom</strong>
            <button type="button" onClick={() => setDevicesOpen(false)} aria-label="Đóng">
              ✕
            </button>
          </div>
          <label className="video-device-field">
            <span>Micro</span>
            <select
              value={selectedMicId}
              onChange={(e) => void handleSwitchMic(e.target.value)}
            >
              {mics.length === 0 ? (
                <option value="">Mặc định hệ thống</option>
              ) : (
                mics.map((d, i) => (
                  <option key={d.deviceId || i} value={d.deviceId}>
                    {d.label || `Micro ${i + 1}`}
                  </option>
                ))
              )}
            </select>
          </label>
          <label className="video-device-field">
            <span>Camera</span>
            <select
              value={selectedCamId}
              onChange={(e) => void handleSwitchCam(e.target.value)}
            >
              {cameras.length === 0 ? (
                <option value="">Mặc định hệ thống</option>
              ) : (
                cameras.map((d, i) => (
                  <option key={d.deviceId || i} value={d.deviceId}>
                    {d.label || `Camera ${i + 1}`}
                  </option>
                ))
              )}
            </select>
          </label>
        </div>
      )}

      {isSpeakerMode ? (
        <div className="video-speaker-layout">
          <div className="video-speaker-main">
            {spotlightRemote ? (
              <RemoteVideoTile
                participant={spotlightRemote}
                displayName={
                  participantNameById.get(spotlightRemote.uid) ?? `Thành viên #${spotlightRemote.uid}`
                }
                isSpeaking={activeSpeakers.has(spotlightRemote.uid)}
                isPinned
                isSpotlight
                isSharingScreen={spotlightRemote.uid === remoteScreenSharerUid}
                annotationOverlay={
                  spotlightRemote.uid === remoteScreenSharerUid
                    ? renderAnnotationOverlay(spotlightRemote.uid)
                    : undefined
                }
                onTogglePin={() => setPinnedUid(null)}
              />
            ) : isLocalPinned || remoteList.length === 0 ? (
              localTile(true)
            ) : (
              <RemoteVideoTile
                participant={remoteList[0]}
                displayName={
                  participantNameById.get(remoteList[0].uid) ?? `Thành viên #${remoteList[0].uid}`
                }
                isSpeaking={activeSpeakers.has(remoteList[0].uid)}
                isPinned={false}
                isSpotlight
                onTogglePin={() => setPinnedUid(remoteList[0].uid)}
              />
            )}
          </div>
          <div className="video-speaker-strip">
            {!isLocalPinned && remoteList.length > 0 && localTile(false)}
            {remoteList
              .filter((p) => {
                if (spotlightRemote) return p.uid !== spotlightRemote.uid
                if (isLocalPinned) return true
                return p.uid !== remoteList[0]?.uid
              })
              .map((participant) => (
                <RemoteVideoTile
                  key={participant.uid}
                  participant={participant}
                  displayName={
                    participantNameById.get(participant.uid) ?? `Thành viên #${participant.uid}`
                  }
                  isSpeaking={activeSpeakers.has(participant.uid)}
                  isPinned={pinnedUid === participant.uid}
                  onTogglePin={() =>
                    setPinnedUid((prev) => (prev === participant.uid ? null : participant.uid))
                  }
                />
              ))}
          </div>
        </div>
      ) : (
        <div
          className="video-grid"
          style={
            viewMode === 'gallery'
              ? { gridTemplateColumns: `repeat(${gridCols}, minmax(0, 1fr))` }
              : undefined
          }
        >
          {localTile(false)}
          {remoteList.map((participant) => (
            <RemoteVideoTile
              key={participant.uid}
              participant={participant}
              displayName={
                participantNameById.get(participant.uid) ?? `Thành viên #${participant.uid}`
              }
              isSpeaking={activeSpeakers.has(participant.uid)}
              isPinned={pinnedUid === participant.uid}
              onTogglePin={() =>
                setPinnedUid((prev) => (prev === participant.uid ? null : participant.uid))
              }
            />
          ))}
        </div>
      )}
    </div>
  )
}

export default VideoConference
