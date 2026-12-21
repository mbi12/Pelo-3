<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()

function openProviders() {
  router.push('/settings/providers')
}
</script>

<template>
  <div class="mx-auto max-w-xl flex flex-col gap-4 p-6">
    <h1 class="text-xl font-semibold">
      No Login Required
    </h1>
    <p class="text-sm opacity-80">
      All account logins have been removed from this app. You can connect any free or custom API directly (such as OpenRouter free models, Groq, Google AI Studio / Gemini, Ollama, or any OpenAI-compatible endpoint).
    </p>
    <div>
      <button
        type="button"
        class="rounded-lg bg-primary-500 px-4 py-2 text-sm text-white font-medium hover:bg-primary-600"
        @click="openProviders"
      >
        Configure API Provider
      </button>
    </div>
  </div>
</template>

<route lang="yaml">
meta:
  layout: settings
  titleKey: settings.pages.account.title
  subtitleKey: settings.title
  descriptionKey: settings.pages.account.description
  icon: i-solar:user-circle-bold-duotone
  settingsEntry: false
  order: 0
  stageTransition:
    name: slide
</route>
