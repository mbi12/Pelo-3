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

export interface PhoneControlPlugin {
  openApp: (options: { packageName: string }) => Promise<{ opened: boolean, packageName: string }>
  openUrl: (options: { url: string }) => Promise<{ opened: boolean, url: string }>
  openSettings: (options?: { section?: SettingsSection }) => Promise<{ opened: boolean, section: string }>
  dialNumber: (options: { number: string }) => Promise<{ opened: boolean, number: string }>
  setAlarm: (options: { hour: number, minutes: number, message?: string }) => Promise<{ scheduled: boolean }>
  listInstalledApps: () => Promise<{ apps: InstalledAppInfo[] }>
}

/** Native Android phone control plugin for launching apps, alarms, settings, and dialer. */
export const PhoneControl = registerPlugin<PhoneControlPlugin>('PhoneControl')
