import { registerPlugin } from '@capacitor/core'

export interface FloatingCompanionPlugin {
  checkOverlayPermission(): Promise<{ granted: boolean }>
  requestOverlayPermission(): Promise<{ openedSettings: boolean }>
  start(): Promise<{ started: boolean }>
  stop(): Promise<{ stopped: boolean }>
}

/** Android-only floating companion controls. Web/iOS builds should handle plugin absence gracefully. */
export const FloatingCompanion = registerPlugin<FloatingCompanionPlugin>('FloatingCompanion')
