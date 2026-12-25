import { useEffect, useRef, useCallback } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { refreshQueue } from '../lib/refreshQueue'
export function useWebSocket(enabled: boolean) {
  const queryClient = useQueryClient()
  const wsRef = useRef<WebSocket | null>(null)
  const reconnectAttempts = useRef(0)
  const reconnectTimer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const pingTimer = useRef<ReturnType<typeof setInterval> | null>(null)
  const shouldConnect = useRef(enabled)
  const connectedBefore = useRef(false)
  const refresh = useRef(refreshQueue((key) => queryClient.invalidateQueries({ queryKey: [key] })))
  const connect = useCallback(() => {
    if (!shouldConnect.current) return
    if (wsRef.current?.readyState === WebSocket.OPEN) return

    const proto = window.location.protocol === 'https:' ? 'wss' : 'ws'
    const ws = new WebSocket(`${proto}://${window.location.host}/ws`)
    wsRef.current = ws

    ws.onopen = () => {
      reconnectAttempts.current = 0
      // catch up on what happened while the socket was away
      if (connectedBefore.current) queryClient.invalidateQueries()
      connectedBefore.current = true
      let answered = true
      ws.addEventListener('message', () => (answered = true))
      pingTimer.current = setInterval(() => {
        // a lost network can leave the socket open and silent
        if (!answered) return lost()
        answered = false
        ws.send(JSON.stringify({ type: 'ping' }))
      }, 25000)
    }

    ws.onmessage = (event) => {
      try {
        const msg = JSON.parse(event.data)
        switch (msg.type) {
          case 'task.created':
          case 'task.updated':
          case 'task.deleted':
          case 'list.updated':
          case 'list.deleted':
            refresh.current('tasks', 'lists')
            break
          case 'scratchpad.created':
          case 'scratchpad.updated':
          case 'scratchpad.deleted':
            refresh.current('scratchpads')
            break
          case 'notification.new':
            refresh.current('notifications')
            break
        }
      } catch {}
    }

    const lost = () => {
      ws.onclose = null
      ws.close()
      if (pingTimer.current) clearInterval(pingTimer.current)
      if (!shouldConnect.current) return

      const delay = Math.min(1000 * Math.pow(2, reconnectAttempts.current), 30000)
      reconnectAttempts.current++
      reconnectTimer.current = setTimeout(connect, delay)
    }
    ws.onclose = lost

    ws.onerror = () => {
      ws.close()
    }
  }, [queryClient])

  // no waiting for the next try once the network is back
  useEffect(() => {
    const onOnline = () => {
      if (!shouldConnect.current) return
      const old = wsRef.current
      if (old) {
        old.onclose = null
        old.close()
      }
      if (reconnectTimer.current) clearTimeout(reconnectTimer.current)
      if (pingTimer.current) clearInterval(pingTimer.current)
      reconnectAttempts.current = 0
      wsRef.current = null
      connect()
    }
    window.addEventListener('online', onOnline)
    return () => window.removeEventListener('online', onOnline)
  }, [connect])

  useEffect(() => {
    shouldConnect.current = enabled
    if (enabled) {
      connect()
    }
    return () => {
      shouldConnect.current = false
      if (reconnectTimer.current) clearTimeout(reconnectTimer.current)
      if (pingTimer.current) clearInterval(pingTimer.current)
      wsRef.current?.close()
    }
  }, [enabled, connect])
}