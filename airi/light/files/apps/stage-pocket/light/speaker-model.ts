export { speakerModel } from '@proj-airi/stage-shared/speaker-model'

// Stands in for the voiceprint engine (Sherpaw), which this build leaves out.

export async function loadSpeakerTracker(): Promise<never> {
  throw new Error('This app does not recognize speakers.')
}

export async function computeVoiceprint(): Promise<never> {
  throw new Error('This app does not recognize speakers.')
}
