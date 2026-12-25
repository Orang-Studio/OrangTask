import { createHmac } from 'crypto'

// lets a phone notice a changed PIN without learning anything about it
export const pinVersion = (pinHash: string): string =>
  createHmac('sha256', process.env.SESSION_SECRET || 'change-me').update(`pin:${pinHash}`).digest('base64url').slice(0, 16)
