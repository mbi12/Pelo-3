// Stands in for the downloads of the Sherpaw speech models, which this build leaves out.

async function unavailable(): Promise<never> {
  throw new Error('This app has no speech models on the phone.')
}

export const isSherpawModelBundled = () => false
export const listSherpawModelAssets = async () => []
export const clearSherpawModelAssets = async () => {}
export const removeSherpawModelAssets = async () => {}
export const cancelSherpawModelAssets = async () => {}
export const ensureSherpawModelAssets = unavailable
export const exportSherpawModelAssets = unavailable
export const restoreSherpawModelAssets = unavailable
export const fetchSherpawModel = unavailable
export const fetchSherpawModelPack = unavailable

export function validateSherpawModelAssetBundle(): never {
  throw new Error('This app has no speech models on the phone.')
}
