import { MAILBOX_UUID, SERVICE_UUID, createWatchMailbox } from './frames.mjs'

export const CCCD_UUID = '00002902-0000-1000-8000-00805f9b34fb'
export const HEALTH_INTERVAL_MS = 3000
export const READVERTISE_AFTER_MS = 6000
export const REOPEN_AFTER_MS = 10000
export const DISCONNECT_READVERTISE_MS = 400
export const PEER_SILENCE_DISCONNECT_MS = 18000

// PROPERTY_READ = 4, PROPERTY_WRITE = 5 in BlueOS @blueos.bluetooth.ble
export const MAILBOX_PROPERTIES = [4, 5]

export const ADVERTISE_SETTING = {
  interval: 160,
  txPower: -7,
  connectable: true
}

function toExactArrayBuffer(u8) {
  const bytes = u8 instanceof Uint8Array ? u8 : new Uint8Array(u8)
  const copy = new Uint8Array(bytes.length)
  for (let i = 0; i < bytes.length; i++) copy[i] = bytes[i]
  return copy.buffer
}

function describeError(err) {
  if (err && typeof err.message === 'string' && err.message) return err.message
  return String(err)
}

function parseConnectionState(evt) {
  if (!evt || typeof evt !== 'object') return -1
  if (typeof evt.state === 'number') return evt.state
  if (typeof evt.transId === 'number') return evt.transId
  if (typeof evt.status === 'number') return evt.status
  if (typeof evt.connected === 'boolean') return evt.connected ? 2 : 0
  return -1
}

export function createBleMailboxServer(options) {
  const cfg = options || {}
  const ble = cfg.ble
  const hooks = cfg.hooks || {}
  const schedule = cfg.schedule || function (fn, ms) {
    return typeof setTimeout === 'function' ? setTimeout(fn, ms) : null
  }
  const cancelSchedule = cfg.cancelSchedule || function (handle) {
    if (handle !== null && handle !== undefined && typeof clearTimeout === 'function') clearTimeout(handle)
  }
  const clock = cfg.now || function () { return Date.now() }
  const mailbox = createWatchMailbox(cfg.maxQueue || 16)

  let running = false
  let server = null
  let serviceReady = false
  let connected = false
  let connectedDeviceId = ''
  let lastOpenAttemptMs = 0
  let lastAdvertiseMs = 0
  let lastClientActivityMs = 0
  let watchdogTimer = null
  let readvertiseTimer = null
  let stage = 'stopped'
  let lastError = ''

  function emitState() {
    if (typeof hooks.onState === 'function') {
      hooks.onState({
        running,
        serviceReady,
        connected,
        stage,
        lastError,
        pendingOutbound: mailbox.pendingCount()
      })
    }
  }

  function requestAdvertising() {
    if (!running || !server || !serviceReady || connected) return
    try {
      const marker = new Uint8Array([0x50, 0x43, 0x43, 0x01])
      server.startAdvertising(
        ADVERTISE_SETTING,
        {
          serviceUuids: [SERVICE_UUID],
          serviceData: [{ serviceUuid: SERVICE_UUID, serviceValue: toExactArrayBuffer(marker) }]
        }
      )
      lastAdvertiseMs = clock()
      stage = 'advertising'
      lastError = ''
    } catch (err) {
      lastError = '广播请求异常: ' + describeError(err)
    }
    emitState()
  }

  function markConnected(deviceId) {
    lastClientActivityMs = clock()
    if (deviceId) connectedDeviceId = deviceId
    if (connected) return false
    connected = true
    stage = 'connected'
    lastError = ''
    cancelSchedule(readvertiseTimer)
    readvertiseTimer = null
    if (server) {
      try { server.stopAdvertising() } catch (_e) {}
    }
    if (typeof hooks.onConnectionChange === 'function') {
      try { hooks.onConnectionChange(true) } catch (_e) {}
    }
    emitState()
    return true
  }

  function markDisconnected(scheduleReadvertise) {
    const wasConnected = connected
    connected = false
    connectedDeviceId = ''
    lastClientActivityMs = 0
    mailbox.resetSession()
    stage = serviceReady ? 'advertising' : 'disconnected'
    if (wasConnected && typeof hooks.onConnectionChange === 'function') {
      try { hooks.onConnectionChange(false) } catch (_e) {}
    }
    emitState()
    if (scheduleReadvertise && running && serviceReady) {
      cancelSchedule(readvertiseTimer)
      readvertiseTimer = schedule(function () {
        readvertiseTimer = null
        requestAdvertising()
      }, DISCONNECT_READVERTISE_MS)
    }
  }

  function teardownNativeServer() {
    cancelSchedule(readvertiseTimer)
    readvertiseTimer = null
    if (!server) {
      serviceReady = false
      connected = false
      connectedDeviceId = ''
      lastClientActivityMs = 0
      return
    }
    const old = server
    server = null
    serviceReady = false
    connected = false
    connectedDeviceId = ''
    lastClientActivityMs = 0
    try { old.stopAdvertising() } catch (_e) {}
    try { old.unsubscribeCharacteristicRead() } catch (_e) {}
    try { old.unsubscribeCharacteristicWrite() } catch (_e) {}
    try { old.unsubscribeConnectStateChange() } catch (_e) {}
    try { old.removeService(SERVICE_UUID) } catch (_e) {}
    try { old.close() } catch (_e) {}
  }

  function openNativeServer() {
    teardownNativeServer()
    lastOpenAttemptMs = clock()
    if (!ble || !ble.BLE || typeof ble.BLE.createGattServer !== 'function') {
      stage = 'unsupported'
      lastError = '当前固件未开放 @blueos.bluetooth.ble'
      emitState()
      return false
    }

    let created
    try {
      created = ble.BLE.createGattServer()
    } catch (err) {
      stage = 'create_failed'
      lastError = '创建 GATT 服务失败: ' + describeError(err)
      emitState()
      return false
    }
    if (!created) {
      stage = 'create_failed'
      lastError = '创建 GATT 服务返回空实例'
      emitState()
      return false
    }
    server = created

    const initialValue = toExactArrayBuffer(mailbox.readNextPacket())
    const descriptorBuf = toExactArrayBuffer(new Uint8Array([0, 0]))
    const gattService = {
      serviceUuid: SERVICE_UUID,
      isPrimary: true,
      includeServices: [],
      characteristics: [
        {
          serviceUuid: SERVICE_UUID,
          characteristicUuid: MAILBOX_UUID,
          characteristicValue: initialValue,
          properties: MAILBOX_PROPERTIES,
          descriptors: [
            {
              serviceUuid: SERVICE_UUID,
              characteristicUuid: MAILBOX_UUID,
              descriptorUuid: CCCD_UUID,
              descriptorValue: descriptorBuf
            }
          ]
        }
      ]
    }

    let added = false
    try {
      added = server.addService(gattService) !== false
    } catch (err) {
      stage = 'add_service_failed'
      lastError = '注册蓝牙服务失败: ' + describeError(err)
      teardownNativeServer()
      emitState()
      return false
    }
    if (!added) {
      stage = 'add_service_failed'
      lastError = '注册蓝牙服务返回失败，请检查手表蓝牙权限'
      teardownNativeServer()
      emitState()
      return false
    }

    try {
      server.subscribeCharacteristicRead({
        callback: function (req) {
          if (!server || !req) return
          // On BlueOS watches paired with vivo/iQOO phones, the OS BLE ACL link is already active
          // so subscribeConnectStateChange may never fire STATE_CONNECTED (2). Promote immediately
          // before pulling readNextPacket() so chunk 0 of `hello` returns on the first read.
          if (!mailbox.isClosing()) {
            markConnected(req.deviceId || '')
          }
          const packet = mailbox.readNextPacket()
          try {
            server.sendResponse({
              deviceId: req.deviceId || connectedDeviceId || '',
              transId: typeof req.transId === 'number' ? req.transId : 0,
              status: 0,
              offset: typeof req.offset === 'number' ? req.offset : 0,
              value: toExactArrayBuffer(packet)
            })
          } catch (_e) {}
        },
        fail: function (_data, code) {
          lastError = '读回调订阅异常: ' + String(code)
          emitState()
        }
      })

      server.subscribeCharacteristicWrite({
        callback: function (req) {
          if (!server || !req) return
          // Hardware-verified rule: always reply to ATT write synchronously before parsing chunks.
          if (req.needRsp !== false) {
            try {
              server.sendResponse({
                deviceId: req.deviceId || connectedDeviceId || '',
                transId: typeof req.transId === 'number' ? req.transId : 0,
                status: 0,
                offset: typeof req.offset === 'number' ? req.offset : 0,
                value: toExactArrayBuffer(new Uint8Array([0]))
              })
            } catch (_e) {}
          }
          if (!req.value) return
          const outcome = mailbox.handleWrite(new Uint8Array(req.value))
          if (outcome.kind === 'invalid') return
          const promoted = !mailbox.isClosing() && markConnected(req.deviceId || '')
          if (!promoted && connected && outcome.kind === 'reset' && typeof hooks.onSessionReset === 'function') {
            hooks.onSessionReset()
          }
          if (outcome.kind === 'message' && typeof hooks.onMessage === 'function') {
            hooks.onMessage(outcome.text)
          } else if (outcome.kind === 'error' && typeof hooks.onProtocolError === 'function') {
            hooks.onProtocolError(outcome.reason)
          }
        },
        fail: function (_data, code) {
          lastError = '写回调订阅异常: ' + String(code)
          emitState()
        }
      })

      server.subscribeConnectStateChange({
        callback: function (evt) {
          const nextState = parseConnectionState(evt)
          if (nextState === 2) {
            markConnected((evt && evt.deviceId) || '')
          } else if (nextState === 0) {
            markDisconnected(true)
          }
        },
        fail: function (_data, code) {
          lastError = '连接状态订阅异常: ' + String(code)
          emitState()
        }
      })
    } catch (err) {
      stage = 'subscribe_failed'
      lastError = '订阅蓝牙回调失败: ' + describeError(err)
      teardownNativeServer()
      emitState()
      return false
    }

    serviceReady = true
    stage = 'ready'
    lastError = ''
    requestAdvertising()
    return true
  }

  function scheduleWatchdog() {
    cancelSchedule(watchdogTimer)
    watchdogTimer = null
    if (!running) return
    watchdogTimer = schedule(function () {
      watchdogTimer = null
      if (!running) return
      const now = clock()
      const elapsedOpen = now - lastOpenAttemptMs
      const elapsedAdv = now - lastAdvertiseMs
      if (!serviceReady && elapsedOpen >= REOPEN_AFTER_MS) {
        openNativeServer()
      } else if (connected && lastClientActivityMs > 0 && (now - lastClientActivityMs) >= PEER_SILENCE_DISCONNECT_MS) {
        // Phone polls MAILBOX_UUID every 1.1s while connected; prolonged silence means GATT detached
        // over a persistent system BLE link without firing subscribeConnectStateChange(0).
        markDisconnected(false)
        requestAdvertising()
      } else if (serviceReady && !connected && elapsedAdv >= READVERTISE_AFTER_MS) {
        requestAdvertising()
      }
      scheduleWatchdog()
    }, HEALTH_INTERVAL_MS)
  }

  function start() {
    mailbox.markClosing(false)
    if (running) {
      if (!serviceReady) openNativeServer()
      else if (!connected) requestAdvertising()
      return serviceReady
    }
    running = true
    const ok = openNativeServer()
    scheduleWatchdog()
    return ok
  }

  function sendJson(obj) {
    if (!running) return 0
    const text = typeof obj === 'string' ? obj : JSON.stringify(obj)
    const id = mailbox.enqueue(text)
    emitState()
    return id
  }

  function prepareExit() {
    mailbox.markClosing(true)
    emitState()
  }

  function resumeForeground() {
    mailbox.markClosing(false)
    if (!running) return start()
    if (!serviceReady) return openNativeServer()
    if (!connected) requestAdvertising()
    return true
  }

  function close() {
    running = false
    cancelSchedule(watchdogTimer)
    watchdogTimer = null
    mailbox.clearAll()
    teardownNativeServer()
    stage = 'stopped'
    emitState()
  }

  return {
    start,
    sendJson,
    prepareExit,
    resumeForeground,
    close,
    isConnected: function () { return connected },
    isServiceReady: function () { return serviceReady },
    stage: function () { return stage },
    lastError: function () { return lastError }
  }
}
