import type { StreamingAssistantMessage } from '@proj-airi/stage-ui/types/chat'

import { Capacitor } from '@capacitor/core'
import { defineDeviceSetting, useDeviceSetting } from '@proj-airi/stage-shared/storage'
import { onProviderWait } from '@proj-airi/stage-ui/libs/provider-wait'
import { useLlmToolsStore } from '@proj-airi/stage-ui/stores/ai/chat-llm/tools'
import { useLlmToolsetPromptsStore } from '@proj-airi/stage-ui/stores/ai/chat-llm/toolset-prompts'
import { useChatStore } from '@proj-airi/stage-ui/stores/chat'
import { useChatSessionStore } from '@proj-airi/stage-ui/stores/chat/session-store'
import { useChatStreamStore } from '@proj-airi/stage-ui/stores/chat/stream-store'
import { useStartupResourcesStore } from '@proj-airi/stage-ui/stores/startup-resources'
import { useVoiceStore } from '@proj-airi/stage-ui/stores/voice'
import { useVoiceCallStore } from '@proj-airi/stage-ui/stores/voice-call'
import { computed, nextTick, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import { prepareDeviceSpeech } from './device-speech'
import { FloatingCompanion } from './floating-companion'
import { PhoneControl } from './phone-control'
import { createPhoneControlTools, PHONE_TOOLSET_PROMPT } from './phone-control-tools'

defineDeviceSetting('pocket', 'companion-talking')
defineDeviceSetting('pocket', 'companion-introduced')

/** How long her last words stay above her. */
const BUBBLE_MS = 9000
/** Her window is small and always on, so fewer frames save battery and heat. */
export const COMPANION_FPS = 30

export const SETUP_PAGE = '/settings/system/floating-companion'

/** The page shows only the character, in the small window over the home screen or another app. */
export const companionMode = ref(false)

const startFailures: Record<string, string> = {
  'unconfigured': 'I have no ears yet. Open me and add your Gemini key first.',
  'microphone-off': 'My microphone is off. Turn it on in Settings, Hearing.',
  'denied': 'Android does not let me use the microphone. Open me and allow it.',
  'busy': 'I cannot listen right now. Open me and finish the recording first.',
}

/** What she said last in a reply, as plain text. */
export function bubbleText(message: Pick<StreamingAssistantMessage, 'content' | 'slices'>): string {
  // A turn with tools has text before and after them. Only the newest part is what she says now.
  const spoken = message.slices.filter(slice => slice.type === 'text').at(-1)?.text
  const text = spoken ?? (typeof message.content === 'string' ? message.content : '')
  const plain = text.replace(/<\|[\s\S]*?(?:\|>|$)/g, '').replace(/[*_`#]+/g, '').replace(/\s+/g, ' ').trim()
  return plain.length > 220 ? `… ${plain.slice(-220).replace(/^\S*\s/, '')}` : plain
}

/**
 * Connects the page to the window that keeps AIRI over the home screen, and gives the chat model the phone tools.
 *
 * CompanionService.kt calls `window.__airiCompanion` when the page moves between the app and that window.
 */
export function useCompanion() {
  if (Capacitor.getPlatform() !== 'android')
    return

  const router = useRouter()
  const startup = useStartupResourcesStore()
  const chat = useChatStore()
  const session = useChatSessionStore()
  const stream = useChatStreamStore()
  const call = useVoiceCallStore()
  const voice = useVoiceStore()
  const wantsToTalk = useDeviceSetting('pocket.companion-talking', false)
  const introduced = useDeviceSetting('pocket.companion-introduced', false)

  useLlmToolsStore().addTools(...createPhoneControlTools(PhoneControl))
  useLlmToolsetPromptsStore().registerToolsetPrompts('phone', [{ id: 'phone', title: 'Phone', content: PHONE_TOOLSET_PROMPT }])

  const say = (text: string, hideAfterMs = 0) => void FloatingCompanion.say({ text, hideAfterMs }).catch(() => {})

  /** The page that was open in the app, to go back to it. */
  let previousPage: string | undefined
  let mode = 0

  async function enter() {
    const current = ++mode
    companionMode.value = true
    document.documentElement.classList.add('airi-companion')
    await router.isReady()
    // The character, her voice and her ears live on the first page.
    if (router.currentRoute.value.path !== '/') {
      previousPage = router.currentRoute.value.fullPath
      await router.replace('/')
    }
    await nextTick()
    // Android shows the drawn girl until the real one is there.
    while (current === mode && !characterShows())
      await new Promise(resolve => setTimeout(resolve, 250))
    if (current !== mode)
      return
    window.dispatchEvent(new Event('resize'))
    // The character needs a moment to draw at the new size.
    await new Promise(resolve => setTimeout(resolve, 400))
    if (current === mode)
      void FloatingCompanion.setReady({ ready: true })
  }

  function leave() {
    mode++
    companionMode.value = false
    document.documentElement.classList.remove('airi-companion')
    // The tools can open her own settings while she is behind, so only a page that was left here comes back.
    if (previousPage && !call.active)
      void router.replace(previousPage)
    previousPage = undefined
    void nextTick(() => window.dispatchEvent(new Event('resize')))
  }

  function characterShows() {
    const model = startup.resources.find(resource => resource.id === 'model')?.status
    return model !== undefined && model !== 'queued' && model !== 'loading' && !!document.querySelector('[data-airi-stage] canvas')
  }

  const sessionTurns = computed(() => chat.activeTurns.filter(turn => turn.sessionId === session.activeSessionId))

  async function startTalking() {
    // The phone's voice helps when the online one is slow, and its engine needs a moment to start.
    prepareDeviceSpeech()
    const failure = await call.start()
    wantsToTalk.value = !failure
    if (failure)
      say(startFailures[failure] ?? 'I cannot listen right now.', BUBBLE_MS)
    else
      say('I am listening.', 2500)
  }

  /** One tap on her. She listens, also when she was talking or using the phone. When she only listens, she stops. */
  function toggleTalk() {
    const speaking = voice.activeTurns.filter(turn => turn.sessionId === session.activeSessionId)
    const busy = speaking.length > 0 || sessionTurns.value.length > 0
    if (speaking.length)
      void voice.interrupt(speaking, 'tap').done.catch(() => {})
    for (const turn of sessionTurns.value)
      void chat.cancelTurn({ sessionId: turn.sessionId, turnId: turn.turnId })
    say('')
    if (!call.active) {
      void startTalking()
    }
    else if (busy) {
      say('I am listening.', 2500)
    }
    else {
      wantsToTalk.value = false
      call.hangUp()
    }
  }

  // Without this a full free limit looks like a girl who is just slow.
  onProviderWait((error, delayMs) => {
    if (companionMode.value)
      say(`${(error as { status?: number }).status === 429 ? 'Your AI key reached its limit for now.' : 'The AI service is busy.'} I try again in ${Math.ceil(delayMs / 1000)} s.`, delayMs + 2000)
  })

  // She understands what was said before the chat model thinks, and the sign shows that at once.
  watch([() => call.active, () => sessionTurns.value.length > 0 || (call.active && voice.state?.phase === 'finalizing')], ([listening, thinking]) => {
    void FloatingCompanion.setTalking({ state: thinking ? 'thinking' : listening ? 'listening' : 'off' }).catch(() => {})
  }, { immediate: true })

  // Her words go above her at most four times a second, because each one crosses into Android.
  let bubbleTimer: ReturnType<typeof setTimeout> | undefined
  let shown = ''
  watch(() => companionMode.value && sessionTurns.value.length ? bubbleText(stream.streamingMessage) : '', (text) => {
    if (!text || text === shown)
      return
    shown = text
    bubbleTimer ??= setTimeout(() => {
      bubbleTimer = undefined
      // The timer starts again with each new text, so the last one stays for its full time.
      say(shown, BUBBLE_MS)
    }, 250)
  })

  // A failed reply shows in the chat, which her window does not have.
  watch(() => session.messages.at(-1), (message) => {
    if (companionMode.value && message?.role === 'error')
      say(`That did not work: ${String(message.content).slice(0, 160)}`, BUBBLE_MS)
  })

  Object.assign(window, { __airiCompanion: { enter, leave, toggleTalk } })

  watch(() => startup.ready, async (ready) => {
    if (!ready)
      return
    const status = await FloatingCompanion.status().catch(() => undefined)
    if (!status)
      return
    // Android closed her in the middle of a talk and started her again, so she listens again.
    if (wantsToTalk.value && status.held && !call.active)
      void startTalking()
    if (!introduced.value && !status.held) {
      introduced.value = true
      if (!status.allowed.overlay || !status.allowed.microphone || !status.allowed.accessibility)
        void router.push(SETUP_PAGE)
    }
  }, { immediate: true })

  // The app starts behind the home screen when Android brought her back. Her window has the page before it can listen.
  void FloatingCompanion.status().then((status) => {
    if (status.held && !companionMode.value)
      void enter()
  }).catch(() => {})
}
