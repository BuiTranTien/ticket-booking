export interface SystemStatus {
  serverTime: string
  database: string
}

export async function fetchSystemStatus(signal?: AbortSignal): Promise<SystemStatus> {
  const response = await fetch('/api/system/status', { headers: { Accept: 'application/json' }, signal })
  if (!response.ok) {
    throw new Error(`The server answered ${response.status}`)
  }
  return (await response.json()) as SystemStatus
}
