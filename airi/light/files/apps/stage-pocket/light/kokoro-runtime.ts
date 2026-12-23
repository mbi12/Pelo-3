function missing(): never {
  throw new Error('This app does not include the Kokoro voice. Choose the Gemini voice or the voice of the phone.')
}

export async function loadKokoroModel(): Promise<void> {
  missing()
}

export async function synthesizeKokoroSpeech(): Promise<ArrayBuffer> {
  missing()
}

export async function listKokoroVoices(): Promise<never[]> {
  return []
}
