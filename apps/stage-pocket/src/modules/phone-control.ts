import { registerPlugin } from '@capacitor/core'

export interface InstalledAppInfo {
  label: string
  packageName: string
}

export type SettingsSection
  = | 'main'
    | 'wifi'
    | 'bluetooth'
    | 'display'
    | 'sound'
    | 'battery'
    | 'accessibility'
    | 'apps'

export interface ScreenElement {
  text: string
  description: string
  clickable: boolean
  left: number
  top: number
  right: number
  bottom: number
}

export type GlobalPhoneAction
  = | 'back'
    | 'home'
    | 'recents'
    | 'notifications'
    | 'quick_settings'
    | 'power_dialog'

export interface PhoneNotification {
  id: number
  packageName: string
  title: string
  text: string
  timestamp: number
}

export interface PhoneControlPlugin {
  openApp: (options: { packageName: string }) => Promise<{ opened: boolean, packageName: string }>
  openUrl: (options: { url: string }) => Promise<{ opened: boolean, url: string }>
  openSettings: (options?: { section?: SettingsSection }) => Promise<{ opened: boolean, section: string }>
  dialNumber: (options: { number: string }) => Promise<{ opened: boolean, number: string }>
  setAlarm: (options: { hour: number, minutes: number, message?: string }) => Promise<{ scheduled: boolean }>
  listInstalledApps: () => Promise<{ apps: InstalledAppInfo[] }>
  isAccessibilityEnabled: () => Promise<{ enabled: boolean }>
  tap: (options: { x: number, y: number }) => Promise<{ ok: boolean }>
  swipe: (options: { startX: number, startY: number, endX: number, endY: number, durationMs?: number }) => Promise<{ ok: boolean }>
  globalAction: (options: { action: GlobalPhoneAction }) => Promise<{ ok: boolean, action: string }>
  getScreenElements: (options?: { maxItems?: number }) => Promise<{ elements: ScreenElement[] }>
  clickText: (options: { text: string }) => Promise<{ ok: boolean, text: string }>
  isNotificationAccessEnabled: () => Promise<{ enabled: boolean }>
  openNotificationAccessSettings: () => Promise<{ opened: boolean }>
  getRecentNotifications: (options?: { limit?: number }) => Promise<{ notifications: PhoneNotification[] }>
  clearNotificationsHistory: () => Promise<{ cleared: boolean }>
  addListener: (eventName: 'notificationReceived', listenerFunc: (notification: PhoneNotification) => void) => Promise<{ remove: () => Promise<void> }>
}

/** Native Android phone control plugin for launching apps, alarms, settings, and dialer. */
export const PhoneControl = registerPlugin<PhoneControlPlugin>('PhoneControl')
