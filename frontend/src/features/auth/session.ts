import { useSyncExternalStore } from 'react'
import { queryClient } from '../../app/queryClient'
import { ApiError, apiRequest } from '../../lib/api'

type Profile = { id: string; fullName: string; email: string }
type Tokens = { accessToken: string; refreshToken: string }
type Session =
  | { status: 'loading' | 'anonymous' }
  | { status: 'unavailable'; message: string }
  | { status: 'signed-in'; profile: Profile }

const storageKey = 'flowpilot.refresh'
let snapshot: Session = { status: 'loading' }
let tokens: Tokens | undefined
let refreshInFlight: Promise<void> | undefined
let generation = 0
const listeners = new Set<() => void>()
const subscribe = (listener: () => void) => {
  listeners.add(listener)
  return () => { listeners.delete(listener) }
}

function publish(next: Session) {
  snapshot = next
  listeners.forEach(listener => listener())
}

function save(next?: Tokens) {
  tokens = next
  try {
    if (next) sessionStorage.setItem(storageKey, next.refreshToken)
    else sessionStorage.removeItem(storageKey)
  } catch {
    // In-memory sessions still work when browser storage is disabled.
  }
}

function storedRefresh() {
  try { return sessionStorage.getItem(storageKey) } catch { return null }
}

function clear() {
  generation++
  save()
  queryClient.clear()
  publish({ status: 'anonymous' })
}

function isUnauthorized(error: unknown) {
  return error instanceof ApiError && error.status === 401
}

function refresh() {
  if (refreshInFlight) return refreshInFlight
  const refreshToken = tokens?.refreshToken ?? storedRefresh()
  if (!refreshToken) return Promise.reject(new ApiError(401, 'Sign in to continue.'))
  const version = generation
  const pending = apiRequest<Tokens>('/api/auth/refresh', { method: 'POST', json: { refreshToken } })
    .then(next => { if (generation === version) save(next) })
    .catch(error => {
      if (generation === version && isUnauthorized(error)) clear()
      throw error
    })
    .finally(() => { if (refreshInFlight === pending) refreshInFlight = undefined })
  refreshInFlight = pending
  return pending
}

async function profile() {
  return apiRequest<Profile>('/api/users/me', { accessToken: tokens?.accessToken })
}

let restoreInFlight: Promise<void> | undefined

export function restoreSession() {
  if (restoreInFlight) return restoreInFlight
  if (snapshot.status !== 'loading' && snapshot.status !== 'unavailable') return
  if (!storedRefresh() && !tokens) {
    publish({ status: 'anonymous' })
    return
  }
  publish({ status: 'loading' })
  const version = generation
  restoreInFlight = (tokens ? Promise.resolve() : refresh())
    .then(profile)
    .then(account => { if (version === generation) publish({ status: 'signed-in', profile: account }) })
    .catch(error => {
      if (version !== generation) return
      if (isUnauthorized(error)) clear()
      else publish({ status: 'unavailable', message: 'Could not restore your session. Check the backend and try again.' })
    })
    .finally(() => { restoreInFlight = undefined })
  return restoreInFlight
}

export async function signIn(email: string, password: string) {
  const version = ++generation
  const issued = await apiRequest<Tokens>('/api/auth/login', { method: 'POST', json: { email, password } })
  const account = await apiRequest<Profile>('/api/users/me', { accessToken: issued.accessToken })
  if (version !== generation) return
  queryClient.clear()
  save(issued)
  publish({ status: 'signed-in', profile: account })
}

export async function signOut() {
  const refreshToken = tokens?.refreshToken ?? storedRefresh()
  clear()
  if (refreshToken) await apiRequest<void>('/api/auth/logout', { method: 'POST', json: { refreshToken } })
}

type RequestOptions = NonNullable<Parameters<typeof apiRequest>[1]>

export async function signedRequest<T>(path: `/${string}`, options: RequestOptions = {}): Promise<T> {
  const initial = tokens?.accessToken
  const version = generation
  if (!initial) throw new ApiError(401, 'Sign in to continue.')
  try {
    return await apiRequest<T>(path, { ...options, accessToken: initial })
  } catch (error) {
    if (!isUnauthorized(error) || version !== generation || options.signal?.aborted) throw error
    if (tokens?.accessToken === initial) await refresh()
    if (version !== generation || !tokens) throw error
    return apiRequest<T>(path, { ...options, accessToken: tokens.accessToken })
  }
}

export const useSession = () => useSyncExternalStore(subscribe, () => snapshot)

