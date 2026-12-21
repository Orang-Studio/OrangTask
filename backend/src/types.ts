export interface AppUser {
  id: string
  email: string
  name: string
  avatar_url?: string | null
  is_guest?: boolean
  timezone?: string | null
}

export type AppVariables = {
  userId: string
  user: AppUser
  viaApiKey?: boolean
  mcpGrant?: Record<string, any>
}
export type AppEnv = { Variables: AppVariables }