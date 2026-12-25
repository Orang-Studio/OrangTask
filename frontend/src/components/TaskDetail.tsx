import { useState, useEffect, useRef } from 'react'
import { motion, AnimatePresence } from 'framer-motion'
import { X, Ban, Bell, Calendar, Flag, Palette, Repeat, Tag as TagIcon, Trash2, Plus, Check, UserCircle2, ChevronDown, ExternalLink, Users } from 'lucide-react'
import { Task } from '../lib/api'
import { useTaskAccess } from '../hooks/useTaskAccess'
import { Avatar } from './Avatar'
import { RecurrenceField } from './RecurrencePicker'
import { PRIORITY_LABELS, PRIORITY_COLORS } from './PriorityDot'
import { LIST_COLORS } from '../lib/listIcons'
import { askRepeatScope } from '../stores/repeatScope'
import { toDateTimeLocal } from '../lib/date'
import { safeHttpUrl } from '../lib/safeUrl'
import { useIsMobile } from '../hooks/useMediaQuery'
import { useHaptics } from '../hooks/useHaptics'
import {
  useTags,
  useCreateTag,
  useAddTagToTask,
  useRemoveTagFromTask,
  useListMembers,
} from '../hooks/useLists'
import { useTasks, useCreateTask, useCompleteTask, useDeleteTask, useUpdateTask, useReorderTasks, type TaskPatch } from '../hooks/useTasks'
import { SortableList, SortableItem } from './Sortable'
import { t, type MessageKey } from '../lib/i18n'

interface Props {
  task: Task | null
  onClose: () => void
  onUpdate: (patch: TaskPatch) => void
  onDelete: (task: Task) => void
}

// saved on blur, a half typed date must not ring
function DateField({ icon: Icon, label, clearLabel, value, onChange }: {
  icon: typeof Bell
  label: string
  clearLabel?: string
  value?: string | null
  onChange: (iso: string | null, undo: () => void) => void
}) {
  const [draft, setDraft] = useState(toDateTimeLocal(value))
  useEffect(() => setDraft(toDateTimeLocal(value)), [value])

  const commit = () => {
    if (draft === toDateTimeLocal(value)) return
    const date = draft ? new Date(draft) : null
    onChange(date && !isNaN(date.getTime()) ? date.toISOString() : null, () => setDraft(toDateTimeLocal(value)))
  }

  return (
    <div className="flex items-center gap-3">
      <Icon size={18} className="text-gray-400 flex-shrink-0" />
      <input
        type="datetime-local"
        aria-label={label}
        title={label}
        value={draft}
        onChange={(e) => setDraft(e.target.value)}
        onBlur={commit}
        onKeyDown={(e) => e.key === 'Enter' && e.currentTarget.blur()}
        className="input-field flex-1"
      />
      {value && clearLabel && (
        <button
          type="button"
          onClick={() => onChange(null, () => {})}
          aria-label={clearLabel}
          className="p-1.5 text-gray-400 hover:text-red-500"
        >
          <X size={16} />
        </button>
      )}
    </div>
  )
}

// follows changes from other devices, only text being typed stays
function useDraft(id: string | undefined, value: string) {
  const [draft, setDraft] = useState(value)
  const seen = useRef({ id, value })
  useEffect(() => {
    const before = seen.current
    seen.current = { id, value }
    setDraft((now) => (before.id !== id || now === before.value ? value : now))
  }, [id, value])
  return [draft, setDraft] as const
}

const PRIORITIES = ['none', 'low', 'medium', 'high'] as const

function SubtaskRow({
  subtask, onToggle, onRename, onDelete,
}: {
  subtask: Task
  onToggle: () => void
  onRename: (title: string) => void
  onDelete: () => void
}) {
  const [draft, setDraft] = useDraft(subtask.id, subtask.title)

  const commit = () => {
    const next = draft.trim()
    if (!next) {
      setDraft(subtask.title)
      return
    }
    if (next !== subtask.title) onRename(next)
  }

  return (
    <div className="flex items-center gap-2 py-1">
      <button
        onClick={onToggle}
        aria-label={t((subtask.status === 'done' ? 'taskItem.markIncomplete' : 'taskItem.markComplete') as MessageKey)}
        className={`w-5 h-5 rounded-full border-2 flex items-center justify-center flex-shrink-0 ${
          subtask.status === 'done' ? 'bg-orange-500 border-orange-500' : 'border-gray-400 dark:border-ink-400'
        }`}
      >
        {subtask.status === 'done' && <Check size={11} className="text-white" strokeWidth={3} />}
      </button>
      <input
        value={draft}
        onChange={(e) => setDraft(e.target.value)}
        onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === 'Enter') (e.target as HTMLInputElement).blur()
          if (e.key === 'Escape') {
            setDraft(subtask.title)
            ;(e.target as HTMLInputElement).blur()
          }
        }}
        aria-label={t('taskDetail.subtaskTitleLabel' as MessageKey)}
        className={`text-sm flex-1 min-w-0 bg-transparent outline-none focus:border-b focus:border-orange-500 ${
          subtask.status === 'done' ? 'line-through text-gray-400' : ''
        }`}
      />
      <button onClick={onDelete} aria-label={t('common.deleteTask' as MessageKey)} className="text-gray-400 hover:text-red-500">
        <Trash2 size={14} />
      </button>
    </div>
  )
}

export function TaskDetail({ task, onClose, onUpdate, onDelete }: Props) {
  const canEdit = useTaskAccess(task?.list_id)
  const isMobile = useIsMobile()
  const haptics = useHaptics()
  const { data: allTags } = useTags(task?.list_id)
  const createTag = useCreateTag()
  const addTag = useAddTagToTask()
  const removeTag = useRemoveTagFromTask()
  const createSubtask = useCreateTask()
  const updateTask = useUpdateTask()
  const completeTask = useCompleteTask()
  const deleteTask = useDeleteTask()
  const reorderTasks = useReorderTasks()
  const { data: subtasks } = useTasks({ listId: task?.list_id, parentId: task?.id })
  const { data: members } = useListMembers(task?.list_id)
  const [title, setTitle] = useDraft(task?.id, task?.title ?? '')
  const [notes, setNotes] = useDraft(task?.id, task?.notes ?? '')
  const noteLink = safeHttpUrl(notes.match(/https?:\/\/\S+/)?.[0])
  const [newSubtask, setNewSubtask] = useState('')
  const [showTagPicker, setShowTagPicker] = useState(false)
  const [showAssignPicker, setShowAssignPicker] = useState(false)
  const [newTagName, setNewTagName] = useState('')
  const MIN_W = 320
  const maxW = () => Math.min(900, Math.round(window.innerWidth * 0.7))
  const [width, setWidth] = useState(() => {
    try {
      const saved = parseInt(localStorage.getItem('task-panel-width') || '', 10)
      if (!isNaN(saved)) return saved
    } catch {}
    return 384
  })
  const widthRef = useRef(width)

  const startResize = (e: React.MouseEvent) => {
    e.preventDefault()
    const startX = e.clientX
    const startW = widthRef.current
    const onMove = (ev: MouseEvent) => {
      const next = Math.max(MIN_W, Math.min(startW + (startX - ev.clientX), maxW()))
      widthRef.current = next
      setWidth(next)
    }
    const onUp = () => {
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
      document.body.style.userSelect = ''
      document.body.style.cursor = ''
      try { localStorage.setItem('task-panel-width', String(widthRef.current)) } catch {}
    }
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    document.body.style.userSelect = 'none'
    document.body.style.cursor = 'ew-resize'
  }

  useEffect(() => {
    if (task) {
      setShowTagPicker(false)
      setShowAssignPicker(false)
      setNewSubtask('')
      setNewTagName('')
    }
  }, [task?.id])

  if (!task) return null

  // a repeating task asks which dates to change, cancel puts the old value back
  const save = async (patch: Partial<Task>, undo?: () => void) => {
    if (!task.recurrence_rule || task.status === 'done') return onUpdate({ id: task.id, ...patch })
    const scope = await askRepeatScope()
    if (scope) onUpdate({ id: task.id, scope, ...patch })
    else undo?.()
  }

  const saveTitle = () => {
    if (canEdit && title.trim() && title !== task.title) {
      save({ title: title.trim() }, () => setTitle(task.title))
    }
  }
  const saveNotes = () => {
    if (canEdit && notes !== (task.notes || '')) {
      save({ notes }, () => setNotes(task.notes || ''))
    }
  }

  const taskTagIds = task.tag_ids || []
  const taskTagNames = task.tag_names || []
  const attachedTags = taskTagIds.map((id, i) => ({
    id,
    name: taskTagNames[i] || allTags?.find((tg) => tg.id === id)?.name || id,
    color: allTags?.find((tg) => tg.id === id)?.color ?? null,
  }))

  const content = (
    <div className="flex flex-col h-full">
      {}
      <div className="flex items-center justify-between px-4 py-3 border-b border-gray-200 dark:border-ink-700">
        <button
          disabled={!canEdit}
          onClick={() => {
            haptics.tap()
            completeTask.mutate({ id: task.id, complete: task.status !== 'done' })
          }}
          className={`flex items-center gap-2 text-sm font-bold uppercase tracking-wide px-3 h-9 transition-colors disabled:opacity-40
            ${task.status === 'done' ? 'bg-orange-500 text-white' : 'border border-gray-300 dark:border-ink-500'}`}
        >
          <Check size={15} strokeWidth={3} />
          {task.status === 'done' ? t('taskDetail.completed' as MessageKey) : t('taskDetail.complete' as MessageKey)}
        </button>
        <button onClick={onClose} aria-label={t('common.close')} className="p-2 text-gray-400 hover:text-gray-600 dark:hover:text-white">
          <X size={20} />
        </button>
      </div>

      <fieldset disabled={!canEdit} className="flex-1 min-h-0 min-w-0 overflow-y-auto p-4 space-y-5 disabled:opacity-60">

        <input
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          onBlur={saveTitle}
          onKeyDown={(e) => e.key === 'Enter' && (e.target as HTMLInputElement).blur()}
          className="w-full bg-transparent text-xl font-semibold outline-none"
          placeholder={t('taskDetail.taskTitlePlaceholder' as MessageKey)}
        />

        <DateField
          key={`due-${task.id}`}
          icon={Calendar}
          label={t('taskDetail.dueDate' as MessageKey)}
          value={task.due_date}
          onChange={(due_date, undo) => save({ due_date }, undo)}
        />

        <DateField
          key={`remind-${task.id}`}
          icon={Bell}
          label={t('taskDetail.reminder' as MessageKey)}
          clearLabel={t('taskDetail.removeReminder' as MessageKey)}
          value={task.remind_at}
          onChange={(remind_at, undo) => save({ remind_at }, undo)}
        />

        <div className="flex items-center gap-3">
          <Repeat size={18} className="text-gray-400 flex-shrink-0" />
          <RecurrenceField
            rule={task.recurrence_rule}
            anchor={task.due_date ? new Date(task.due_date) : new Date()}
            onChange={(rule) => onUpdate({ id: task.id, recurrence_rule: rule })}
          />
        </div>

        <div className="flex items-center gap-3">
          <Flag size={18} className="text-gray-400 flex-shrink-0" />
          <div className="flex flex-wrap gap-2">
            {PRIORITIES.map((p) => (
              <button
                key={p}
                onClick={() => {
                  haptics.tap()
                  if (p !== task.priority) save({ priority: p })
                }}
                className={`px-3 h-9 text-sm font-medium border transition-colors ${
                  task.priority === p
                    ? 'border-orange-500 bg-orange-50 dark:bg-ink-700'
                    : 'border-gray-300 dark:border-ink-600'
                }`}
                style={task.priority === p && p !== 'none' ? { color: PRIORITY_COLORS[p] } : {}}
              >
                {PRIORITY_LABELS[p]()}
              </button>
            ))}
          </div>
        </div>

        <div className="flex items-center gap-3">
          <Palette size={18} className="text-gray-400 flex-shrink-0" />
          <div role="group" aria-label={t('lists.colorLabel' as MessageKey)} className="flex flex-wrap gap-2">
            {[null, ...LIST_COLORS].map((c) => (
              <button
                key={c}
                onClick={() => {
                  haptics.tap()
                  if (c !== (task.color ?? null)) save({ color: c })
                }}
                className={`w-7 h-7 rounded-full flex items-center justify-center text-gray-400 transition-shadow ${
                  (task.color ?? null) === c ? 'ring-2 ring-offset-2 ring-gray-400 dark:ring-offset-ink-850' : ''
                }`}
                style={c ? { backgroundColor: c } : undefined}
                aria-label={c ?? t('taskDetail.noColor' as MessageKey)}
                aria-pressed={(task.color ?? null) === c}
              >
                {!c && <Ban size={22} />}
              </button>
            ))}
          </div>
        </div>

        {members && members.length > 1 && (() => {
          const ids = task.assignee_ids ?? (task.assigned_to ? [task.assigned_to] : [])
          const assignees = members.filter((m) => ids.includes(m.id))
          const everyone = assignees.length === members.length
          // assigned_to mirrors the first one so the row and older clients stay right
          const assign = (next: string[]) =>
            save({ assignee_ids: next, assigned_to: next[0] ?? null })
          const option = 'flex items-center gap-2 w-full px-2 py-1.5 text-sm rounded hover:bg-gray-100 dark:hover:bg-ink-700'
          return (
            <div className="flex items-start gap-3">
              <UserCircle2 size={18} className="text-gray-400 flex-shrink-0 mt-2" />
              <div className="flex-1">
                <button
                  onClick={() => {
                    haptics.tap()
                    setShowAssignPicker(!showAssignPicker)
                  }}
                  className="flex items-center gap-2 px-3 h-9 text-sm font-medium border border-gray-300 dark:border-ink-600 hover:border-orange-500 transition-colors"
                >
                  {assignees.length > 0 ? (
                    <>
                      <span className="flex -space-x-1.5">
                        {assignees.slice(0, 3).map((m) => (
                          <Avatar key={m.id} name={m.name} url={m.avatar_url} size={20} />
                        ))}
                      </span>
                      <span className="truncate">
                        {everyone ? t('taskDetail.everyone' as MessageKey) : assignees.map((m) => m.name).join(', ')}
                      </span>
                    </>
                  ) : (
                    <span className="text-gray-400">{t('taskDetail.assignTo' as MessageKey)}</span>
                  )}
                  <ChevronDown size={14} className="text-gray-400" />
                </button>

                {showAssignPicker && (
                  <div className="mt-2 p-1 surface rounded animate-slide-in">
                    <button
                      onClick={() => {
                        haptics.tap()
                        assign([])
                      }}
                      className={`${option} ${ids.length === 0 ? 'text-orange-500 font-medium' : ''}`}
                    >
                      <UserCircle2 size={20} className="text-gray-400" />
                      {t('taskDetail.unassigned' as MessageKey)}
                    </button>
                    <button
                      onClick={() => {
                        haptics.tap()
                        assign(members.map((m) => m.id))
                      }}
                      className={`${option} ${everyone ? 'text-orange-500 font-medium' : ''}`}
                    >
                      <Users size={20} className="text-gray-400" />
                      {t('taskDetail.everyone' as MessageKey)}
                      {everyone && <Check size={14} className="ml-auto" />}
                    </button>
                    {members.map((m) => {
                      const on = ids.includes(m.id)
                      return (
                        <button
                          key={m.id}
                          onClick={() => {
                            haptics.tap()
                            assign(on ? ids.filter((id) => id !== m.id) : [...ids, m.id])
                          }}
                          className={`${option} ${on ? 'text-orange-500 font-medium' : ''}`}
                        >
                          <Avatar name={m.name} url={m.avatar_url} size={20} />
                          <span className="truncate">{m.name}</span>
                          {on && <Check size={14} className="ml-auto" />}
                        </button>
                      )
                    })}
                  </div>
                )}
              </div>
            </div>
          )
        })()}

        {}
        <div className="flex items-start gap-3">
          <TagIcon size={18} className="text-gray-400 flex-shrink-0 mt-2" />
          <div className="flex-1">
            <div className="flex flex-wrap gap-2 items-center">
              {attachedTags.map((tag) => (
                <span
                  key={tag.id}
                  className="flex items-center gap-1 text-sm px-2 py-1 bg-orange-100 text-orange-700 dark:bg-orange-950 dark:text-orange-400 rounded"
                  style={tag.color ? { color: tag.color } : undefined}
                >
                  {tag.name}
                  <button
                    onClick={() => removeTag.mutate({ taskId: task.id, tagId: tag.id })}
                    className="hover:text-red-500"
                  >
                    <X size={12} />
                  </button>
                </span>
              ))}
              <button
                onClick={() => setShowTagPicker(!showTagPicker)}
                className="flex items-center gap-1 text-sm px-2 py-1 border border-dashed border-gray-300 dark:border-ink-500 rounded hover:border-orange-500"
              >
                <Plus size={12} /> {t('taskDetail.tag' as MessageKey)}
              </button>
            </div>

            {showTagPicker && (
              <div className="mt-2 p-2 surface rounded space-y-2 animate-slide-in">
                <div className="flex flex-wrap gap-1">
                  {allTags
                    ?.filter((t) => !taskTagIds.includes(t.id))
                    .map((tag) => (
                      <button
                        key={tag.id}
                        onClick={() => {
                          addTag.mutate({ taskId: task.id, tagId: tag.id })
                          setShowTagPicker(false)
                        }}
                        className="text-sm px-2 py-1 bg-gray-100 dark:bg-ink-700 rounded hover:bg-orange-100 dark:hover:bg-ink-600"
                      >
                        {tag.name}
                      </button>
                    ))}
                </div>
                <div className="flex gap-2">
                  <input
                    value={newTagName}
                    onChange={(e) => setNewTagName(e.target.value)}
                    onKeyDown={async (e) => {
                      if (e.key === 'Enter' && newTagName.trim()) {
                        const tag = await createTag.mutateAsync({ name: newTagName.trim() })
                        addTag.mutate({ taskId: task.id, tagId: tag.id })
                        setNewTagName('')
                        setShowTagPicker(false)
                      }
                    }}
                    placeholder={t('taskDetail.newTagPlaceholder' as MessageKey)}
                    className="input-field flex-1 h-9"
                  />
                </div>
              </div>
            )}
          </div>
        </div>

        <div>
          <label className="text-xs uppercase tracking-wide text-gray-400 mb-1 block">{t('taskDetail.notes' as MessageKey)}</label>
          <textarea
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
            onBlur={saveNotes}
            rows={4}
            placeholder={t('taskDetail.notesPlaceholder' as MessageKey)}
            className="input-field w-full !h-auto py-2 resize-y"
          />
          {noteLink && (
            <a
              href={noteLink}
              target="_blank"
              rel="noopener noreferrer"
              className="mt-1 inline-flex items-center gap-1 text-sm text-orange-500 hover:underline break-all"
            >
              {noteLink} <ExternalLink size={12} className="flex-shrink-0" />
            </a>
          )}
        </div>

        <div>
          <label className="text-xs uppercase tracking-wide text-gray-400 mb-2 block">{t('taskDetail.subtasks' as MessageKey)}</label>
          <SortableList disabled={!canEdit} ids={subtasks?.map((st) => st.id) ?? []} onReorder={(ids) => reorderTasks.mutate(ids)}>
            <div className="space-y-1">
              {subtasks?.map((st) => (
                <SortableItem key={st.id} id={st.id} className="bg-white dark:bg-ink-850">
                  {() => (
                    <SubtaskRow
                      subtask={st}
                      onToggle={() => completeTask.mutate({ id: st.id, complete: st.status !== 'done' })}
                      onRename={(next) => updateTask.mutate({ id: st.id, title: next })}
                      onDelete={() => deleteTask.mutate(st)}
                    />
                  )}
                </SortableItem>
              ))}
            </div>
          </SortableList>
          <div className="flex items-center gap-2 mt-2">
            <Plus size={16} className="text-gray-400" />
            <input
              value={newSubtask}
              onChange={(e) => setNewSubtask(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && newSubtask.trim()) {
                  createSubtask.mutate({ list_id: task.list_id, parent_id: task.id, title: newSubtask.trim() })
                  setNewSubtask('')
                }
              }}
              onBlur={() => {
                if (newSubtask.trim()) {
                  createSubtask.mutate({ list_id: task.list_id, parent_id: task.id, title: newSubtask.trim() })
                  setNewSubtask('')
                }
              }}
              placeholder={t('taskDetail.addSubtaskPlaceholder' as MessageKey)}
              className="flex-1 bg-transparent outline-none text-sm placeholder:text-gray-400"
            />
          </div>
        </div>
      </fieldset>

      <div className="border-t border-gray-200 dark:border-ink-700 p-3">
        <button
          disabled={!canEdit}
          onClick={() => {
            haptics.error()
            onDelete(task)
            onClose()
          }}
          className="flex items-center gap-2 text-sm text-red-500 hover:text-red-600 px-3 h-9 font-medium disabled:opacity-40"
        >
          <Trash2 size={16} /> {t('common.deleteTask' as MessageKey)}
        </button>
      </div>
    </div>
  )

  if (isMobile) {
    return (
      <AnimatePresence>
        <motion.div
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          className="fixed inset-0 z-50 bg-black/50"
          onClick={onClose}
        >
          <motion.div
            initial={{ y: '100%' }}
            animate={{ y: 0 }}
            exit={{ y: '100%' }}
            transition={{ type: 'spring', damping: 30, stiffness: 300 }}
            className="absolute bottom-0 inset-x-0 h-[90vh] bg-white dark:bg-ink-850 rounded-t-2xl overflow-hidden pb-safe"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="w-10 h-1 bg-gray-300 dark:bg-ink-500 rounded-full mx-auto mt-2" />
            {content}
          </motion.div>
        </motion.div>
      </AnimatePresence>
    )
  }

  return (
    <motion.div
      initial={{ x: 48, opacity: 0 }}
      animate={{ x: 0, opacity: 1 }}
      exit={{ x: 48, opacity: 0 }}
      transition={{ duration: 0.14, ease: 'easeOut' }}
      style={{ width }}
      className="relative border-l border-gray-200 dark:border-ink-700 bg-white dark:bg-ink-850 h-full flex-shrink-0"
    >

      <div
        onMouseDown={startResize}
        role="separator"
        aria-orientation="vertical"
        aria-label={t('taskDetail.resizePanel' as MessageKey)}
        className="absolute left-0 top-0 h-full w-2 -ml-1 z-20 cursor-ew-resize group"
      >
        <div className="absolute inset-y-0 left-1 w-px bg-transparent group-hover:bg-orange-400 transition-colors" />
      </div>
      {content}
    </motion.div>
  )
}