// Stands in for the wake word engine (Sherpaw), which this build leaves out.

/** No pronunciation belongs to this model, so wake word detection never starts and never opens the microphone. */
export const kwsModel = { id: 'none' }
export const kwsVocabulary: ReadonlySet<string> = new Set<string>()
export const kwsVocabularyModel = { id: kwsModel.id, vocabulary: kwsVocabulary } as const
export const kwsToneVariants = () => []
export const kwsSearch = { maxActivePaths: 1, score: 1, threshold: 1 } as const

export async function createKwsSpotter(): Promise<never> {
  throw new Error('This app has no wake words.')
}
