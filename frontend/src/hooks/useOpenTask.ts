import { useEffect, useState } from 'react'
import { ApiError, api, type Task } from '../lib/api'

/** the task in the side panel, kept as the server has it also when it left the view */
export function useOpenTask(tasks: Task[] | undefined) {
  const [open, setOpen] = useState<Task | null>(null)

  useEffect(() => {
    if (!open || !tasks) return
    const { id } = open
    const updated = tasks.find((task) => task.id === id)
    if (updated) return setOpen(updated)
    let stale = false
    const put = (task: Task | null) => {
      if (!stale) setOpen((now) => (now?.id === id ? task : now))
    }
    api.get<{ task: Task }>(`/tasks/${id}`)
      .then((d) => put(d.task))
      .catch((e) => e instanceof ApiError && e.status === 404 && put(null))
    return () => {
      stale = true
    }
  }, [tasks])

  return [open, setOpen] as const
}
