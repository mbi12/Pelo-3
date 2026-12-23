// Stands in for `@proj-airi/stage-ui-tachie`. The app shows no Tachie characters.

export const TachieScene = {}
export const TACHIE_ARCHIVE_SUFFIX = '.tachie.zip'
export const tachieControlConfig = {}

export function useTachie() {
  return { resetState: () => {} }
}

export async function validateTachieZip(): Promise<never> {
  throw new Error('This app shows only Live2D characters.')
}

export async function loadTachieModelPreview() {
  return undefined
}
