// Serialized FIFO save queue for XaliMenu, ensuring overlapping saves execute strictly in submission order.

/** Creates a sequential async save queue with target-identity cancellation. */
export function createMenuSaveQueue() {
  let chain = Promise.resolve()
  let pending = 0

  return {
    /** Number of saves currently queued or in flight. */
    get pending() {
      return pending
    },

    /** Enqueues [task] behind prior saves; returns `false` if [isStillValid]() fails before running. */
    enqueue(isStillValid, task) {
      pending++
      const run = chain.catch(() => {}).then(async () => {
        try {
          if (!isStillValid()) return false
          return await task()
        } finally {
          pending--
        }
      })
      chain = run
      return run
    },
  }
}
