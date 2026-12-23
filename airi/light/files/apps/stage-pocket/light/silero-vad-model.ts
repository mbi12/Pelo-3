import type { TypedTensor } from 'onnxruntime-web/wasm'

import modelUrl from './silero_vad_v5.onnx?url'

import { InferenceSession, Tensor } from 'onnxruntime-web/wasm'

/**
 * Silero VAD with the smaller CPU build of ONNX Runtime and a model file inside the app.
 *
 * The original downloads the model and a 27 MB runtime at the first call, so talking needed that download to finish.
 * The scores are the same, because it is the same model.
 */
export class SileroVadModel {
  private readonly session: Promise<InferenceSession>
  private state = new Tensor('float32', new Float32Array(256), [2, 1, 128])
  private readonly sampleRate = new Tensor('int64', BigInt64Array.of(16000n), [])
  private processing: Promise<unknown> = Promise.resolve()
  private closed = false

  constructor() {
    this.session = fetch(modelUrl)
      .then(response => response.arrayBuffer())
      .then(model => InferenceSession.create(new Uint8Array(model), { executionProviders: ['wasm'], intraOpNumThreads: 1 }))
    void this.session.catch(() => {})
  }

  /**
   * Scores 512 mono samples at 16 kHz. `reset` starts a new state before the window.
   * A window whose signal aborts before its turn is not scored, so it does not change the state.
   */
  score(samples: Float32Array, reset: boolean, signal?: AbortSignal): Promise<number> {
    const result = this.processing.then(async () => {
      signal?.throwIfAborted()
      if (this.closed)
        throw new Error('VAD model is closed')
      const session = await this.session
      signal?.throwIfAborted()
      if (reset)
        this.state = new Tensor('float32', new Float32Array(256), [2, 1, 128])
      const outputs = await session.run({
        input: new Tensor('float32', samples, [1, samples.length]),
        sr: this.sampleRate,
        state: this.state,
      })
      this.state = outputs.stateN as TypedTensor<'float32'>
      return Number(outputs.output.data[0])
    })
    this.processing = result.catch(() => {})
    return result
  }

  async close() {
    if (this.closed)
      return
    this.closed = true
    await this.processing
    await this.session.then(session => session.release(), () => {})
  }
}
