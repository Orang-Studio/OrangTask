import { useState, useRef } from 'react'
import { motion, useAnimation, useDragControls } from 'framer-motion'
import { Check, Trash2, CheckCircle2, GitBranch, GripVertical, Bell, Repeat } from 'lucide-react'
import { useTaskAccess } from '../hooks/useTaskAccess'
import { Task } from '../lib/api'
import { Avatar } from './Avatar'
import { PriorityDot } from './PriorityDot'
import { formatDueDate, isOverdue } from '../lib/date'
import { useIsInbox } from '../hooks/useLists'
import { useHaptics } from '../hooks/useHaptics'
import { useIsMobile } from '../hooks/useMediaQuery'
import { startsTaskSwipe, taskSwipeAction } from '../lib/swipeThreshold'
import { useUndoableTaskActions } from './UndoableTaskDelete'
import { t, type MessageKey } from '../lib/i18n'

interface Props {
  task: Task
  onToggleComplete: (task: Task) => void
  onDelete: (task: Task) => void
  onOpen: (task: Task) => void
  selected?: boolean
  dragging?: boolean
  reorderable?: boolean
  dragHandleProps?: Record<string, unknown>
}

export function TaskItem({ task, onToggleComplete, onDelete, onOpen, selected, dragging = false, reorderable = false, dragHandleProps }: Props) {
  const canEdit = useTaskAccess(task.list_id)
  const isInbox = useIsInbox()
  const haptics = useHaptics()
  const isMobile = useIsMobile()
  const controls = useAnimation()
  const [completing, setCompleting] = useState(false)
  const done = task.status === 'done'
  const overdue = !done && isOverdue(task.due_date)
  const rowRef = useRef<HTMLDivElement>(null)
  const { complete: completeWithUndo } = useUndoableTaskActions()
  const swipeable = isMobile && canEdit
  const dragControls = useDragControls()
  const pressRef = useRef<{ x: number; y: number } | null>(null)
  const [side, setSide] = useState<'complete' | 'delete'>('complete')
  const [armed, setArmed] = useState(false)
  const armedRef = useRef(false)

  const handleComplete = () => {
    if (!canEdit) return
    if (!done) {
      haptics.success()
      setCompleting(true)

      setTimeout(() => {
        onToggleComplete(task)
        setCompleting(false)
      }, 300)
    } else {
      haptics.tap()
      onToggleComplete(task)
    }
  }

  const swipeAction = (offsetX: number) =>
    taskSwipeAction(offsetX, rowRef.current?.getBoundingClientRect().width ?? 0, done)

  const handlePointerDown = (e: React.PointerEvent) => {
    pressRef.current = swipeable && e.isPrimary ? { x: e.clientX, y: e.clientY } : null
  }

  // the first few pixels decide for the whole touch
  const handlePointerMove = (e: React.PointerEvent) => {
    const press = pressRef.current
    if (!press || !e.buttons) return
    const dx = e.clientX - press.x
    const dy = e.clientY - press.y
    if (Math.hypot(dx, dy) < 8) return
    pressRef.current = null
    if (!dragging && startsTaskSwipe(dx, dy)) dragControls.start(e)
  }

  const handleSwipe = (_e: unknown, info: { offset: { x: number } }) => {
    const willAct = swipeAction(info.offset.x) !== null
    if (willAct && !armedRef.current) haptics.swipe()
    armedRef.current = willAct
    setArmed(willAct)
    setSide(info.offset.x < 0 ? 'delete' : 'complete')
  }

  const handleSwipeEnd = (e: Event, info: { offset: { x: number } }) => {
    armedRef.current = false
    const action = e.type === 'pointercancel' ? null : swipeAction(info.offset.x)
    if (action === 'delete') {
      controls.start({ x: -500, opacity: 0, transition: { duration: 0.2 } }).then(() => onDelete(task))
      return
    }
    controls.start({ x: 0 })
    if (action === 'complete') {
      haptics.success()
      completeWithUndo(task)
    }
  }

  return (
    <div className="relative overflow-hidden">

      {swipeable && (
        <div
          className={`absolute inset-0 flex items-center px-5 transition-colors ${side === 'delete' ? 'justify-end' : ''} ${
            !armed ? 'bg-gray-200 text-gray-500 dark:bg-ink-700 dark:text-gray-400'
              : side === 'delete' ? 'bg-red-600 text-white' : 'bg-orange-500 text-white'
          }`}
        >
          {side === 'delete' ? <Trash2 size={20} /> : <CheckCircle2 size={20} />}
        </div>
      )}

      <motion.div
        ref={rowRef}
        drag={swipeable && !dragging ? 'x' : false}
        dragListener={false}
        dragControls={dragControls}
        dragMomentum={false}
        dragConstraints={{ left: 0, right: 0 }}
        dragElastic={{ left: 1, right: done ? 0 : 1 }}
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onDrag={handleSwipe}
        onDragEnd={handleSwipeEnd}
        animate={controls}
        className={`relative flex items-center gap-3 ${swipeable ? 'touch-pan-y select-none' : ''} ${reorderable ? 'pl-1.5 pr-4' : 'px-4'} py-3 border-b border-gray-200 dark:border-ink-700 bg-white dark:bg-ink-800 cursor-pointer transition-colors
          ${selected ? 'bg-orange-50 dark:bg-ink-750' : 'hover:bg-gray-50 dark:hover:bg-ink-750'}
          ${completing ? 'animate-fade-out' : ''}`}
        onClick={() => onOpen(task)}
      >

        {reorderable && (
          <button
            type="button"
            {...dragHandleProps}
            onClick={(e) => e.stopPropagation()}
            aria-label={t('taskItem.reorder' as MessageKey)}
            className={`flex-shrink-0 flex items-center justify-center w-6 h-8 -mr-1 text-gray-400 dark:text-gray-500 hover:text-gray-600 dark:hover:text-ink-300 touch-none transition-opacity ${
              dragging ? 'opacity-100 cursor-grabbing' : 'opacity-35 group-hover:opacity-100 cursor-grab'
            }`}
          >
            <GripVertical size={15} />
          </button>
        )}

        <button
          disabled={!canEdit}
          onClick={(e) => {
            e.stopPropagation()
            handleComplete()
          }}
          aria-label={done ? t('taskItem.markIncomplete' as MessageKey) : t('taskItem.markComplete' as MessageKey)}
          className={`flex-shrink-0 w-6 h-6 rounded-full border-2 flex items-center justify-center transition-all disabled:opacity-40 disabled:cursor-not-allowed
            ${done ? 'bg-orange-500 border-orange-500 animate-scale-check' : 'border-gray-400 dark:border-ink-400 hover:border-orange-500'}`}
          style={{ minWidth: 24, minHeight: 24, borderColor: (!done && task.color) || undefined }}
        >
          {done && <Check size={14} className="text-white" strokeWidth={3} />}
        </button>

        <div className="flex-1 min-w-0">
          <div className="flex items-center gap-2">
            <PriorityDot priority={task.priority} />
            <span
              className={`text-[15px] leading-tight truncate transition-all ${
                done ? 'line-through text-gray-400 dark:text-gray-400' : ''
              }`}
            >
              {task.title}
            </span>
          </div>

          {(task.due_date || task.remind_at || (task.tag_names && task.tag_names.length > 0) || (task.subtask_count ?? 0) > 0 || task.assigned_to) && (
            <div className="flex items-center gap-2 mt-1 flex-wrap">
              {task.due_date && (
                <span
                  className={`text-xs px-1.5 py-0.5 rounded ${
                    overdue
                      ? 'bg-red-100 text-red-700 dark:bg-red-950 dark:text-red-400'
                      : 'bg-gray-100 text-gray-600 dark:bg-ink-700 dark:text-gray-400'
                  }`}
                >
                  {formatDueDate(task.due_date)}
                </span>
              )}
              {task.remind_at && !done && (
                <Bell size={12} className="text-gray-400" aria-label={formatDueDate(task.remind_at)} />
              )}
              {task.recurrence_rule && <Repeat size={12} className="text-gray-400" aria-hidden />}
              {(task.subtask_count ?? 0) > 0 && (
                <span className="text-xs text-gray-500 dark:text-gray-400 flex items-center gap-0.5">
                  <GitBranch size={11} />
                  {task.subtask_count}
                </span>
              )}
              {task.tag_names?.map((tag) => (
                <span
                  key={tag}
                  className="text-xs px-1.5 py-0.5 rounded bg-orange-100 text-orange-700 dark:bg-orange-950 dark:text-orange-400"
                >
                  {tag}
                </span>
              ))}
              {task.assigned_to && (
                <span className="flex items-center gap-1 text-xs text-gray-500 dark:text-gray-400">
                  <Avatar name={task.assignee_name} url={task.assignee_avatar} size={16} />
                  {task.assignee_name}
                  {(task.assignee_ids?.length ?? 0) > 1 && ` +${task.assignee_ids!.length - 1}`}
                </span>
              )}
              {task.list_name && (
                <span className="text-xs text-gray-400 dark:text-gray-500 truncate">
                  {isInbox(task.list_id) ? t('lists.inbox' as MessageKey) : task.list_name}
                </span>
              )}
            </div>
          )}
        </div>

        {!isMobile && canEdit && (
          <button
            onClick={(e) => {
              e.stopPropagation()
              haptics.tap()
              onDelete(task)
            }}
            aria-label={t('common.deleteTask' as MessageKey)}
            className="flex-shrink-0 p-1.5 text-gray-400 hover:text-red-500 opacity-0 group-hover:opacity-100 transition-opacity"
          >
            <Trash2 size={16} />
          </button>
        )}
      </motion.div>
    </div>
  )
}