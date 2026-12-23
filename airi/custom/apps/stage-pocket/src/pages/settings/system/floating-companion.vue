<script setup lang="ts">
import { ref } from 'vue'
import { FloatingCompanion } from '../../modules/floating-companion'
const status = ref('')
const busy = ref(false)
async function allowOverlay() { busy.value = true; try { await FloatingCompanion.requestOverlayPermission(); status.value = 'Enable “Display over other apps” for AIRI in Android settings, then return here.' } catch { status.value = 'This feature is available in the Android app only.' } finally { busy.value = false } }
async function start() { busy.value = true; try { const p = await FloatingCompanion.checkOverlayPermission(); if (!p.granted) { status.value = 'Overlay permission is needed first.'; return }; await FloatingCompanion.start(); status.value = 'Floating companion started. Drag to move, tap to open AIRI, long-press to hide.' } catch (e) { status.value = String(e) } finally { busy.value = false } }
async function stop() { busy.value = true; try { await FloatingCompanion.stop(); status.value = 'Floating companion stopped.' } catch { status.value = 'This feature is available in the Android app only.' } finally { busy.value = false } }
</script>
<template>
  <section class="p-5 flex flex-col gap-4">
    <h2 class="text-xl font-semibold">Floating companion</h2>
    <p class="opacity-70">Show a movable animated chibi companion over other apps. Tap her to open AIRI and start a voice/chat session from the app. Android overlay permission is required. On Huawei P40, allow AIRI to run in the background if EMUI stops it.</p>
    <button class="rounded-xl p-3 border" :disabled="busy" @click="allowOverlay">Allow screen overlay</button>
    <button class="rounded-xl p-3 border" :disabled="busy" @click="start">Show floating AIRI</button>
    <button class="rounded-xl p-3 border" :disabled="busy" @click="stop">Hide floating AIRI</button>
    <p v-if="status" role="status" class="text-sm opacity-80">{{ status }}</p>
    <p class="text-xs opacity-60">The overlay draws a simple animated anime-style chibi girl natively. It is not a full Live2D model. The overlay tap opens the app; voice capture and Gemini chat run inside AIRI and require your configured provider and microphone permission.</p>
  </section>
</template>
<route lang="yaml">
meta:
  layout: settings
  title: Floating companion
  settingsEntry: true
  order: 11
  stageTransition:
    name: slide
</route>
