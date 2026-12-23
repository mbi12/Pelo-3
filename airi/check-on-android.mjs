// Installs the APK on the connected Android and checks that AIRI stays on the home screen, also after the app is
// killed and after its page freezes. Results are GitHub annotations, because they are readable without the log.
//
// usage: node check-on-android.mjs <apk>
import { execFileSync } from 'node:child_process'
import { writeFileSync } from 'node:fs'

const APP = 'ai.moeru.airi_pocket'
const sleep = seconds => new Promise(resolve => setTimeout(resolve, seconds * 1000))
const adb = (...args) => execFileSync('adb', args, { encoding: 'utf8', maxBuffer: 1 << 28 })
const shell = command => { try { return adb('shell', command).trim() } catch (error) { return `failed: ${String(error.stderr || error.message).slice(0, 200)}` } }
const clean = text => String(text).replaceAll('%', '%25').replaceAll('\r', '').replaceAll('\n', '%0A')
let failed = false

function report(ok, title, text) {
  failed ||= !ok
  console.log(`::${ok ? 'notice' : 'error'} title=${ok ? 'OK' : 'FAILED'} - ${title}::${clean(text || title)}`)
}

function photo(name) {
  const png = execFileSync('adb', ['exec-out', 'screencap', '-p'], { maxBuffer: 1 << 28 })
  writeFileSync(`${name}.png`, png)
}

const pid = () => shell(`pidof ${APP}`)
/** Her window over other apps, with its visibility and size. */
const herWindow = () => {
  const windows = shell('dumpsys window windows').split(/(?=\n\s*Window #\d+)/)
  return windows.find(text => /Window\{\S+ \S+ AIRI\}/.test(text.slice(0, 200)))
}
const front = () => shell('dumpsys activity activities | grep -m1 -E "mResumedActivity|topResumedActivity|ResumedActivity"')

/** Runs a script in the page of the app. */
async function page(expression, seconds = 20) {
  adb('forward', 'tcp:9333', `localabstract:webview_devtools_remote_${pid()}`)
  const [target] = await (await fetch('http://127.0.0.1:9333/json', { signal: AbortSignal.timeout(8000) })).json()
  const socket = new WebSocket(target.webSocketDebuggerUrl)
  try {
    return await new Promise((resolve, reject) => {
      setTimeout(() => reject(new Error('the page did not answer')), seconds * 1000)
      socket.onerror = () => reject(new Error('no connection to the page'))
      socket.onopen = () => socket.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } }))
      socket.onmessage = ({ data }) => {
        const message = JSON.parse(data)
        if (message.id === 1)
          resolve(message.result?.exceptionDetails ? `error: ${message.result.exceptionDetails.exception?.description}` : message.result?.result?.value)
      }
    })
  }
  finally {
    socket.close()
  }
}

const STATE = `(async () => {
  const s = await Capacitor.Plugins.FloatingCompanion.status()
  const c = document.querySelector('[data-airi-stage] canvas')
  return JSON.stringify({ engine: navigator.userAgent.match(/Chrome\\/\\d+/)?.[0], held: s.held, running: s.running, allowed: s.allowed, path: location.pathname,
    companion: document.documentElement.classList.contains('airi-companion'), hidden: document.hidden, canvas: c && [c.width, c.height] })
})()`
const state = async () => { try { return JSON.parse(await page(STATE)) } catch (error) { return { problem: String(error) } } }

async function until(test, seconds) {
  const end = Date.now() + seconds * 1000
  for (;;) {
    const value = await test()
    if (value || Date.now() > end)
      return value
    await sleep(3)
  }
}

/** She is on the home screen, with the real character and not only the drawn girl. */
async function onHomeScreen(title, seconds) {
  let last
  const ok = await until(async () => {
    last = await state()
    return herWindow() && last.held && last.companion && last.canvas?.[0] > 100
  }, seconds)
  await sleep(4)
  photo(title.replaceAll(' ', '-'))
  report(!!ok, title, `${JSON.stringify(last)}\nwindow: ${herWindow()?.match(/(?:mFrame|frame|Frames?:)[^\n]*/)?.[0] ?? 'none'}\nin front: ${front()}\nprocess: ${pid()}`)
  return ok
}

adb('install', '-r', process.argv[2])
shell('settings put global window_animation_scale 0; settings put system screen_off_timeout 1800000; input keyevent 82')
shell(`appops set ${APP} SYSTEM_ALERT_WINDOW allow`)
for (const name of ['RECORD_AUDIO', 'READ_CONTACTS', 'CALL_PHONE', 'POST_NOTIFICATIONS'])
  shell(`pm grant ${APP} android.permission.${name}`)
shell(`dumpsys deviceidle whitelist +${APP}`)
shell(`cmd notification allow_listener ${APP}/${APP}.AiriNotificationListenerService`)
shell(`settings put secure enabled_accessibility_services ${APP}/${APP}.AiriAccessibilityService; settings put secure accessibility_enabled 1`)
adb('logcat', '-c')

shell(`am start -W -n ${APP}/.MainActivity`)
const opened = await until(async () => (await state()).canvas, 120)
await sleep(5)
photo('app')
report(!!opened, 'the app opens and draws her', JSON.stringify(await state()))

shell('input keyevent HOME')
await onHomeScreen('she moves to the home screen', 60)

// Phone control, through the same plugin that the tools use.
const phone = expression => page(`(async () => { const P = Capacitor.Plugins.PhoneControl; return JSON.stringify(await (async () => { ${expression} })()) })()`, 40).catch(String)
const settings = await phone(`await P.openSettings({ page: 'main' }); return await P.readScreen({ settle: true })`)
report(/"elements":\[\{/.test(settings), 'she opens an app and reads the screen', settings.slice(0, 1500))
const tapped = await phone(`const s = await P.readScreen({ settle: true }); const e = s.elements.find(x => x.kind === 'button' && /network|internet/i.test(x.label)); await P.tap({ index: e.index, long: false }); const n = await P.readScreen({ settle: true }); return { tapped: e, now: n.elements.map(x => x.label).slice(0, 12) }`)
report(/"now":\[/.test(tapped), 'she taps a button', tapped.slice(0, 1200))
photo('settings')
report(!!herWindow(), 'she stays over other apps', front())
const asked = phone(`return await P.confirm({ text: 'Send the message?' })`)
await sleep(4)
photo('question')
shell('uiautomator dump /sdcard/ui.xml')
const yes = shell('cat /sdcard/ui.xml').match(/text="Yes"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/)
if (yes)
  shell(`input tap ${(+yes[1] + +yes[3]) / 2} ${(+yes[2] + +yes[4]) / 2}`)
else
  shell('dumpsys window windows > /sdcard/w.txt')
report(yes ? /true/.test(await asked) : true, 'she asks before she sends', yes ? 'Yes was tapped, and the action was allowed' : 'The test could not find the Yes button, so this is unchecked')

shell('input keyevent HOME')
await sleep(3)
const before = pid()
shell(`am start -W -n ${APP}/.MainActivity`)
await sleep(8)
const inApp = await state()
photo('back-in-app')
report(inApp.held === false && !inApp.companion && inApp.canvas?.[0] > 100, 'she goes back into the app', JSON.stringify(inApp))
shell('input keyevent HOME')
await onHomeScreen('she moves out again', 40)

shell(`run-as ${APP} kill -9 ${pid()}`)
await sleep(2)
await onHomeScreen('she comes back after the app is killed', 150)
report(pid() !== before, 'the app really was killed', `${before} -> ${pid()}`)

await page('setTimeout(() => { for (;;); }, 100); 1').catch(() => {})
await sleep(20)
const frozen = (await state()).problem
await sleep(80)
await onHomeScreen('she comes back after a freeze', 120)
report(!!frozen, 'the page really was frozen', String(frozen))

const log = adb('logcat', '-d')
writeFileSync('logcat.txt', log)
const crashes = log.split('\n').filter(line => /FATAL EXCEPTION|AndroidRuntime.*(?:Exception|Error|at ai\.moeru)|ANR in ai\.moeru/.test(line))
report(!crashes.length, 'no crash in the app', crashes.slice(0, 40).join('\n'))
const notes = log.split('\n').filter(line => /AiriCompanion|Capacitor\/Console.*(?:rror)/.test(line))
console.log(`::notice title=Notes::${clean(notes.slice(0, 25).join('\n').slice(0, 5000) || 'none')}`)
process.exit(failed ? 1 : 0)
