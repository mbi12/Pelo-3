import { registerPlugin } from '@capacitor/core'

/** Something on the screen that she can read or touch. Its index is valid until the next reading. */
export interface ScreenElement {
  index: number
  kind: string
  label: string
  id: string
  app: string
  checked?: boolean
  focused?: boolean
  disabled?: boolean
}

export interface ScreenReading {
  app: string
  packageName: string
  locked: boolean
  elements: ScreenElement[]
  truncated: boolean
}

export interface PhoneNotification {
  key: string
  app: string
  title: string
  text: string
  minutesAgo: number
  canReply: boolean
}

/** Android only. See PhoneControlPlugin.kt. An action that does not work rejects with a reason that the model can read. */
export interface PhoneControlPlugin {
  readScreen: (options: { settle: boolean }) => Promise<ScreenReading>
  describe: (options: { index: number }) => Promise<{ element?: ScreenElement }>
  tap: (options: { index: number, long: boolean }) => Promise<void>
  type: (options: { index: number, text: string, submit: boolean }) => Promise<void>
  scroll: (options: { index: number, direction: string }) => Promise<void>
  press: (options: { key: string }) => Promise<void>
  listApps: () => Promise<{ apps: { name: string, packageName: string }[] }>
  openApp: (options: { packageName: string }) => Promise<void>
  openLink: (options: { url: string, text?: string }) => Promise<void>
  openSettings: (options: { page: string }) => Promise<void>
  findContacts: (options: { name: string }) => Promise<{ contacts: { name: string, number: string }[] }>
  call: (options: { number: string }) => Promise<void>
  listNotifications: () => Promise<{ notifications: PhoneNotification[] }>
  describeNotification: (options: { key: string }) => Promise<{ notification?: { app: string, title: string } }>
  replyNotification: (options: { key: string, text: string }) => Promise<void>
  setAlarm: (options: { hour: number, minute: number, label: string }) => Promise<void>
  setTimer: (options: { seconds: number, label: string }) => Promise<void>
  setVolume: (options: { sound: string, percent: number }) => Promise<void>
  media: (options: { action: string }) => Promise<void>
  flashlight: (options: { on: boolean }) => Promise<void>
  phoneStatus: () => Promise<{ batteryPercent: number, charging: boolean }>
  confirm: (options: { text: string }) => Promise<{ allowed: boolean }>
}

export const PhoneControl = registerPlugin<PhoneControlPlugin>('PhoneControl')
