/** Keeps the same operation identifier while a failed request is retried unchanged. */
export function retryKey() {
  let pending: { signature: string; key: string } | undefined
  return {
    forRequest(body: unknown) {
      const signature = JSON.stringify(body)
      if (pending?.signature !== signature) pending = { signature, key: crypto.randomUUID() }
      return pending.key
    },
    clear() { pending = undefined }
  }
}
