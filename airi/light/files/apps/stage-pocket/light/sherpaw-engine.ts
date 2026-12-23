function missing(): never {
  throw new Error('This app does not include speech recognition on the phone.')
}

export const OnlineRecognizerTypes = {}
export const asRemoteUrl = missing
export const createSherpawProvider = missing
export const streamTranscription = missing
