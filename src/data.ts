import type { ClassItem } from './types'

export const weekDays = ['Thứ 2', 'Thứ 3', 'Thứ 4', 'Thứ 5', 'Thứ 6', 'Thứ 7', 'Chủ nhật']

export const classIconLabel: Record<ClassItem['icon'], string> = {
  math: '∑',
  physics: '⚛',
  english: 'Aa',
  literature: '✎',
  chemistry: '⚗',
  history: '◷',
}
