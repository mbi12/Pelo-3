import type { URLOpenListenerEvent } from '@capacitor/app'
import type { Router } from 'vue-router'

import { App } from '@capacitor/app'

export function installDeepLinks(_router: Router): void {
  App.addListener('appUrlOpen', async (event?: URLOpenListenerEvent) => {
    if (!event?.url)
      return

    try {
      // Login/OIDC auth callbacks are disabled in this build.
      void event.url
    }
    catch (error) {
      console.error('Failed to handle deep link:', error)
    }
  })
}
