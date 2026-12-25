export const TASK_SWIPE_THRESHOLD_RATIO = 0.5

// slanted moves belong to the scroll, only a clearly sideways one swipes
export function startsTaskSwipe(dx: number, dy: number): boolean {
  return Math.abs(dx) >= 2 * Math.abs(dy)
}

export function taskSwipeAction(offsetX: number, rowWidth: number, done: boolean): 'complete' | 'delete' | null {
  if (rowWidth <= 0 || Math.abs(offsetX) < rowWidth * TASK_SWIPE_THRESHOLD_RATIO) return null
  if (offsetX < 0) return 'delete'
  return done ? null : 'complete'
}
