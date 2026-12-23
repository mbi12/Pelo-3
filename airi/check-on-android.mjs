// Installs the APK on the connected Android and checks that AIRI stays on the home screen, also after the app is
// killed, after its page freezes and after a restart. The result is one GitHub annotation, because GitHub keeps only a
// few. The details are in report.txt and in the pictures.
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
const summary = []
const details = []

function report(ok, title, text) {
  failed ||= !ok
  const line = `${ok ? 'OK' : 'FAILED'} - ${title}`
  summary.push(line)
  details.push(`${line}\n${text || ''}`)
  console.log(line)
}

function photo(name) {
  const png = execFileSync('adb', ['exec-out', 'screencap', '-p'], { maxBuffer: 1 << 28 })
  writeFileSync(`${name}.png`, png)
}

const pid = () => shell(`pidof ${APP}`)
/** A window of the app over other apps, with its visibility and size. */
const herWindow = (title = 'AIRI') => {
  const windows = shell('dumpsys window windows').split(/(?=\n\s*Window #\d+)/)
  return windows.find(text => text.slice(0, 200).includes(` ${title}}`))
}
const frame = title => herWindow(title)?.match(/(?:mFrame|\bframe)=\[(\d+),(\d+)\]\[(\d+),(\d+)\]/)?.slice(1).map(Number)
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
// The WebView of the Android 10 emulator is from 2019 and cannot run the page. There only the drawn girl shows.
let oldEngine = false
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
    return herWindow() && pid() && !front().includes(APP) && (oldEngine || (last.held && last.companion && last.canvas?.[0] > 100))
  }, seconds)
  // She replaces the drawn girl when she is ready.
  await sleep(12)
  photo(title.replaceAll(' ', '-'))
  report(!!ok, title, `${JSON.stringify(last)}\nwindow: ${frame() ?? 'none'}\nin front: ${front()}\nprocess: ${pid()}`)
  return ok
}

/** She can hear on the home screen: the page gets the microphone, and Android does not mute it for the service. */
async function hears(title) {
  const track = await page(`(async () => { const s = await navigator.mediaDevices.getUserMedia({ audio: true }); const t = s.getAudioTracks()[0]; await new Promise(r => setTimeout(r, 1500)); const x = t.readyState + (t.muted ? ' muted' : ''); t.stop(); return x })()`).catch(String)
  const service = shell(`dumpsys activity services ${APP}/.CompanionService`)
  const type = Number.parseInt(service.match(/types=(?:0x)?([0-9a-f]+)/i)?.[1] ?? '0', 16)
  const allowed = service.match(/allowWhileInUsePermissionInFgs=(\w+)/)?.[1]
  report(track === 'live' && (!type || (type & 0x80) !== 0) && allowed !== 'false', title, `track ${track}, service type 0x${type.toString(16)}, allowed ${allowed}\n${service.split('\n').filter(line => /isForeground|WhileInUse/i.test(line)).join('\n')}`)
}

// Lets the test end the app the way that Android does.
// A fresh emulator can still drop the connection or refuse the install for a while.
for (let attempt = 1; ; attempt++) {
  try {
    adb('root')
    await sleep(4)
    adb('wait-for-device')
    adb('install', '-r', process.argv[2])
    break
  }
  catch (error) {
    if (attempt === 6)
      throw error
    await sleep(15)
  }
}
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
const engine = Number(shell('dumpsys package com.google.android.webview com.android.webview | grep -m1 versionName').match(/versionName=(\d+)/)?.[1] ?? 0)
oldEngine = engine > 0 && engine < 90
report(!!opened || oldEngine, 'the app opens and draws her', `WebView ${engine} ${JSON.stringify(await state())}`)

shell('input keyevent HOME')
await onHomeScreen('she moves to the home screen', 60)

await hears('she hears on the home screen')

const dp = Number(shell('wm density').match(/\d+/g).at(-1)) / 160
const CONTROLS = 'AIRI controls'
const middle = () => { const [l, t, r, b] = frame() ?? [0, 0, 0, 0]; return `${Math.round((l + r) / 2)} ${Math.round((t + b) / 2)}` }
const height = () => { const f = frame(); return f ? f[3] - f[1] : 0 }

/** One tap on her opens her controls. Then the finger moves on a slider: row 0 is her size, row 1 her opacity. */
async function slide(row, from, to) {
  if (!frame(CONTROLS))
    shell(`input tap ${middle()}`)
  const box = await until(() => frame(CONTROLS), 15)
  if (!box)
    return false
  const x = share => Math.round(box[0] + 92 * dp + share * (box[2] - box[0] - 122 * dp))
  const y = Math.round(box[1] + (34 + 44 * row) * dp)
  shell(`input swipe ${x(from)} ${y} ${x(to)} ${y} 1200`)
  await sleep(3)
  return true
}

const firstHeight = height()
const opensControls = await slide(0, 0.4, 0)
const smallHeight = height()
photo('smallest')
await sleep(10)
const closed = !frame(CONTROLS)
await slide(0, 0, 1)
const largeHeight = height()
photo('largest')
report(opensControls && closed && smallHeight > 0 && smallHeight < firstHeight && largeHeight > firstHeight, 'one tap opens her controls, and she gets smaller and larger', `height ${firstHeight} -> ${smallHeight} -> ${largeHeight}, controls close by themselves: ${closed}`)
await sleep(10)

if (!oldEngine) {
  await page(`(() => { const c = window.__airiCompanion; const toggle = c.toggleTalk; window.talks = 0; c.toggleTalk = () => { window.talks++; toggle() } })()`).catch(() => {})
  // Each tap is a process of its own, so two of them do not always come fast enough.
  const talks = await until(async () => {
    const at = middle()
    shell(`input tap ${at} & sleep 0.12; input tap ${at}; wait`)
    await sleep(1)
    return page('window.talks').catch(() => 0)
  }, 60)
  await sleep(1)
  photo('two-taps')
  report(talks > 0, 'two taps start listening', `reached her ${talks} times`)
  await page(`Capacitor.Plugins.FloatingCompanion.say({ text: '' }).then(() => Capacitor.Plugins.FloatingCompanion.setTalking({ state: 'listening' }))`).catch(() => {})
  await sleep(2)
  photo('listening')
  await page(`Capacitor.Plugins.FloatingCompanion.setTalking({ state: 'off' })`).catch(() => {})
  await sleep(9)
}

// Phone control, through the same plugin that the tools use.
const phone = expression => page(`(async () => { const P = Capacitor.Plugins.PhoneControl; return JSON.stringify(await (async () => { ${expression} })()) })()`, 40).catch(String)
await page('window.stillTheSamePage = true').catch(() => {})

// She is at her largest now and covers the point where this swipe starts. It must reach the home screen, not drag her.
const place = String(frame())
const swiped = await phone(`const l = async () => (await P.readScreen({ settle: true })).elements.map(x => x.label).join('|'); const a = await l(); await P.scroll({ direction: 'down' }); await new Promise(r => setTimeout(r, 1500)); return { before: a, after: await l() }`)
photo('swipe-through-her')
const labels = (() => { try { return JSON.parse(swiped) } catch { return {} } })()
report(String(frame()) === place && !!labels.after && labels.before !== labels.after, 'her own touches go through her', `${place} -> ${frame()}\n${swiped.slice(0, 1200)}\n${shell('logcat -d | grep -E "InputDispatcher|AiriCompanion" | tail -12')}`)
shell('input keyevent HOME')
await sleep(2)

await slide(0, 1, 0.4)
const chosenHeight = height()
await sleep(9)
details.push(`the same swipe beside her: ${await phone(`await P.scroll({ direction: 'down' }); await new Promise(r => setTimeout(r, 1500)); return (await P.readScreen({ settle: true })).elements.map(x => x.label).join('|').slice(0, 300)`)}\n${shell('logcat -d | grep -E "InputDispatcher|AiriCompanion" | tail -4')}`)
photo('swipe-beside-her')
shell('input keyevent HOME')
await sleep(2)
await slide(1, 1, 0.2)
photo('faint')
await slide(1, 0.2, 1)
await sleep(9)
const opening = await phone(`const a = Date.now(); await P.openSettings({ page: 'main' }); return { openMs: Date.now() - a }`)
const settings = await phone(`const a = Date.now(); const s = await P.readScreen({ settle: true }); return { readMs: Date.now() - a, ...s }`)
report(/"elements":\[\{/.test(settings), 'she opens an app and reads the screen', `${opening}\n${settings.slice(0, 1200)}`)
const tapped = await phone(`const s = await P.readScreen({ settle: true }); const e = s.elements.find(x => x.kind === 'button' && /network|internet/i.test(x.label)); await P.tap({ index: e.index, long: false }); const n = await P.readScreen({ settle: true }); return { tapped: e, now: n.elements.map(x => x.label).slice(0, 12) }`)
report(/"now":\[/.test(tapped), 'she taps a button', tapped.slice(0, 1200))
photo('settings')
report(!!herWindow(), 'she stays over other apps', front())
const asked = phone(`return await P.confirm({ text: 'Send the message?' })`)
const box = await until(() => frame('AIRI question'), 30)
await sleep(2)
photo('question')
if (box)
  shell(`input tap ${Math.round(box[2] - 62 * dp)} ${Math.round(box[3] - 46 * dp)}`)
report(/true/.test(await asked), 'she asks before she sends, and Yes allows it', `question at ${box}\n${await asked}`)

// The Android settings hide every window over other apps, so she must show over an ordinary app.
const other = await phone(`const { apps } = await P.listApps(); const app = ['Contacts', 'Clock', 'Phone', 'Calendar'].map(n => apps.find(a => a.name === n)).find(Boolean); await P.openApp(app); const s = await P.readScreen({ settle: true }); return { app: app.name, front: s.app, labels: s.elements.map(x => x.label).slice(0, 12) }`)
await sleep(5)
photo('over-another-app')
report(/"front":"[^"]/.test(other) && !!herWindow(), 'she opens another app and shows over it', other.slice(0, 800))
const same = oldEngine || await page('window.stillTheSamePage === true').catch(String)
report(same === true, 'opening apps does not restart her', String(same))

shell('input keyevent HOME')
await sleep(3)
const before = pid()
shell(`am start -W -n ${APP}/.MainActivity`)
await sleep(8)
const inApp = await state()
photo('back-in-app')
report(oldEngine || inApp.held === false && !inApp.companion && inApp.canvas?.[0] > 100, 'she goes back into the app', JSON.stringify(inApp))
shell('input keyevent HOME')
await onHomeScreen('she moves out again', 40)

// What a swipe in the list of recent apps does.
const task = shell('dumpsys activity activities').match(new RegExp(`ActivityRecord\\{\\S+ u0 ${APP}/\\.MainActivity\\}? t(\\d+)`))?.[1]
const removed = shell(`am stack remove ${task}`)
await sleep(8)
await onHomeScreen('she comes back after a swipe in the recent apps', 90)
details.push(`task ${task} ${removed}`)

shell(`kill -9 ${pid()}`)
await sleep(2)
await onHomeScreen('she comes back after the app is killed', 150)
await hears('she hears after the app is killed')
report(pid() !== before, 'the app really was killed', `${before} -> ${pid()}`)

if (!oldEngine) {
  await page('setTimeout(() => { for (;;); }, 100); 1').catch(() => {})
  await sleep(20)
  const frozen = (await state()).problem
  report(!!frozen, 'the page really was frozen', String(frozen))
  await onHomeScreen('she comes back after a freeze', 180)
}

const log = adb('logcat', '-d')
// Not `adb reboot`, which skips the shutdown where Android saves permissions.
shell('svc power reboot')
await sleep(15)
adb('wait-for-device')
await until(() => shell('getprop sys.boot_completed') === '1', 180)
await sleep(15)
shell('input keyevent 82; wm dismiss-keyguard; input keyevent HOME')
await onHomeScreen('she comes back after the phone restarts', 180)

await hears('she hears after the phone restarts')
report(chosenHeight > 0 && Math.abs(height() - chosenHeight) < 4, 'she keeps her size after the restart', `${chosenHeight} -> ${height()}`)

const logAfterRestart = adb('logcat', '-d')
writeFileSync('logcat.txt', `${log}\n--- after the restart ---\n${logAfterRestart}`)
const lines = `${log}\n${logAfterRestart}`.split('\n')
const crashes = lines.filter(line => /FATAL EXCEPTION|AndroidRuntime.*(?:Exception|Error|at ai\.moeru)|ANR in ai\.moeru/.test(line))
report(!crashes.length, 'no crash in the app', crashes.slice(0, 40).join('\n'))

const about = text => text.split('\n').filter(line => /AiriCompanion|Capacitor\/Console.*rror|ActivityManager.*ai\.moeru|ActivityTaskManager.*ai\.moeru/.test(line)).map(line => line.slice(0, 300))
writeFileSync('report.txt', [...details, '--- log ---', ...about(log).slice(0, 80), '--- log after the restart ---', shell(`appops get ${APP} SYSTEM_ALERT_WINDOW`), ...about(logAfterRestart).slice(0, 60)].join('\n'))
console.log(`::${failed ? 'error' : 'notice'} title=AIRI on Android, WebView ${engine}::${clean(summary.join('\n'))}`)
process.exit(failed ? 1 : 0)
