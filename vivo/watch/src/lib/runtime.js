// Single native binding layer for BlueOS watch modules.
// All protocol, chunking, and UI controller decisions live in pure .mjs files for Node unit testing.

import bluetooth from '@blueos.bluetooth.ble'
import storage from '@blueos.storage.storage'
import vibrator from '@blueos.hardware.vibrator.vibrator'
import brightness from '@blueos.hardware.display.brightness'
import { createBleMailboxServer } from './ble-server-core.mjs'
import { createGarageController } from './garage-controller.mjs'

export function checkRuntimeCapabilities() {
  const missing = []
  if (typeof Uint8Array === 'undefined') missing.push('Uint8Array')
  if (typeof ArrayBuffer === 'undefined') missing.push('ArrayBuffer')
  if (typeof setTimeout !== 'function') missing.push('setTimeout')
  if (typeof clearTimeout !== 'function') missing.push('clearTimeout')
  if (typeof Object.assign !== 'function') missing.push('Object.assign')
  return missing
}

const storageAdapter = {
  get: function (key, callback) {
    if (!storage || typeof storage.get !== 'function') return
    storage.get({
      key: key,
      default: '',
      success: function (data) {
        callback(typeof data === 'string' ? data : '')
      },
      fail: function () {}
    })
  },
  set: function (key, value) {
    if (!storage || typeof storage.set !== 'function') return
    storage.set({
      key: key,
      value: String(value),
      success: function () {},
      fail: function () {}
    })
  }
}

const hapticsAdapter = {
  short: function () {
    if (!vibrator || typeof vibrator.vibrate !== 'function') return
    vibrator.vibrate({ mode: 'short' })
  }
}

const brightnessAdapter = {
  setKeepScreenOn: function (keepOn) {
    if (!brightness || typeof brightness.setKeepScreenOn !== 'function') return
    brightness.setKeepScreenOn({ keepScreenOn: !!keepOn })
  }
}

export function createWatchAppSession(onRender, hostHooks) {
  let controller = null
  const missing = checkRuntimeCapabilities()
  const hooks = hostHooks || {}

  const bleServer = createBleMailboxServer({
    ble: bluetooth,
    hooks: {
      onMessage: function (text) {
        if (controller) controller.onPhoneMessage(text)
      },
      onConnectionChange: function (isOnline) {
        if (controller) controller.onConnectionChange(isOnline)
      },
      onSessionReset: function () {
        if (controller) controller.onSessionReset()
      }
    }
  })

  controller = createGarageController({
    transport: bleServer,
    storage: storageAdapter,
    haptics: hapticsAdapter,
    brightness: brightnessAdapter,
    deviceType: typeof hooks.deviceType === 'string' ? hooks.deviceType : 'watch-square',
    exitApp: typeof hooks.exitApp === 'function' ? hooks.exitApp : null,
    onRender: function (state) {
      if (missing.length > 0 && !state.connectionOnline) {
        state.updatedText = '缺少: ' + missing.join(', ')
      }
      onRender(state)
    }
  })

  bleServer.start()
  return controller
}
