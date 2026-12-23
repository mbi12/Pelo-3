import type { SpeechAudio } from '@proj-airi/core-agent'
import type { SpeechProvider } from '@proj-airi/provider-inference'

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { registerDeviceSpeech } from './device-speech'
import { geminiReplySpeech, resetGeminiReplySpeech } from './gemini-reply-speech'

vi.mock('vue-sonner', () => ({ toast: { info: vi.fn() } }))

const wait = (ms: number) => new Promise(resolve => setTimeout(resolve, ms))

/** Speaks `text`, written at the given times, and lists the parts with the time at which each was ready. */
async function speak(text: [at: number, text: string][], online: (input: string) => Promise<Response>) {
  const requests: string[] = []
  const provider = Promise.resolve({ speech: () => ({ input, signal }: { input: string, signal?: AbortSignal }) => {
    requests.push(input)
    return Promise.race([online(input), new Promise<never>((_, reject) => signal?.addEventListener('abort', () => reject(signal.reason)))])
  } } as unknown as SpeechProvider)
  const start = Date.now()
  const reply = new ReadableStream<string>({ async start(controller) {
    for (const [at, value] of text) {
      await wait(at - (Date.now() - start))
      controller.enqueue(value)
    }
    controller.close()
  } })
  const parts: { at: number, text?: string, audio: SpeechAudio['audio'] }[] = []
  const done = (async () => {
    const reader = geminiReplySpeech(reply, new AbortController().signal, { provider, model: 'gemini-3.8-flash-lite-tts', voice: 'Leda' }).getReader()
    while (true) {
      const { value, done } = await reader.read()
      if (done)
        break
      parts.push({ at: Date.now() - start, ...value })
    }
  })()
  await vi.runAllTimersAsync()
  await done
  return { requests, parts }
}

const pcm = async () => new Response(new Uint8Array(24000), { headers: { 'Content-Type': 'audio/pcm' } })
async function usedUp() {
  throw Object.assign(new Error('RESOURCE_EXHAUSTED PerDay'), { status: 429 })
}

describe('geminiReplySpeech', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    resetGeminiReplySpeech()
    registerDeviceSpeech(undefined as never)
    vi.useRealTimers()
  })

  it('sends a short reply as one request', async () => {
    const { requests } = await speak([[0, 'Sure. '], [200, 'I can do that.']], pcm)
    expect(requests).toEqual(['Sure. I can do that.'])
  })

  it('starts to speak before a longer reply is complete', async () => {
    const { requests, parts } = await speak([[0, 'Let me look. '], [5000, 'You have one message.']], pcm)
    expect(requests).toEqual(['Let me look.', 'You have one message.'])
    expect(parts[0]!.at).toBeLessThan(500)
  })

  it('uses the voice of the device when the limit is used up, sentence by sentence', async () => {
    const device = vi.fn(async () => new Blob(['wav']))
    registerDeviceSpeech(device)
    const { requests } = await speak([[0, 'One. ']], usedUp)
    expect(requests).toHaveLength(2)
    const second = await speak([[0, 'Two. '], [100, 'Three.']], usedUp)
    expect(second.requests).toHaveLength(0)
    expect(second.parts.map(part => part.text)).toEqual(['Two.', 'Three.'])
    expect(second.parts[0]!.at).toBeLessThan(50)
  })

  it('does not wait long for a slow online voice', async () => {
    registerDeviceSpeech(async () => new Blob(['wav']))
    const { parts } = await speak([[0, 'Hello.']], async () => {
      await wait(20_000)
      return pcm()
    })
    expect(parts[0]!.audio).toBeInstanceOf(Blob)
    expect(parts[0]!.at).toBeLessThan(3500)
  })

  it('asks no online voice when the owner wants the one of the device', async () => {
    registerDeviceSpeech(async () => new Blob(['wav']), () => true)
    const { requests, parts } = await speak([[0, 'Hello.']], pcm)
    expect(requests).toHaveLength(0)
    expect(parts).toHaveLength(1)
  })
})
