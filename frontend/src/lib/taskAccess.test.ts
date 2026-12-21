import { afterEach, describe, expect, it } from 'vitest'
import { QueryClient } from '@tanstack/react-query'
import type { List, Task } from './api'
import { canEditList, requireListEdit, requireTaskEdit } from './taskAccess'
import { useAuthStore } from '../stores/auth'

const shared = { id: 'shared', owner_id: 'owner', my_role: 'viewer' } as List

afterEach(() => useAuthStore.setState({ user: null }))

describe('task access', () => {
  it('allows owners and editors, and denies viewers and missing lists', () => {
    expect(canEditList(shared, 'member')).toBe(false)
    expect(canEditList(undefined, 'member')).toBe(false)
    expect(canEditList(shared, 'owner')).toBe(true)
    expect(canEditList({ ...shared, my_role: 'editor' }, 'member')).toBe(true)
    expect(canEditList({ ...shared, my_role: 'owner' }, 'member')).toBe(true)
  })

  it('uses each task’s list in smart views and rechecks role changes', () => {
    const qc = new QueryClient()
    useAuthStore.setState({ user: { id: 'member', name: 'Member', email: 'member@example.com' } })
    qc.setQueryData(['lists'], [shared, { ...shared, id: 'editable', my_role: 'editor' }])
    const task = { id: 'task', list_id: 'shared' } as Task
    qc.setQueryData(['tasks', { smart: 'all' }], [task, { ...task, id: 'other', list_id: 'editable' }])
    expect(() => requireTaskEdit(qc, 'task')).toThrow('read-only')
    expect(() => requireTaskEdit(qc, 'other')).not.toThrow()
    qc.setQueryData(['lists'], [{ ...shared, id: 'editable' }])
    expect(() => requireTaskEdit(qc, 'other')).toThrow('read-only')
    expect(() => requireTaskEdit(qc, 'missing')).toThrow('read-only')
    expect(() => requireListEdit(qc, 'shared')).toThrow('read-only')
  })
})
