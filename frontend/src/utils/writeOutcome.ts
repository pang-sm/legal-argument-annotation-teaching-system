/** Only a definitive client rejection rules out a committed write. */
export function isWriteUncertain(error: unknown): boolean {
  const status = (error as { status?: number } | null)?.status
  return typeof status !== 'number' || !(status >= 400 && status < 500) || status === 408
}
