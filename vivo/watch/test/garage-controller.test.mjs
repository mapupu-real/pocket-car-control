import test from 'node:test'
import assert from 'node:assert/strict'

import {
  HOLD_STEPS,
  HOLD_STEP_MS,
  SNAPSHOT_STORAGE_KEY,
  createGarageController
} from '../src/lib/garage-controller.mjs'

function createHarness(options = {}) {
  let nowMs = 10000
  let timerSeq = 1
  const timers = new Map()
  const outbound = []
  const store = new Map(Object.entries(options.initialStorage || {}))
  let hapticsCount = 0
  let keepScreenState = false
  let exitCount = 0
  let lastRender = null

  const transport = {
    resumed: 0,
    exited: 0,
    closed: 0,
    sendJson(obj) {
      outbound.push(JSON.parse(JSON.stringify(obj)))
      return outbound.length
    },
    resumeForeground() {
      this.resumed += 1
      return true
    },
    prepareExit() {
      this.exited += 1
    },
    close() {
      this.closed += 1
    },
    isServiceReady() { return true },
    lastError() { return '' }
  }

  const storage = options.throwingStorage
    ? {
        get() { throw new Error('storage corrupted') },
        set() { throw new Error('storage full') }
      }
    : {
        get(key, cb) { cb(store.get(key) || '') },
        set(key, val) { store.set(key, String(val)) }
      }

  const controller = createGarageController({
    transport,
    storage,
    deviceType: options.deviceType || 'watch-square',
    exitApp() { exitCount += 1 },
    haptics: { short() { hapticsCount += 1 } },
    brightness: { setKeepScreenOn(flag) { keepScreenState = flag } },
    onRender(state) { lastRender = state },
    schedule(fn, ms) {
      const id = timerSeq++
      timers.set(id, { due: nowMs + ms, fn })
      return id
    },
    cancelSchedule(id) { timers.delete(id) },
    now: () => nowMs
  })

  function advance(ms) {
    const end = nowMs + ms
    while (true) {
      let pick = null
      let best = Infinity
      for (const [id, item] of timers.entries()) {
        if (item.due <= end && item.due < best) {
          best = item.due
          pick = id
        }
      }
      if (pick === null) break
      const task = timers.get(pick)
      timers.delete(pick)
      nowMs = task.due
      task.fn()
    }
    nowMs = end
  }

  return {
    controller,
    transport,
    outbound,
    store,
    advance,
    getRender: () => lastRender,
    getHapticsCount: () => hapticsCount,
    getKeepScreen: () => keepScreenState,
    getExitCount: () => exitCount
  }
}

test('isolated startup restores cached vehicle reading or survives storage failure without blocking BLE', () => {
  const cachedPayload = JSON.stringify({
    brand: 'DEEPAL_EXTERNAL',
    vehicleName: '深蓝 S07',
    vehicle: {
      totalKm: 512,
      electricKm: 185,
      electricPercent: 82,
      fuelKm: 327,
      fuelPercent: 61,
      motion: '已锁车',
      updatedLabel: '10:24',
      updatedAt: 1700000000000
    }
  })
  const h1 = createHarness({ initialStorage: { [SNAPSHOT_STORAGE_KEY]: cachedPayload } })
  h1.controller.onShow()
  assert.equal(h1.transport.resumed, 1)
  assert.equal(h1.getKeepScreen(), true)
  assert.equal(h1.getRender().vehicleName, '深蓝 S07')
  assert.equal(h1.getRender().heroValue, '512')
  assert.equal(h1.getRender().isCached, true)
  assert.equal(h1.getRender().energyItems.length, 2)
  assert.equal(h1.getRender().roundCarImage, '/common/round-car/suv.png')

  const h2 = createHarness({ throwingStorage: true })
  h2.controller.onShow()
  assert.equal(h2.transport.resumed, 1)
})

test('full handshake, Deepal v4 4-slot direction labels, secondary confirmation, execute, and cancel on hide', () => {
  const h = createHarness()
  h.controller.onShow()
  h.controller.onConnectionChange(true)

  assert.equal(h.outbound.length, 1)
  assert.equal(h.outbound[0].type, 'hello')

  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.6.14',
    protocol: 1,
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    haptics: true,
    features: ['confirm', 'cancel', 'refresh', 'compact_execute_ack']
  })
  assert.equal(h.outbound.length, 2)
  assert.equal(h.outbound[1].type, 'status')

  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'DEEPAL_EXTERNAL',
    brandName: '深蓝汽车',
    vehicleName: '深蓝 S07',
    lockState: 'locked',
    mapped: ['lock', 'window_toggle', 'trunk', 'sentry'],
    available: ['lock', 'window_toggle', 'trunk', 'sentry'],
    controlDirections: {
      lock: 'unlock',
      trunk: 'open',
      sentry: 'close'
    },
    vehicle: {
      totalKm: 460,
      electricKm: 160,
      electricPercent: 75,
      motion: '驻车已锁',
      updatedLabel: '刚刚',
      updatedAt: 1700000100000
    }
  })

  const state = h.getRender()
  assert.equal(state.connectionOnline, true)
  assert.deepEqual(
    state.slots.map(s => s.label),
    ['解锁', '切换车窗', '开后备箱', '关哨兵']
  )
  assert.equal(state.slotRows.length, 2)
  assert.equal(state.slots[0].icon, '/common/images/lock.png')
  assert.equal(state.slots[2].icon, '/common/images/trunk.png')

  h.controller.tapSlot('trunk')
  const prepReq = h.outbound[h.outbound.length - 1]
  assert.equal(prepReq.type, 'prepare')
  assert.equal(prepReq.action, 'trunk')
  assert.equal(prepReq.controlDirection, 'open')

  const token = '123e4567-e89b-12d3-a456-426614174000'
  h.controller.onPhoneMessage({
    v: 1,
    id: prepReq.id,
    type: 'reply',
    status: 'confirm',
    token,
    message: '请确认车周安全后开启后备箱'
  })
  assert.equal(h.getRender().confirmVisible, true)
  assert.equal(h.getRender().confirmTitle, '确认开后备箱？')
  assert.equal(h.getRender().confirmActionLabel, '开后备箱')
  assert.equal(h.getRender().confirmIcon, '/common/images/trunk.png')

  h.controller.confirmExecute()
  const execReq = h.outbound[h.outbound.length - 1]
  assert.equal(execReq.type, 'execute')
  assert.equal(execReq.action, 'trunk')
  assert.equal(execReq.token, token)
  assert.equal(execReq.compactAck, true)

  h.controller.onPhoneMessage({
    v: 1,
    id: execReq.id,
    type: 'execute_ack',
    status: 'triggered',
    message: '指令已发送'
  })
  assert.equal(h.getRender().confirmVisible, false)
  assert.equal(h.getRender().toastText, '指令已发送')
  assert.ok(h.getHapticsCount() >= 2)

  h.controller.tapSlot('lock')
  const lockPrep = h.outbound[h.outbound.length - 1]
  const token2 = '223e4567-e89b-12d3-a456-426614174999'
  h.controller.onPhoneMessage({
    v: 1,
    id: lockPrep.id,
    type: 'reply',
    status: 'confirm',
    token: token2,
    message: '确认解锁车辆'
  })
  assert.equal(h.getRender().confirmVisible, true)

  h.controller.onHide()
  const cancelReq = h.outbound[h.outbound.length - 1]
  assert.equal(cancelReq.type, 'cancel')
  assert.equal(cancelReq.token, token2)
  assert.equal(h.transport.exited, 1)
  assert.equal(h.getKeepScreen(), false)
})

test('syncs phone theme (ridge night / day), two-page bandDisplay, stateless tapActions, live config push, long-press hold, and auto-exit', () => {
  const h = createHarness({ deviceType: 'watch-square' })
  h.controller.onShow()
  h.controller.onConnectionChange(true)

  // Phone replies with Ridge Night ("山脊营地 · 夜景"), single-page bandDisplay, autoExitSeconds: 33
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[0].id,
    type: 'hello-reply',
    phoneApp: '0.6.28',
    protocol: 1,
    brand: 'CHERY_EXTERNAL',
    brandName: '奇瑞汽车',
    haptics: true,
    trigger: 'dialog',
    autoExitSeconds: 33,
    theme: {
      themeId: 'ridge',
      mode: 'fixed',
      variant: 'night',
      dayStartMinute: 360,
      nightStartMinute: 1080
    },
    bandDisplay: { twoPage: false, revision: 2 },
    features: ['confirm', 'cancel', 'refresh', 'theme_v1', 'band_display', 'compact_execute_ack']
  })

  assert.equal(h.getRender().themeArt, '/common/themes/rect/ridge-night.jpg')
  assert.equal(h.getRender().themeDay, false)
  assert.equal(h.getRender().autoExitSeconds, 33)
  assert.equal(h.getRender().useTwoPage, false)

  // Status reply includes engine, sunroof, and stateless tap trunk (tapActions from PR #169)
  h.controller.onPhoneMessage({
    v: 1,
    id: h.outbound[1].id,
    type: 'reply',
    status: 'ready',
    brand: 'CHERY_EXTERNAL',
    brandName: '奇瑞汽车',
    vehicleName: '风云 T9',
    mapped: ['lock', 'engine', 'sunroof', 'trunk'],
    available: ['lock', 'engine', 'sunroof', 'trunk'],
    tapActions: ['trunk'],
    controlDirections: {
      lock: 'lock',
      engine: 'open',
      sunroof: 'close'
    },
    theme: {
      themeId: 'ridge',
      mode: 'fixed',
      variant: 'day',
      dayStartMinute: 360,
      nightStartMinute: 1080
    },
    vehicle: {
      totalKm: 1120,
      electricKm: 120,
      electricPercent: 88,
      fuelKm: 1000,
      fuelPercent: 90,
      motion: '车窗未关',
      updatedLabel: '22:43',
      updatedAt: 1700000200000
    }
  })

  const dayState = h.getRender()
  assert.equal(dayState.themeDay, true)
  assert.equal(dayState.themeArt, '/common/themes/rect/ridge-day.jpg')
  assert.equal(dayState.heroCompact, true)
  assert.deepEqual(dayState.slots.map(s => s.label), ['上锁', '开发动机', '关天窗', '后备箱'])
  assert.equal(dayState.slots[1].icon, '/common/day-icons/lynk-engine.png')
  assert.equal(dayState.slots[2].icon, '/common/day-icons/lynk-sunroof.png')

  // Live config push switches trigger mode to long_press
  h.controller.onPhoneMessage({
    v: 1,
    type: 'config',
    trigger: 'long_press',
    haptics: true
  })
  assert.equal(h.getRender().longPressEnabled, true)

  // Short tap in long_press mode prompts user to long-press
  h.controller.tapSlot('trunk')
  assert.equal(h.getRender().toastText, '请长按按钮触发车控')

  // Long-press hold completes and auto-executes upon confirm token without modal
  const beforeCount = h.outbound.length
  h.controller.holdStart('trunk')
  assert.equal(h.getRender().holdingAction, 'trunk')
  h.advance(HOLD_STEP_MS * HOLD_STEPS + 10)
  assert.equal(h.getRender().holdingAction, '')
  assert.equal(h.outbound.length, beforeCount + 1)
  const autoPrep = h.outbound[h.outbound.length - 1]
  assert.equal(autoPrep.type, 'prepare')
  assert.equal(autoPrep.action, 'trunk')

  const autoToken = '333e4567-e89b-12d3-a456-426614174111'
  h.controller.onPhoneMessage({
    v: 1,
    id: autoPrep.id,
    type: 'reply',
    status: 'confirm',
    token: autoToken
  })
  assert.equal(h.getRender().confirmVisible, false, 'long-press should execute directly without modal')
  const autoExec = h.outbound[h.outbound.length - 1]
  assert.equal(autoExec.type, 'execute')
  assert.equal(autoExec.token, autoToken)

  // Session reset re-sends hello cleanly
  h.controller.onSessionReset()
  assert.equal(h.outbound[h.outbound.length - 1].type, 'hello')

  // Auto-exit fires after 33s hidden
  h.controller.onHide()
  h.advance(32000)
  assert.equal(h.getExitCount(), 0)
  h.advance(1500)
  assert.equal(h.getExitCount(), 1)
})
