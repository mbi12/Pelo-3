import { ref } from 'vue'

// Stands in for `@proj-airi/stage-ui-three`. The app shows no VRM characters, so nothing reads these values.

export const ThreeScene = {}
export const animations = {}
export const supportedControl: string[] = []
export const defaultControlConfig: Record<string, { buttonText: string, min: number, max: number, step: number }> = {}
export const formatter: Record<string, (value: number) => string> = {}

const viewControlsEnabled = ref(false)
const viewControlMode = ref('')

export function useThreeViewControl() {
  return { viewControlsEnabled, viewControlMode, set: () => {} }
}

const sceneMutationLocked = ref(false)

export function useModelStore() {
  return { sceneMutationLocked, resetModelStore: () => {}, resetLegacyModelIdentity: () => {} }
}

export async function loadVrmModelPreview() {
  return undefined
}
