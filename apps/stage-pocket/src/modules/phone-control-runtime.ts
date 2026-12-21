import type { PhoneNotification } from './phone-control'

import { Capacitor } from '@capacitor/core'
import { toast } from 'vue-sonner'

import { PhoneControl } from './phone-control'

let initialized = false

declare global {
  interface Window {
    AiriPhoneControl?: typeof PhoneControl
  }
}

/**
 * Wires the native PhoneControl and NotificationListener bridge into the app at startup.
 */
export function initPhoneControlRuntime(): void {
  if (initialized || !Capacitor.isNativePlatform())
    return

  initialized = true
  window.AiriPhoneControl = PhoneControl

  void PhoneControl.addListener('notificationReceived', (notification: PhoneNotification) => {
    const label = notification.title || notification.packageName
    if (label || notification.text) {
      toast.info(label, {
        description: notification.text || undefined,
      })
    }
  }).catch((error) => {
    console.warn('PhoneControl notification listener failed to attach:', error)
  })
}
