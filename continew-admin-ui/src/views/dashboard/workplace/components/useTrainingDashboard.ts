import { type DashboardUpdate, fetchTrainingDashboard } from '@/apis/training/dashboard'
import { getAccessToken, getSessionId, onAccessTokenChange } from '@/features/auth-session/access-token'

const PROTOCOL = 'training-dashboard'
const FIRST_UPDATE_TIMEOUT = 8000
// The server repeats the current snapshot every ten 3-second ticks.
const LIVE_UPDATE_TIMEOUT = 45000

export function useTrainingDashboard() {
  const update = shallowRef<DashboardUpdate>()
  const transport = ref<'connecting' | 'live' | 'fallback'>('connecting')
  const failed = ref(false)
  const loading = ref(false)
  let socket: WebSocket | undefined
  let retry: ReturnType<typeof setTimeout> | undefined
  let deadline: ReturnType<typeof setTimeout> | undefined
  let polling: ReturnType<typeof setInterval> | undefined
  let pending: AbortController | undefined
  let token: string | null = null
  let stopWatching: () => void
  let retryDelay = 3000
  let frames = 0

  function receive(next: DashboardUpdate) {
    update.value = next
    failed.value = false
  }

  async function refresh() {
    if (!token || pending || document.hidden) return
    const request = new AbortController()
    const before = frames
    pending = request
    loading.value = true
    try {
      const { data } = await fetchTrainingDashboard(request.signal)
      if (pending === request && frames === before) receive(data)
    } catch {
      if (pending === request && frames === before) failed.value = true
    } finally {
      if (pending === request) {
        pending = undefined
        loading.value = false
      }
    }
  }

  function closeSocket() {
    clearTimeout(deadline)
    const previous = socket
    socket = undefined
    previous?.close()
  }

  function disconnect() {
    clearTimeout(retry)
    closeSocket()
    stopPolling()
    pending?.abort()
    pending = undefined
    loading.value = false
  }

  function stopPolling() {
    clearInterval(polling)
    polling = undefined
  }

  function fallback() {
    closeSocket()
    if (!token || document.hidden) return
    if (polling === undefined) {
      transport.value = 'fallback'
      refresh()
      polling = setInterval(refresh, 5000)
    }
    clearTimeout(retry)
    retry = setTimeout(connect, retryDelay)
    retryDelay = Math.min(15000, retryDelay * 2)
  }

  function connect() {
    if (!token || document.hidden || socket) return
    try {
      const endpoint = new URL('/websocket/training-dashboard', import.meta.env.VITE_API_WS_URL || window.location.origin)
      const connection = new WebSocket(endpoint, [PROTOCOL, token])
      socket = connection
      deadline = setTimeout(fallback, FIRST_UPDATE_TIMEOUT)
      connection.onmessage = ({ data }) => {
        if (socket !== connection) return
        try {
          const next = JSON.parse(data) as DashboardUpdate
          if (!next.snapshot || !Number.isFinite(next.observedAt)) {
            fallback()
            return
          }
          clearTimeout(deadline)
          deadline = setTimeout(fallback, LIVE_UPDATE_TIMEOUT)
          stopPolling()
          frames++
          receive(next)
          retryDelay = 3000
          transport.value = 'live'
        } catch {
          fallback()
        }
      }
      connection.onclose = () => {
        if (socket !== connection) return
        fallback()
      }
    } catch {
      fallback()
    }
  }

  function syncVisibility() {
    disconnect()
    if (document.hidden || !token) return
    transport.value = 'connecting'
    refresh()
    connect()
  }

  function changeToken(next: string | null) {
    if (next === token) return
    if (!next || getSessionId(next) !== getSessionId(token)) {
      update.value = undefined
      failed.value = false
    }
    token = next
    retryDelay = 3000
    syncVisibility()
  }

  onMounted(() => {
    stopWatching = onAccessTokenChange(changeToken)
    document.addEventListener('visibilitychange', syncVisibility)
    changeToken(getAccessToken())
  })
  onBeforeUnmount(() => {
    stopWatching?.()
    document.removeEventListener('visibilitychange', syncVisibility)
    disconnect()
  })

  return { update, transport, failed, loading, refresh }
}
