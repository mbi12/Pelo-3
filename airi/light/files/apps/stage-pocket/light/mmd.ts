// Stands in for `@proj-airi/stage-ui-mmd`. The app shows no MMD characters.

export const MMDScene = {}
export const controlConfig = {}

export function useMMD() {
  return { motions: [], removeMotion: async () => {} }
}

export const mmdMotionFiles = {
  get: async () => undefined,
  put: async () => {},
  delete: async () => {},
}

export function provideMMDMotionFileSync() {}

export async function loadMMDModelPreview() {
  return undefined
}
