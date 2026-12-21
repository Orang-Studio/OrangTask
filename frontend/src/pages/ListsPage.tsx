import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import {
  Plus, Layers, ChevronRight, CalendarDays, AlertCircle,
} from 'lucide-react'
import { useVisibleLists, useReorderLists } from '../hooks/useLists'
import { NewListModal } from '../components/NewListModal'
import { SortableList, SortableItem } from '../components/Sortable'
import { useHaptics } from '../hooks/useHaptics'
import { EmptyState } from '../components/EmptyState'
import { ListIcon } from '../lib/listIcons'
import { t, type MessageKey } from '../lib/i18n'

export function ListsPage() {
  const { data: lists } = useVisibleLists()
  const reorderLists = useReorderLists()
  const navigate = useNavigate()
  const haptics = useHaptics()

  const [newListOpen, setNewListOpen] = useState(false)

  const rowClass =
    'flex items-center gap-3 px-4 md:px-6 h-14 border-b border-gray-100 dark:border-ink-800 ' +
    'active:bg-gray-50 dark:active:bg-ink-800 transition-colors w-full text-left'

  return (
    <div className="flex flex-col h-full">
      {}
      <div className="flex items-center gap-2 px-4 md:px-6 h-14 border-b border-gray-200 dark:border-ink-700 flex-shrink-0">
        <Layers size={20} className="text-orange-500" />
        <h1 className="text-lg font-bold uppercase tracking-wide">{t('lists.title' as MessageKey)}</h1>
        <button
          onClick={() => { haptics.tap(); setNewListOpen(true) }}
          className="ml-auto flex items-center gap-1.5 px-3 h-9 bg-orange-500 text-white text-sm font-bold uppercase tracking-wide active:bg-orange-600"
          aria-label={t('lists.newListLabel' as MessageKey)}
        >
          <Plus size={16} strokeWidth={2.5} /> {t('common.new' as MessageKey)}
        </button>
      </div>

      <div className="flex-1 overflow-y-auto">

        <p className="px-4 md:px-6 pt-4 pb-1 text-xs uppercase tracking-wider text-gray-400 font-semibold">{t('lists.viewsSection' as MessageKey)}</p>
        {[
          { to: '/upcoming', label: t('upcoming.title' as MessageKey), Icon: CalendarDays },
          { to: '/overdue', label: t('overdue.title' as MessageKey), Icon: AlertCircle },
          { to: '/all', label: t('allTasks.title' as MessageKey), Icon: Layers },
        ].map(({ to, label, Icon }) => (
          <button key={to} className={rowClass} onClick={() => { haptics.tap(); navigate(to) }}>
            <Icon size={18} className="text-gray-400" />
            <span className="font-medium">{label}</span>
            <ChevronRight size={18} className="ml-auto text-gray-300 dark:text-gray-400" />
          </button>
        ))}

        <p className="px-4 md:px-6 pt-4 pb-1 text-xs uppercase tracking-wider text-gray-400 font-semibold">{t('lists.listsSection' as MessageKey)}</p>
        <SortableList mouseDrag ids={lists?.map((l) => l.id) ?? []} onReorder={(ids) => reorderLists.mutate(ids)}>
          {lists?.map((list) => (
            <SortableItem key={list.id} id={list.id} className="bg-gray-50 dark:bg-ink-900">
              {() => (
                <button className={rowClass} onClick={() => { haptics.tap(); navigate(`/list/${list.id}`) }}>
                  <ListIcon icon={list.icon} color={list.color} />
                  <span className="font-medium truncate">{list.name}</span>
                  {list.my_role && list.my_role !== 'owner' && (
                    <span className="text-[10px] uppercase tracking-wide text-gray-400 border border-gray-200 dark:border-ink-600 px-1.5 py-0.5">
                      {list.my_role}
                    </span>
                  )}
                  {(list.task_count ?? 0) > 0 && (
                    <span className="ml-auto text-xs text-gray-400">{list.task_count}</span>
                  )}
                  <ChevronRight size={18} className={`${(list.task_count ?? 0) > 0 ? 'ml-2' : 'ml-auto'} text-gray-300 dark:text-gray-400`} />
                </button>
              )}
            </SortableItem>
          ))}
        </SortableList>

        {lists && lists.length === 0 && (
          <EmptyState
            icon={Layers}
            title={t('lists.emptyTitle' as MessageKey)}
            description={t('lists.emptyDescription' as MessageKey)}
            pose="idle"
          />
        )}
      </div>

      <NewListModal open={newListOpen} onClose={() => setNewListOpen(false)} onCreated={(id) => navigate(`/list/${id}`)} />
    </div>
  )
}
