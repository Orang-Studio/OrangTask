import { deleteOldDemos } from './demo.js'
import { cleanupOAuth } from './oauth.js'

export function startCleanupJob() {
  const run = async () => {
    try {
      await cleanupOAuth()
      await deleteOldDemos()
    } catch (err) {
      console.error('Cleanup job error:', err)
    }
  }
  run()
  setInterval(run, 60 * 60 * 1000)
}
