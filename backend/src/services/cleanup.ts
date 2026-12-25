import sql from '../db/client.js'
import { deleteOldDemos } from './demo.js'
import { cleanupOAuth } from './oauth.js'

// the privacy text promises 30 days
export const deleteOldDeliveries = () => sql`DELETE FROM webhook_deliveries WHERE created_at < now() - interval '30 days'`

export function startCleanupJob() {
  const run = async () => {
    try {
      await cleanupOAuth()
      await deleteOldDeliveries()
      await deleteOldDemos()
    } catch (err) {
      console.error('Cleanup job error:', err)
    }
  }
  run()
  setInterval(run, 60 * 60 * 1000)
}
