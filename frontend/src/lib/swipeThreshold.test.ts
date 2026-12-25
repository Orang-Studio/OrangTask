import { describe, expect, it } from 'vitest'
import { startsTaskSwipe, taskSwipeAction } from './swipeThreshold'

describe('task swipe', () => {
  it('acts only when lifted past half of the row', () => {
    expect(taskSwipeAction(174, 350, false)).toBe(null)
    expect(taskSwipeAction(175, 350, false)).toBe('complete')
    expect(taskSwipeAction(-174, 350, false)).toBe(null)
    expect(taskSwipeAction(-175, 350, false)).toBe('delete')
    expect(taskSwipeAction(-175, 0, false)).toBe(null)
  })

  it('deletes a done task but does not complete it again', () => {
    expect(taskSwipeAction(300, 350, true)).toBe(null)
    expect(taskSwipeAction(-300, 350, true)).toBe('delete')
  })

  it('starts only on a clearly sideways move', () => {
    const at = (degrees: number) => {
      const rad = (degrees * Math.PI) / 180
      return startsTaskSwipe(100 * Math.cos(rad), 100 * Math.sin(rad))
    }
    expect([0, 15, 25, 165, 180, -15].map(at)).toEqual(Array(6).fill(true))
    expect([30, 45, 60, 90, 120, 150, -30, -90].map(at)).toEqual(Array(8).fill(false))
  })
})
