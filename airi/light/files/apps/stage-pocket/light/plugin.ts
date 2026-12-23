import type { Plugin } from 'vite'

import { resolve } from 'node:path'

const stageUI = resolve(import.meta.dirname, '..', '..', '..', 'packages', 'stage-ui', 'src')
const local = (file: string) => resolve(import.meta.dirname, file)

/** Packages of character kinds that this build leaves out. Only Live2D characters stay. */
const packages: [RegExp, string][] = [
  [/^@proj-airi\/stage-ui-three(?:\/|$)/, local('three.ts')],
  [/^@proj-airi\/stage-ui-mmd(?:\/|$)/, local('mmd.ts')],
  [/^@proj-airi\/stage-ui-spine(?:\/|$)/, local('spine.ts')],
  [/^@proj-airi\/stage-ui-tachie(?:\/|$)/, local('tachie.ts')],
]

/** Engines and extras that are loaded from npm. */
const engines: [RegExp, string][] = [
  // Speech recognition on the phone. Its runtime alone is 14 MB, and its models are hundreds of MB more.
  [/^@sherpaw\//, local('sherpaw-engine.ts')],
  // Colors for code blocks. Plain code blocks stay.
  [/^@shikijs\/rehype$/, local('code-colors.ts')],
  // The tool cards use only the normal release build of this engine. Its package also loads three others.
  [/^@jitl\/quickjs-wasmfile-(?:debug-sync|debug-asyncify|release-asyncify)$/, local('unused.ts')],
]

/** Modules of `stage-ui` with a smaller stand-in. The speech engines that run on the phone are by far the largest. */
const modules = new Map([
  ['libs/voice/kws-model.ts', local('kws-model.ts')],
  ['libs/voice/speaker-model.ts', local('speaker-model.ts')],
  ['libs/providers/providers/sherpaw/index.ts', local('sherpaw.ts')],
  ['libs/providers/providers/sherpaw/model-assets.ts', local('sherpaw-model-assets.ts')],
  ['libs/providers/providers/kokoro-local/index.ts', local('nothing.ts')],
  ['libs/providers/providers/local-audio/index.ts', local('nothing.ts')],
  ['libs/providers/providers/prompt-api/index.ts', local('nothing.ts')],
  ['libs/inference/kokoro-runtime.ts', local('kokoro-runtime.ts')],
  ['libs/inference/adapters/background-removal.ts', local('background-removal.ts')],
  ['assets/stickers/index.ts', local('stickers.ts')],
  ['workers/vad/silero-vad-model.ts', local('silero-vad-model.ts')],
].map(([file, replacement]) => [resolve(stageUI, file), replacement]))

const names = /(?:kws-model|speaker-model|sherpaw|model-assets|kokoro-local|kokoro-runtime|local-audio|prompt-api|background-removal|silero-vad-model|stickers)(?:\/index)?(?:\.ts)?$/

/**
 * Leaves out the parts of AIRI that a phone assistant does not need, without a change in each file that imports them.
 * A stand-in exports the same names, so a new import of a missing name fails the build instead of the app.
 */
export function lightBuild(): Plugin {
  return {
    name: 'pocket:light-build',
    enforce: 'pre',
    async resolveId(source, importer, options) {
      for (const [pattern, replacement] of [...packages, ...engines]) {
        if (pattern.test(source))
          return replacement
      }
      if (!importer || !names.test(source))
        return
      const resolved = await this.resolve(source, importer, { ...options, skipSelf: true })
      return resolved ? modules.get(resolved.id) ?? resolved : undefined
    },
  }
}
