// Shims for Android WebViews that are older than the web APIs this app calls.
// Huawei phones without Google services, such as the P40, use Huawei's own
// WebView, which trails current Chrome. Without these shims the app opens,
// but fails in use, for example:
//   sending a message: "Promise.withResolvers is not a function"
//   the Gemini "Ping API" test: "e is not async iterable"
//
// The app itself does not start below Chromium 110, so nothing older is shimmed.
// The shims reach the page only, not its Web Workers.
//
// index.html loads this as a classic script, so it runs before every ES module.
// Each shim is installed only when the engine does not have the feature.
;(function () {
  'use strict'

  function install(target, name, value) {
    if (typeof target[name] !== 'function')
      Object.defineProperty(target, name, { configurable: true, writable: true, value })
  }

  // Chromium 116
  install(AbortSignal, 'any', (signals) => {
    const controller = new AbortController()
    // Aborting this one removes every listener added below.
    const listeners = new AbortController()
    const abort = (signal) => {
      listeners.abort()
      controller.abort(signal.reason)
    }
    const list = Array.from(signals)
    const aborted = list.find(signal => signal.aborted)
    if (aborted) {
      abort(aborted)
    }
    else {
      for (const signal of list)
        signal.addEventListener('abort', () => abort(signal), { once: true, signal: listeners.signal })
    }
    return controller.signal
  })

  // Chromium 117
  install(Map, 'groupBy', (items, keyOf) => {
    const groups = new Map()
    let index = 0
    for (const item of items) {
      const key = keyOf(item, index++)
      const group = groups.get(key)
      if (group)
        group.push(item)
      else
        groups.set(key, [item])
    }
    return groups
  })

  // Chromium 119. Not an arrow function: the specification uses `this` as the constructor.
  install(Promise, 'withResolvers', function () {
    let resolve
    let reject
    const promise = new this((res, rej) => {
      resolve = res
      reject = rej
    })
    return { promise, resolve, reject }
  })

  // Chromium 120
  install(URL, 'canParse', (url, base) => {
    try {
      new URL(url, base)
      return true
    }
    catch {
      return false
    }
  })

  // Chromium 124. `for await` over a ReadableStream. An async generator, so `this` is the stream.
  install(ReadableStream.prototype, 'values', async function* ({ preventCancel = false } = {}) {
    const reader = this.getReader()
    let ended = false
    try {
      while (true) {
        const { done, value } = await reader.read().catch((error) => {
          ended = true
          throw error
        })
        if (done) {
          ended = true
          return
        }
        yield value
      }
    }
    finally {
      // Leaving the loop early cancels the stream, as the standard iterator does.
      const cancelled = ended || preventCancel ? undefined : reader.cancel()
      reader.releaseLock()
      await cancelled
    }
  })
  install(ReadableStream.prototype, Symbol.asyncIterator, ReadableStream.prototype.values)

  // Chromium 126
  install(URL, 'parse', (url, base) => {
    try {
      return new URL(url, base)
    }
    catch {
      return null
    }
  })

  // Chromium 140
  install(Uint8Array, 'fromBase64', (text) => {
    const binary = atob(text)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++)
      bytes[i] = binary.charCodeAt(i)
    return bytes
  })
})()
