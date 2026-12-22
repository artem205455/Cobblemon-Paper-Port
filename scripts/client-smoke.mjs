// Real client verification for the Cobblemon Paper Port.
// Connects a mineflayer bot to the offline-mode Paper smoke server and verifies:
// resource pack hosting and contents, GUI windows and clicks, sounds, chat commands,
// world blocks, NPC trainer entities, real riding mounts, cooking, TM Machine
// crafting, wild spawn markers, capture, migration, doubles battles, PC search,
// drag-and-drop, the detailed Pokémon screen and the /duel invitation, two-click
// selection, waiting screen and shared countdown.
import mineflayer from 'mineflayer'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import zlib from 'node:zlib'
import { createRequire } from 'node:module'

const require = createRequire(import.meta.url)

const HOST = process.env.MC_HOST || '127.0.0.1'
const PORT = Number(process.env.MC_PORT || '25565')
const USERNAME = process.env.MC_USER || 'CobbleBot'
const VERSION = process.env.MC_VERSION || '1.21.11'
const PACK_URL = 'http://127.0.0.1:8123/cobblemon-paper-generated.zip'
const START = Date.now()

function log(message) {
  const seconds = ((Date.now() - START) / 1000).toFixed(1)
  console.log(`[client-smoke +${seconds}s] ${message}`)
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

function nbtString(value) {
  const text = Buffer.from(value, 'utf8')
  const length = Buffer.alloc(2)
  length.writeUInt16BE(text.length)
  return Buffer.concat([length, text])
}

function nbtInt(value) {
  const bytes = Buffer.alloc(4)
  bytes.writeInt32BE(value)
  return bytes
}

function legacyPokemonNbt() {
  // Reuses the legacy party UUID so the binary store is parsed (found count)
  // without shifting the later party/PC slot assertions of this scenario.
  const uuid = Buffer.concat([nbtInt(4), ...[1, 2, 3, 4].map(nbtInt)])
  const body = Buffer.concat([
    Buffer.from([0x0b]), nbtString('UUID'), uuid,
    Buffer.from([0x08]), nbtString('Species'), nbtString('cobblemon:charmander'),
    Buffer.from([0x03]), nbtString('Level'), nbtInt(12),
    Buffer.from([0x00]),
  ])
  const root = Buffer.concat([Buffer.from([0x0a]), nbtString(''), body])
  return zlib.gzipSync(root)
}

function withTimeout(promise, timeoutMs, label) {
  let timer
  const timeout = new Promise((resolve, reject) => {
    timer = setTimeout(
      () => reject(new Error(`Timed out after ${timeoutMs}ms waiting for ${label}`)),
      timeoutMs,
    )
  })
  return Promise.race([promise, timeout]).finally(() => clearTimeout(timer))
}

async function connectAuxiliaryBot(username) {
  const auxiliary = mineflayer.createBot({
    host: HOST,
    port: PORT,
    username,
    version: VERSION,
    auth: 'offline',
  })
  const auxiliaryMessages = []
  auxiliary.on('message', (message) => {
    const text = message.toString()
    auxiliaryMessages.push(text)
    log(`${username} chat: ${text}`)
  })
  auxiliary.on('kicked', (reason) => log(`${username} kicked: ${reason}`))
  auxiliary.on('error', (error) => log(`${username} error: ${error.message}`))
  auxiliary.on('end', (reason) => log(`${username} disconnected: ${reason}`))
  auxiliary._client.on('resource_pack_send', (packet) => {
    try {
      if (packet && packet.uuid) {
        auxiliary._client.write('resource_pack_receive', { uuid: packet.uuid, result: 3 })
        auxiliary._client.write('resource_pack_receive', { uuid: packet.uuid, result: 0 })
      } else if (packet && packet.hash) {
        auxiliary._client.write('resource_pack_receive', { hash: packet.hash, result: 3 })
        auxiliary._client.write('resource_pack_receive', { hash: packet.hash, result: 0 })
      }
    } catch (error) {
      log(`${username} resource pack response failed: ${error.message}`)
    }
  })
  await new Promise((resolve, reject) => {
    const timer = setTimeout(
      () => reject(new Error(`Timed out waiting for ${username} to spawn`)),
      30000,
    )
    auxiliary.once('spawn', () => {
      clearTimeout(timer)
      resolve()
    })
  })
  return { bot: auxiliary, messages: auxiliaryMessages }
}

const bot = mineflayer.createBot({
  host: HOST,
  port: PORT,
  username: USERNAME,
  version: VERSION,
  auth: 'offline',
})

const messages = []
const sounds = []
const entityMetadataRaw = new Map()
let serverStateId = -1
let ItemClass = null

function toNotchItem(item) {
  if (!ItemClass) ItemClass = require('prismarine-item')(bot.registry)
  return ItemClass.toNotch(item || null)
}

bot.on('message', (message) => {
  const text = message.toString()
  messages.push(text)
  log(`chat: ${text}`)
})
bot.on('kicked', (reason) => log(`kicked: ${reason}`))
bot.on('error', (error) => log(`error: ${error.message}`))
bot.on('death', () => log('bot died'))
bot.on('end', (reason) => log(`disconnected: ${reason}`))

bot._client.on('set_slot', (packet) => {
  if (packet && typeof packet.stateId === 'number') serverStateId = packet.stateId
})
bot._client.on('window_items', (packet) => {
  if (packet && typeof packet.stateId === 'number') serverStateId = packet.stateId
})
// Mineflayer only clears bot.vehicle when a set_passengers packet still lists
// the bot, and its entity-removal listener is on the wrong emitter. A vanilla
// client also leaves the vehicle when the vehicle's passenger list no longer
// contains the player or when the vehicle entity is removed.
bot._client.on('set_passengers', (packet) => {
  if (!packet || !bot.vehicle) return
  const passengers = packet.passengers || []
  if (packet.entityId === bot.vehicle.id && !passengers.includes(bot.entity.id)) {
    const vehicle = bot.vehicle
    bot.vehicle = null
    bot.emit('dismount', vehicle)
  }
})
function handleEntityRemoval(packet) {
  const raw = (packet && (packet.entityIds || packet.entities)) || []
  for (const entry of raw) {
    const id = typeof entry === 'number'
      ? entry
      : (entry && entry.entityId != null ? entry.entityId : entry && entry.id)
    if (typeof id !== 'number') continue
    if (bot.vehicle && bot.vehicle.id === id) {
      const vehicle = bot.vehicle
      bot.vehicle = null
      bot.emit('dismount', vehicle)
    }
    if (bot.entities[id]) {
      const entity = bot.entities[id]
      entity.isValid = false
      delete bot.entities[id]
    }
  }
}
bot._client.prependListener('entity_destroy', handleEntityRemoval)
bot._client.prependListener('remove_entities', handleEntityRemoval)
bot._client.on('packet', (data, meta) => {
  const name = String(meta?.name || '')
  if (name.includes('sound')) {
    const raw = safeJson(data)
    const matches = raw.match(/cobblemon:[a-z0-9_./]+/gi) || []
    for (const match of matches) sounds.push(match.toLowerCase())
  }
  if ((name === 'entity_metadata' || name === 'set_entity_data') && data) {
    if (data.entityId != null) entityMetadataRaw.set(data.entityId, safeJson(data.metadata))
  }
})

// ---------------------------------------------------------------------------
// Resource pack offer, acceptance and download from the built-in host
// ---------------------------------------------------------------------------

let packSeen = false
let resolvePack
let rejectPack
const packPromise = new Promise((resolve, reject) => {
  resolvePack = resolve
  rejectPack = reject
})
packPromise.catch(() => {})
const packTimer = setTimeout(
  () => rejectPack(new Error('Timed out waiting for the resource pack offer')),
  60000,
)

function handlePackOffer(url, uuid, hash) {
  if (packSeen) return
  if (!url) return
  packSeen = true
  log(`resource pack offered: ${url}`)
  try {
    if (uuid) {
      bot._client.write('resource_pack_receive', { uuid, result: 3 })
      bot._client.write('resource_pack_receive', { uuid, result: 0 })
    } else if (hash) {
      bot._client.write('resource_pack_receive', { hash, result: 3 })
      bot._client.write('resource_pack_receive', { hash, result: 0 })
    } else if (typeof bot.acceptResourcePack === 'function') {
      bot.acceptResourcePack()
    }
  } catch (error) {
    log(`resource pack response failed: ${error.message}`)
  }
  fetch(url)
    .then(async (response) => {
      if (!response.ok) throw new Error(`resource pack HTTP ${response.status}`)
      const buffer = Buffer.from(await response.arrayBuffer())
      clearTimeout(packTimer)
      resolvePack({
        url,
        buffer,
        sha1Header: response.headers.get('x-pack-sha1') || '',
      })
    })
    .catch((error) => {
      clearTimeout(packTimer)
      rejectPack(error)
    })
}

for (const packetName of ['add_resource_pack', 'resource_pack_push', 'resource_pack_send']) {
  bot._client.on(packetName, (packet) => {
    if (!packet) return
    handlePackOffer(packet.url, packet.uuid, packet.hash)
  })
}
bot.on('resourcePack', (first, second) => {
  const args = [first, second].filter((value) => value != null)
  const url = args.find((value) => typeof value === 'string' && /^https?:\/\//i.test(value))
  const uuid = args.find((value) => typeof value === 'string' && /^[0-9a-f-]{32,36}$/i.test(value))
  const hash = args.find((value) => typeof value === 'string' && /^[0-9a-f]{40}$/i.test(value))
  handlePackOffer(url || args[0], uuid, hash)
})

// ---------------------------------------------------------------------------
// Generic bot helpers
// ---------------------------------------------------------------------------

async function waitUntil(predicate, timeoutMs = 6000, description = 'condition') {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const value = await predicate()
    if (value) return value
    await sleep(100)
  }
  throw new Error(`Timed out waiting for ${description}`)
}

function waitForSpawn(timeoutMs = 60000) {
  return new Promise((resolve, reject) => {
    if (bot.entity) return resolve()
    const timer = setTimeout(() => reject(new Error('Timed out waiting for bot spawn')), timeoutMs)
    bot.once('spawn', () => {
      clearTimeout(timer)
      resolve()
    })
  })
}

function clearChat() {
  messages.length = 0
}

async function waitForChat(substring, timeoutMs = 10000, from = 0) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (messages.slice(from).some((message) => message.includes(substring))) return true
    await sleep(100)
  }
  throw new Error(
    `Timed out waiting for chat "${substring}". Recent messages: ` +
    (messages.slice(-8).join(' | ') || '<none>'),
  )
}

async function command(cmd, expected, timeoutMs = 12000) {
  clearChat()
  bot.chat(cmd.startsWith('/') ? cmd : `/${cmd}`)
  await waitForChat(expected, timeoutMs)
}

async function commandAny(cmd, expectedList, timeoutMs = 12000) {
  clearChat()
  bot.chat(cmd.startsWith('/') ? cmd : `/${cmd}`)
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    for (const expected of expectedList) {
      if (messages.some((message) => message.includes(expected))) return expected
    }
    await sleep(100)
  }
  throw new Error(
    `Timed out waiting for chat one of [${expectedList.join(', ')}]. Recent: ` +
    (messages.slice(-8).join(' | ') || '<none>'),
  )
}

function waitForWindow(timeoutMs = 8000) {
  const promise = new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      bot.removeListener('windowOpen', onOpen)
      reject(new Error('Timed out waiting for a GUI window'))
    }, timeoutMs)
    const onOpen = (window) => {
      clearTimeout(timer)
      resolve(window)
    }
    bot.once('windowOpen', onOpen)
  })
  // A step that stops waiting after a failure must not crash the bot with an
  // unhandled rejection when this window never opens.
  promise.catch(() => {})
  return promise
}

function waitForBotWindow(whichBot, timeoutMs = 8000) {
  const promise = new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      whichBot.removeListener('windowOpen', onOpen)
      reject(new Error('Timed out waiting for a GUI window'))
    }, timeoutMs)
    const onOpen = (window) => {
      clearTimeout(timer)
      whichBot.removeListener('windowOpen', onOpen)
      resolve(window)
    }
    whichBot.on('windowOpen', onOpen)
  })
  promise.catch(() => {})
  return promise
}

function waitForNextWindow(previousId, timeoutMs = 9000) {
  const promise = new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      bot.removeListener('windowOpen', onOpen)
      reject(new Error(`Timed out waiting for a new window after window ${previousId}`))
    }, timeoutMs)
    const onOpen = (window) => {
      if (window && window.id === previousId) return
      clearTimeout(timer)
      bot.removeListener('windowOpen', onOpen)
      resolve(window)
    }
    bot.on('windowOpen', onOpen)
  })
  promise.catch(() => {})
  return promise
}

function closeWindow() {
  try {
    if (bot.currentWindow) bot.closeWindow(bot.currentWindow)
  } catch (error) {
    log(`closeWindow: ${error.message}`)
  }
}

async function waitForNoWindow(timeoutMs = 5000) {
  await waitUntil(() => bot.currentWindow == null, timeoutMs, 'the GUI window to close')
}

async function waitForSound(name, timeoutMs = 5000, from = 0) {
  const wanted = name.toLowerCase()
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (sounds.slice(from).some((sound) =>
      sound === wanted || sound.endsWith(`:${wanted}`) || sound.includes(wanted))) {
      return true
    }
    await sleep(100)
  }
  throw new Error(
    `Timed out waiting for sound "${name}". Sounds heard: ` +
    (sounds.slice(Math.max(0, from)).slice(-12).join(', ') || '<none>'),
  )
}

function flattenText(value, depth = 0) {
  if (value == null || depth > 10) return ''
  if (typeof value === 'string') {
    const trimmed = value.trim()
    if (trimmed.startsWith('{') || trimmed.startsWith('[') || trimmed.startsWith('"')) {
      try {
        return flattenText(JSON.parse(trimmed), depth + 1)
      } catch {
        // Not JSON; fall through to plain text.
      }
    }
    if (trimmed.startsWith("'") && trimmed.endsWith("'") && trimmed.length >= 2) {
      const inner = trimmed.slice(1, -1)
      if (inner.startsWith('{') || inner.startsWith('[')) {
        try {
          return flattenText(JSON.parse(inner), depth + 1)
        } catch {
          // Plain SNBT string.
        }
      }
      return inner
    }
    return trimmed
  }
  if (Array.isArray(value)) {
    return value.map((entry) => flattenText(entry, depth + 1)).filter(Boolean).join(' ')
  }
  if (value instanceof Map) {
    return flattenText(Array.from(value.values()), depth + 1)
  }
  if (typeof value === 'object') {
    if (typeof value.text === 'string') return value.text
    if (typeof value.translate === 'string') return value.translate
    if (typeof value.value === 'string') return value.value
    if (value.extra) return flattenText(value.extra, depth + 1)
    if (value.with) return value.with.map((entry) => flattenText(entry, depth + 1)).join('')
    if (typeof value.toString === 'function' && value.toString !== Object.prototype.toString) {
      const text = value.toString()
      if (typeof text === 'string' && text && text !== '[object Object]') {
        return flattenText(text, depth + 1)
      }
    }
    return Object.values(value).map((entry) => flattenText(entry, depth + 1)).filter(Boolean).join(' ')
  }
  return String(value)
}

function itemText(item) {
  if (!item) return ''
  const parts = []
  for (const key of ['customName', 'displayName', 'name']) {
    if (item[key] != null) parts.push(flattenText(item[key]))
  }
  if (item.components != null) parts.push(flattenText(item.components))
  if (item.nbt) parts.push(flattenText(item.nbt))
  return parts.join(' ')
}

function compact(text) {
  const plain = (text || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
  return plain.replace(/[^a-z0-9]/g, '')
}

function safeJson(value) {
  try {
    return JSON.stringify(value, (key, entry) => {
      if (typeof entry === 'bigint') return entry.toString()
      if (entry instanceof Map) return Object.fromEntries(entry)
      if (typeof entry === 'function') return undefined
      return entry
    })
  } catch (error) {
    return `<unserializable: ${error.message}>`
  }
}

function describeItem(item) {
  if (!item) return 'empty'
  const summary = safeJson({
    name: item.name,
    displayName: item.displayName,
    customName: item.customName,
    components: item.components,
    nbt: item.nbt,
  })
  return summary.slice(0, 420)
}

function describeWindow(window) {
  if (!window) return 'no open window'
  const slots = slotsOf(window)
  return `window=${window.id} title="${windowTitle(window)}" slots=${slots.length} ` +
    `[0]=${describeItem(slots[0])} [7]=${describeItem(slots[7])} [18]=${describeItem(slots[18])} ` +
    `cursor=${describeItem(window.selectedItem)}`
}

function windowTitle(window) {
  return flattenText(window?.title)
}

function slotsOf(window) {
  return window?.slots || []
}

async function openWindow(cmd) {
  const windowPromise = waitForWindow(9000)
  clearChat()
  bot.chat(cmd.startsWith('/') ? cmd : `/${cmd}`)
  return await windowPromise
}

// ---------------------------------------------------------------------------
// Window click helpers
// ---------------------------------------------------------------------------

async function clickSlotChat(window, slot, mode, expectedChat, timeoutMs = 9000) {
  clearChat()
  await bot.clickWindow(slot, 0, mode)
  await waitForChat(expectedChat, timeoutMs)
  await sleep(200)
  return bot.currentWindow
}

async function clickSlotReopen(window, slot, mode, expectedChat, timeoutMs = 9000) {
  const previousId = window?.id
  const nextWindow = waitForNextWindow(previousId, timeoutMs + 2000)
  clearChat()
  await bot.clickWindow(slot, 0, mode)
  try {
    await waitForChat(expectedChat, timeoutMs)
  } catch (error) {
    throw new Error(
      `${error.message} (clicked slot ${slot} mode ${mode} in window ${previousId}; ` +
      `${describeWindow(bot.currentWindow)})`,
    )
  }
  const opened = await nextWindow
  await sleep(200)
  return opened
}

async function clickSlotNewWindow(window, slot, mode, timeoutMs = 9000) {
  const previousId = window?.id
  const nextWindow = waitForNextWindow(previousId, timeoutMs)
  clearChat()
  await bot.clickWindow(slot, 0, mode)
  const opened = await nextWindow
  await sleep(200)
  return opened
}

async function clickSlotClose(window, slot, mode, timeoutMs = 6000) {
  const previousId = window?.id
  clearChat()
  await bot.clickWindow(slot, 0, mode)
  await waitUntil(() => {
    const current = bot.currentWindow
    return current == null || current.id !== previousId
  }, timeoutMs, `window ${previousId} to close`)
  await sleep(200)
}

function rawWindowClick(window, slot, button, mode, cursorItem) {
  bot._client.write('window_click', {
    windowId: window.id,
    stateId: serverStateId,
    slot,
    mouseButton: button,
    mode,
    changedSlots: [],
    cursorItem: toNotchItem(cursorItem),
  })
}

// A vanilla drag (QUICK_CRAFT) that starts with the carried stack, paints the
// destination slots and ends. Paper turns over one slot into a click and fires
// InventoryDragEvent for several slots, so this drives both paths.
async function dragSelected(window, targetSlots, expectedChat, timeoutMs = 9000) {
  const previousId = window.id
  const nextWindow = waitForNextWindow(previousId, timeoutMs + 2000)
  const cursor = window.selectedItem || null
  clearChat()
  rawWindowClick(window, -999, 0, 5, cursor)
  for (const slot of targetSlots) rawWindowClick(window, slot, 1, 5, cursor)
  rawWindowClick(window, -999, 2, 5, null)
  try {
    await waitForChat(expectedChat, timeoutMs)
  } catch (error) {
    throw new Error(
      `${error.message} (dragged over slots ${targetSlots.join(', ')} in window ${previousId}; ` +
      `${describeWindow(bot.currentWindow)})`,
    )
  }
  const opened = await nextWindow
  await sleep(250)
  return opened
}

// ---------------------------------------------------------------------------
// World helpers
// ---------------------------------------------------------------------------

function entityText(entity) {
  const parts = []
  for (const key of ['customName', 'displayName', 'nameTag']) {
    if (entity[key] != null) parts.push(flattenText(entity[key]))
  }
  try {
    if (typeof entity.getCustomName === 'function') {
      const name = entity.getCustomName()
      if (name != null) parts.push(flattenText(name))
    }
  } catch {
    // Entity metadata may not hold a chat component yet.
  }
  if (entity.id != null && entityMetadataRaw.has(entity.id)) {
    parts.push(entityMetadataRaw.get(entity.id))
  }
  if (entity.metadata) {
    const values = Array.isArray(entity.metadata) ? entity.metadata : Object.values(entity.metadata)
    for (const value of values) {
      if (value != null) parts.push(flattenText(value))
    }
  }
  return parts.join(' ')
}

function isArmorStand(entity) {
  if (!entity) return false
  const labels = [entity.name, entity.entityType, entity.displayName, entity.type]
  for (const label of labels) {
    if (typeof label !== 'string') continue
    const lower = label.toLowerCase()
    if (lower === 'armor_stand' || lower.includes('armor_stand') || lower.includes('armor stand')) {
      return true
    }
  }
  return false
}

function armorStandsNear(position = bot.entity.position, radius = 16) {
  return Object.values(bot.entities).filter((entity) => {
    if (!entity || entity === bot.entity) return false
    if (!isArmorStand(entity)) return false
    return entity.position.distanceTo(position) <= radius
  })
}

function isItemDisplay(entity) {
  if (!entity) return false
  const labels = [entity.name, entity.entityType, entity.displayName, entity.type]
  return labels.some((label) =>
    typeof label === 'string' && label.toLowerCase().includes('display'))
}

function itemDisplaysNear(position = bot.entity.position, radius = 16) {
  return Object.values(bot.entities).filter((entity) => {
    if (!entity || entity === bot.entity) return false
    if (!isItemDisplay(entity)) return false
    return entity.position.distanceTo(position) <= radius
  })
}

async function waitForItemDisplay(position, radius = 2, timeoutMs = 5000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const center = typeof position === 'function' ? position() : position
    const display = itemDisplaysNear(center, radius)[0]
    if (display) return display
    await sleep(200)
  }
  return null
}

async function activateEntity(entity) {
  // Interact at a point inside the entity's hitbox (mouse 2 / INTERACT_AT), which
  // is what the vanilla client sends first and what fires PlayerInteractAtEntityEvent.
  const position = entity.position.offset(0, 0.5, 0)
  await bot.lookAt(position, true)
  await sleep(200)
  if (typeof bot.activateEntityAt === 'function') {
    await bot.activateEntityAt(entity, position)
  } else if (typeof bot.activateEntity === 'function') {
    await bot.activateEntity(entity)
  } else {
    await bot.useOn(entity)
  }
  await sleep(600)
}

async function waitForArmorStand(predicate, timeoutMs = 12000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const found = armorStandsNear().find(predicate)
    if (found) return found
    await sleep(200)
  }
  const labels = armorStandsNear().map((entity) => entityText(entity)).slice(0, 12)
  throw new Error(`No matching armor stand entity. Nearby labels: ${labels.join(' | ') || '<none>'}`)
}

async function waitForWildMarker(timeoutMs = 25000, radius = 32) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const wild = armorStandsNear(bot.entity.position, radius).find((entity) => {
      const text = entityText(entity)
      return text.includes('Lv.') &&
        !text.includes('Trainer') &&
        !text.includes('Pasture:') &&
        !text.includes('(LAND)') &&
        !text.includes('(AIR)') &&
        !text.includes('(LIQUID)')
    })
    if (wild) return wild
    await sleep(500)
  }
  const labels = armorStandsNear(bot.entity.position, radius)
    .map((entity) => entityText(entity)).slice(0, 12)
  throw new Error(`No wild spawn marker appeared. Nearby: ${labels.join(' | ') || '<none>'}`)
}

async function isInBattle() {
  const result = await commandAny('/battle status', ['Battle ', 'not in a battle'], 8000)
  return result === 'Battle '
}

async function waitForBattle() {
  const deadline = Date.now() + 12000
  while (Date.now() < deadline) {
    if (await isInBattle()) return true
    await sleep(500)
  }
  throw new Error('The battle did not start')
}

async function forfeitBattle() {
  clearChat()
  bot.chat('/battle forfeit')
  const deadline = Date.now() + 12000
  while (Date.now() < deadline) {
    if (messages.some((message) =>
      message.includes('forfeited') || message.includes('not in a battle') ||
      message.includes('The battle ended') || message.includes('You won the battle') ||
      message.includes('You lost the battle') || message.includes('You fled') ||
      message.includes('draw') || message.includes('got away safely'))) {
      await sleep(700)
      return
    }
    await sleep(100)
  }
  throw new Error(`Forfeit produced no result. Recent: ${messages.slice(-6).join(' | ')}`)
}

async function entityPosition(selector) {
  clearChat()
  bot.chat(`/data get entity ${selector} Pos`)
  const deadline = Date.now() + 7000
  while (Date.now() < deadline) {
    for (const text of messages) {
      const match = text.match(
        /\[\s*(-?\d+(?:\.\d+)?)d?\s*,\s*(-?\d+(?:\.\d+)?)d?\s*,\s*(-?\d+(?:\.\d+)?)d?\s*\]/,
      )
      if (match) {
        return {
          x: Number(match[1]),
          y: Number(match[2]),
          z: Number(match[3]),
          line: text,
        }
      }
    }
    await sleep(100)
  }
  throw new Error(
    `Could not read the entity position. Recent: ${messages.slice(-5).join(' | ') || '<none>'}`,
  )
}

async function tpNear(entity, distance = 2.0) {
  const pos = bot.entity.position
  let dx = pos.x - entity.position.x
  let dz = pos.z - entity.position.z
  let length = Math.hypot(dx, dz)
  if (length < 0.001) {
    dx = 1
    dz = 0
    length = 1
  }
  const x = entity.position.x + (dx / length) * distance
  const y = entity.position.y
  const z = entity.position.z + (dz / length) * distance
  clearChat()
  bot.chat(`/tp CobbleBot ${x.toFixed(2)} ${y.toFixed(2)} ${z.toFixed(2)}`)
  const target = new bot.entity.position.constructor(x, y, z)
  const deadline = Date.now() + 6000
  while (Date.now() < deadline) {
    if (bot.entity.position.distanceTo(target) < 1.5) {
      await sleep(400)
      return
    }
    await sleep(100)
  }
  throw new Error(`Teleport next to ${entityText(entity)} did not arrive`)
}

// ---------------------------------------------------------------------------
// Inventory, chat and command helpers
// ---------------------------------------------------------------------------

async function waitForPartyData() {
  for (let attempt = 0; attempt < 25; attempt++) {
    clearChat()
    bot.chat('/pokemon list')
    try {
      await waitForChat('Party (', 2500)
      return
    } catch {
      await sleep(500)
    }
  }
  throw new Error('Player Pokémon data did not load')
}

async function ensureAdmin() {
  for (let attempt = 0; attempt < 12; attempt++) {
    clearChat()
    bot.chat('/pokemon give CobbleBot pikachu 10')
    try {
      await waitForChat('Gave Pikachu', 2500)
      return true
    } catch {
      if (messages.some((message) => message.includes('Party slot 1'))) return true
      await sleep(1000)
    }
  }
  throw new Error('Could not give a Pokémon (operator/admin not ready)')
}

async function findInventoryItem(predicate, timeoutMs = 6000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const found = bot.inventory.items().find(predicate)
    if (found) return found
    await sleep(150)
  }
  const present = bot.inventory.items().map((item) => `${item.name}:${item.count}:${itemText(item)}`)
  throw new Error(`Inventory item not found. Present: ${present.join(' | ') || '<empty>'}`)
}

async function equipItem(item) {
  await bot.equip(item, 'hand')
  await sleep(250)
}

async function giveGameItem(id, count = 1) {
  await command(
    `/cobblemon givegameitem CobbleBot ${id} ${count}`,
    `Gave ${count} `,
  )
  await sleep(400)
}

async function giveBall(id, count = 1) {
  await command(`/cobblemon ball ${id} ${count}`, `Gave ${count} `)
  await sleep(400)
}

async function giveBlock(id, label) {
  await command(`/cobblemon giveblock ${id} 1`, `Gave 1 ${label}`)
  await sleep(400)
}

async function placeHeldBlock(materialName, dx, dz) {
  const groundY = Math.floor(bot.entity.position.y) - 1
  const baseX = Math.floor(bot.entity.position.x)
  const baseZ = Math.floor(bot.entity.position.z)
  const x = baseX + dx
  const z = baseZ + dz
  const refPos = new bot.entity.position.constructor(x, groundY, z)
  const targetPos = new bot.entity.position.constructor(x, groundY + 1, z)
  const reference = bot.blockAt(refPos)
  if (!reference || reference.boundingBox === 'empty') {
    throw new Error(`No ground reference block at ${x}, ${groundY}, ${z}`)
  }
  await bot.lookAt(new bot.entity.position.constructor(x + 0.5, groundY + 1.5, z + 0.5), true)
  const face = new bot.entity.position.constructor(0, 1, 0)
  await bot.placeBlock(reference, face)
  const deadline = Date.now() + 6000
  while (Date.now() < deadline) {
    const block = bot.blockAt(targetPos)
    if (block && block.name === materialName) return block
    await sleep(150)
  }
  const block = bot.blockAt(targetPos)
  throw new Error(`Expected ${materialName} at ${x}, ${groundY + 1}, ${z}, found ${block?.name || 'unknown'}`)
}

async function activateBlock(block) {
  await bot.lookAt(block.position.offset(0.5, 0.5, 0.5), true)
  await sleep(200)
  await bot.activateBlock(block)
  await sleep(400)
}

const failures = []
async function step(name, fn) {
  try {
    log(`STEP ${name}`)
    await fn()
    log(`PASS ${name}`)
  } catch (error) {
    failures.push(`${name}: ${error.message}`)
    log(`FAIL ${name}: ${error.message}`)
    closeWindow()
  }
}

async function main() {
  await waitForSpawn()
  log('Spawned in the live Paper server')
  await sleep(2000)

  await step('built-in resource pack host offers, downloads and contains original assets', async () => {
    const pack = await withTimeout(packPromise, 30000, 'the resource pack download')
    log(
      `pack url=${pack.url} bytes=${pack.buffer.length} ` +
      `sha1 header=${pack.sha1Header || '<none>'}`,
    )
    if (pack.url !== PACK_URL) {
      throw new Error(`Unexpected resource pack URL: ${pack.url}`)
    }
    if (pack.buffer.length < 100000) {
      throw new Error(`Resource pack is too small: ${pack.buffer.length} bytes`)
    }
    if (pack.buffer[0] !== 0x50 || pack.buffer[1] !== 0x4b) {
      throw new Error('Resource pack is not a ZIP archive')
    }
    if (pack.sha1Header && !/^[0-9a-f]{40}$/i.test(pack.sha1Header)) {
      throw new Error(`Unexpected X-Pack-SHA1 header: ${pack.sha1Header}`)
    }
    const entries = pack.buffer.toString('latin1')
    for (const entry of [
      'COBBLEMON_PAPER_PORT_NOTICE.txt',
      'assets/cobblemon/models/item/tm/electric_tm.json',
      'assets/cobblemon/textures/item/berries/cheri_berry.png',
      'assets/cobblemon/sounds.json',
      'assets/cobblemon/sounds/use_item.ogg',
      'assets/cobblemon/models/block/pc.json',
      'assets/cobblemon/textures/pokemon/0025_pikachu/pikachu.png',
      'assets/cobblemon/textures/pokemon/0025_pikachu/pikachu_shiny.png',
      'assets/cobblemonpaper/items/tm_thunderbolt.json',
      'assets/cobblemonpaper/items/block_pc.json',
      'assets/cobblemonpaper/items/poke_pikachu_male.json',
      'assets/cobblemonpaper/items/poke_pikachu_male__shiny.json',
      'assets/cobblemonpaper/models/poke/pikachu_male.json',
      'assets/cobblemonpaper/models/poke/pikachu_male__shiny.json',
      'assets/cobblemonpaper/items/poke_pikachu_cap_male__cap_partner.json',
      'assets/cobblemonpaper/items/poke_pikachu_male__gigantamax.json',
      'assets/cobblemon/models/item/tm/electric_tm.json',
      'assets/cobblemon/textures/npcs/standard/trainer.png',
      'assets/cobblemon/textures/gui/pc/wallpaper/basic/wallpaper_basic_01.png',
      'assets/cobblemonpaper/items/npc_trainer.json',
      'assets/cobblemonpaper/models/npc/trainer.json',
      'assets/cobblemonpaper/items/wallpaper_basic_wallpaper_basic_01.json',
      'assets/cobblemonpaper/models/item/wallpaper_basic_wallpaper_basic_01.json',
    ]) {
      if (!entries.includes(entry)) {
        throw new Error(`Resource pack is missing ${entry}`)
      }
    }
    if (entries.includes('assets/cobblemon/bedrock/pokemon/models/0025_pikachu/pikachu_male.geo.json')) {
      throw new Error('Resource pack should ship converted Java models, not raw bedrock geometry')
    }
    if (entries.includes('assets/cobblemon/bedrock/npcs/models/trainer.geo.json')) {
      throw new Error('Resource pack should ship converted NPC models, not raw NPC bedrock geometry')
    }
  })

  await waitForPartyData()
  await ensureAdmin()
  await sleep(500)

  await step('pokemon info command', async () => {
    await command('/pokemon info party 1', 'Party slot 1:')
    await waitForChat('IVs:')
  })

  await step('caught Pikachu follower release, follow and recall', async () => {
    await command('/pokemon send 1', 'was sent out and will follow you')
    await waitForChat('Use /pokemon recall to return it.')
    const markerStart = await entityPosition('@e[tag=cobblemonpaper_follower,limit=1]')
    log(`follower marker spawned at ${markerStart.x}, ${markerStart.y}, ${markerStart.z}`)
    const ownerStart = bot.entity.position
    if (Math.hypot(markerStart.x - ownerStart.x, markerStart.z - ownerStart.z) > 8) {
      throw new Error(`Follower spawn is too far from its owner: ${JSON.stringify(markerStart)}`)
    }
    const followerDisplay = await waitForItemDisplay(
      new bot.entity.position.constructor(markerStart.x, markerStart.y, markerStart.z),
      2,
      5000,
    )
    if (!followerDisplay) throw new Error('Follower has no visible Pokémon ItemDisplay model')

    // Flat smoke world: move the owner 10 blocks and verify the server-side
    // carrier (not the ItemDisplay) navigates toward the owner.
    const targetX = ownerStart.x + 10
    const targetZ = ownerStart.z
    clearChat()
    bot.chat(`/tp CobbleBot ${targetX.toFixed(2)} ${ownerStart.y.toFixed(2)} ${targetZ.toFixed(2)}`)
    await waitUntil(
      () => Math.hypot(bot.entity.position.x - targetX, bot.entity.position.z - targetZ) < 2,
      8000,
      'the owner teleport for the follower test',
    )
    await sleep(8000)
    const markerMoved = await entityPosition('@e[tag=cobblemonpaper_follower,limit=1]')
    log(`follower marker moved to ${markerMoved.x}, ${markerMoved.y}, ${markerMoved.z}`)
    if (Math.hypot(markerMoved.x - markerStart.x, markerMoved.z - markerStart.z) < 1) {
      throw new Error(`Follower did not move toward the owner: ${JSON.stringify(markerMoved)}`)
    }
    if (Math.hypot(markerMoved.x - targetX, markerMoved.z - targetZ) > 5) {
      throw new Error(`Follower did not approach the teleported owner: ${JSON.stringify(markerMoved)}`)
    }

    await command('/pokemon recall', 'was returned to its Poké Ball')
    await sleep(900)
    clearChat()
    bot.chat('/execute if entity @e[tag=cobblemonpaper_follower] run say FOLLOWER_STILL_OUT')
    await sleep(1200)
    if (messages.some((message) => message.includes('FOLLOWER_STILL_OUT'))) {
      throw new Error('Follower carrier remained in the world after recall')
    }
  })

  await step('pokedex GUI list, detail click and sound', async () => {
    const mark = sounds.length
    let window = await openWindow('/pokedex')
    if (!windowTitle(window).includes('Pokédex')) {
      throw new Error(`Unexpected /pokedex GUI title: ${windowTitle(window)}`)
    }
    if (!slotsOf(window)[0]) throw new Error('Pokédex list has no species entries')
    window = await clickSlotNewWindow(window, 0, 0)
    const detailTitle = windowTitle(window)
    if (!detailTitle.includes('Pokédex')) {
      throw new Error(`Unexpected Pokédex detail title: ${detailTitle}`)
    }
    if (!slotsOf(window)[0]) throw new Error('Pokédex detail page has no species entries')
    clearChat()
    await bot.clickWindow(0, 0, 0)
    await waitForChat('Types:')
    await waitForSound('cobblemon:gui.click', 4000, mark)
    closeWindow()
  })

  await step('cobblemon management commands', async () => {
    await command('/cobblemon ability 1 static', 'now has ability static')
    await command('/cobblemon move 1 1 quick_attack', 'can now use')
    await command('/cobblemon item 1 light_ball', 'now holding')
    await command('/cobblemon feature 1 gimmighoul_coins 5', 'feature gimmighoul_coins set to 5')
    await command('/cobblemon rename 1 Sparky', 'Renamed to')
    await command('/cobblemon box 1 Smoke Box', "Box 1 renamed to 'Smoke Box'")
    await command('/cobblemon box 1 wallpaper forest', 'wallpaper set to forest')
  })

  await step('cooking command, cooked result and riding boosts', async () => {
    await command(
      '/cobblemon cook red_aprijuice cheri_berry cheri_berry',
      'Cooked aprijuice_red x1',
    )
    await waitForChat('riding boosts acceleration 3, stamina -1')
    await sleep(400)
    const paper = await findInventoryItem((item) =>
      item.name === 'paper' && compact(itemText(item)).includes('aprijuicered'),
    )
    if (!paper) throw new Error('Cooked aprijuice item missing from inventory')
    await equipItem(paper)
    const mark = sounds.length
    await command('/cobblemon usecooked 1', 'Applied riding boosts to Pikachu Lv.10')
    await waitForSound('cobblemon:block.campfire_pot.take_item', 4000, mark)
  })

  await step('riding command uses real controlled mount entity and movement', async () => {
    // Pikachu has no original riding data; Garchomp has LAND, LIQUID and AIR.
    await command('/pokemon give CobbleBot garchomp 50', 'Gave Garchomp Lv.50')
    await sleep(400)
    await command('/cobblemon ride 2', 'Now riding Garchomp Lv.50')
    await waitForChat('[LAND')
    await waitForChat('The mount is a real horse entity.')
    const mount = await waitUntil(() => bot.vehicle, 6000, 'the controlled horse mount')
    log(`mount entity: name=${mount.name} id=${mount.id} text=${entityText(mount).slice(0, 200)}`)
    if (mount.name && mount.name !== 'horse') {
      throw new Error(`LAN mount is not a real horse entity: ${mount.name}`)
    }
    let mountText = ''
    try {
      mountText = await waitUntil(() => {
        const text = entityText(mount)
        return text.includes('Garchomp Lv.50') && text.includes('(LAND)') ? text : null
      }, 5000, 'the horse mount Pokémon custom name')
    } catch (_) {
      mountText = entityText(mount)
    }
    if (!mountText.includes('Garchomp Lv.50') || !mountText.includes('(LAND)')) {
      throw new Error(`Horse mount is missing the Pokémon custom name: ${mountText.slice(0, 300)}`)
    }
    const mountDisplay = await waitForItemDisplay(mount.position, 3)
    if (!mountDisplay) throw new Error('Riding mount has no visible Pokémon ItemDisplay model')
    const mountDisplayId = mountDisplay.id
    await sleep(700)
    // The smoke world can contain other (wild) horses; select the one under
    // the rider instead of relying on the arbitrary @e iteration order.
    const selector = '@e[type=horse,limit=1,sort=nearest,distance=..8]'
    log(
      `bot position before move: ${bot.entity.position.x}, ${bot.entity.position.y}, ` +
      `${bot.entity.position.z}; mount position: ${mount.position.x}, ` +
      `${mount.position.y}, ${mount.position.z}`,
    )
    const before = await entityPosition(selector)
    log(`horse position before move: ${before.x}, ${before.y}, ${before.z}`)
    // The server refuses a vehicle move more than 0.25 blocks away from its
    // current position. A dropped packet would otherwise leave every later
    // absolute position farther than that and the mount would never move, so
    // drive from the server-confirmed position and retry each 0.125-block step.
    let current = before
    let sent = 0
    const moveDeadline = Date.now() + 20000
    while (current.x - before.x <= 2 && sent < 80 && Date.now() < moveDeadline) {
      bot._client.write('vehicle_move', {
        x: current.x + 0.125,
        y: current.y,
        z: current.z,
        yaw: 0,
        pitch: 0,
        onGround: true,
      })
      sent++
      await sleep(200)
      const reported = await entityPosition(selector)
      if (reported.x > current.x + 0.01) current = reported
    }
    await sleep(600)
    const after = await entityPosition(selector)
    log(`horse position after move: ${after.x}, ${after.y}, ${after.z} (packets sent: ${sent})`)
    if (!(after.x - before.x > 1.5)) {
      throw new Error(
        `The controlled horse entity did not move (before x=${before.x}, after x=${after.x}, packets=${sent})`,
      )
    }
    await command('/cobblemon dismount', 'Dismounted Garchomp Lv.50')
    await waitUntil(() => bot.vehicle == null, 12000, 'the player to leave the horse mount')
    await waitUntil(
      () => !bot.entities[mount.id] ||
        bot.entities[mount.id].isValid === false ||
        (bot.entities[mount.id].name && bot.entities[mount.id].name !== 'horse'),
      15000,
      'the horse mount entity to be removed',
    )
    await waitUntil(
      () => !bot.entities[mountDisplayId] ||
        bot.entities[mountDisplayId].isValid === false,
      12000,
      'the riding Pokémon ItemDisplay to be removed',
    )
    // The controlled mount moved server-side while the bot's own physics was
    // paused, so put the client back at the horse's verified position.
    clearChat()
    bot.chat(`/tp CobbleBot ${after.x.toFixed(2)} ${after.y.toFixed(2)} ${after.z.toFixed(2)}`)
    await waitUntil(
      () => bot.entity.position.distanceTo(
        new bot.entity.position.constructor(after.x, after.y, after.z),
      ) < 1.5,
      12000,
      'the bot to teleport after dismounting',
    )
    await sleep(400)
  })

  await step('keep only Pikachu in the party for later single-Pokemon steps', async () => {
    if (bot.vehicle) {
      clearChat()
      bot.chat('/cobblemon dismount')
      await waitUntil(() => bot.vehicle == null, 12000, 'the cleanup dismount')
      await sleep(600)
    }
    let window = await openWindow('/pokemon')
    let garchompSlot = -1
    for (let slot = 0; slot < 6; slot++) {
      const item = slotsOf(window)[slot]
      if (item && compact(itemText(item)).includes('garchomp')) {
        garchompSlot = slot
        break
      }
    }
    if (garchompSlot < 0 &&
        (!slotsOf(window)[18] || !compact(itemText(slotsOf(window)[18])).includes('garchomp'))) {
      closeWindow()
      await command('/pokemon give CobbleBot garchomp 50', 'Gave Garchomp Lv.50')
      await sleep(400)
      window = await openWindow('/pokemon')
      for (let slot = 0; slot < 6; slot++) {
        const item = slotsOf(window)[slot]
        if (item && compact(itemText(item)).includes('garchomp')) {
          garchompSlot = slot
          break
        }
      }
    }
    if (garchompSlot >= 0) {
      window = await clickSlotReopen(window, garchompSlot, 1, 'Moved Garchomp')
      if (!slotsOf(window)[18] ||
          !compact(itemText(slotsOf(window)[18])).includes('garchomp')) {
        throw new Error(`Garchomp was not moved into PC slot 1: ${describeWindow(window)}`)
      }
      if (slotsOf(window)[0] == null) {
        throw new Error(`Party slot 1 is empty after moving Garchomp: ${describeWindow(window)}`)
      }
    } else if (!slotsOf(window)[18] ||
               !compact(itemText(slotsOf(window)[18])).includes('garchomp')) {
      throw new Error(`Garchomp is in neither the party nor PC slot 1: ${describeWindow(window)}`)
    }
    closeWindow()
  })

  await step('PC GUI selection, swap, drag-and-drop, search and detailed screen', async () => {
    let mark = sounds.length
    let window = await openWindow('/pokemon')
    const title = windowTitle(window)
    if (!title.includes('Pokémon Storage')) {
      throw new Error(`Unexpected /pokemon GUI title: ${title}`)
    }
    await waitForSound('cobblemon:pc.on', 4000, mark)
    if (!slotsOf(window)[0]) {
      throw new Error(`Party slot 0 is empty in the /pokemon GUI: ${describeWindow(window)}`)
    }
    if (!slotsOf(window)[18]) {
      throw new Error(`PC slot 1 is empty in the /pokemon GUI: ${describeWindow(window)}`)
    }

    // Left click picks a Pokémon up onto the cursor (no immediate re-render).
    mark = sounds.length
    window = await clickSlotChat(window, 18, 0, 'Selected Garchomp Lv.50')
    if (slotsOf(window)[18] != null) {
      throw new Error(`PC slot 1 still has an item after selection: ${describeWindow(window)}`)
    }
    await waitForSound('cobblemon:pc.grab', 4000, mark)

    // Clicking a destination swaps the carried Pokémon with the clicked slot.
    mark = sounds.length
    window = await clickSlotReopen(window, 0, 0, 'Swapped Garchomp Lv.50')
    if (!compact(itemText(slotsOf(window)[0])).includes('garchomp')) {
      throw new Error(`Party slot 1 does not hold Garchomp after swap: ${describeWindow(window)}`)
    }
    if (!compact(itemText(slotsOf(window)[18])).includes('pikachu')) {
      throw new Error(`PC slot 1 does not hold Pikachu after swap: ${describeWindow(window)}`)
    }
    await waitForSound('cobblemon:pc.drop', 4000, mark)

    // Swap them back: select Pikachu in the PC and click the party slot.
    window = await clickSlotChat(window, 18, 0, 'Selected Pikachu Lv.10')
    window = await clickSlotReopen(window, 0, 0, 'Swapped Pikachu Lv.10')
    if (!compact(itemText(slotsOf(window)[0])).includes('pikachu')) {
      throw new Error(`Party slot 1 does not hold Pikachu after swap back: ${describeWindow(window)}`)
    }
    if (!compact(itemText(slotsOf(window)[18])).includes('garchomp')) {
      throw new Error(`PC slot 1 does not hold Garchomp after swap back: ${describeWindow(window)}`)
    }

    // Drag Garchomp over two party slots: Paper fires InventoryDragEvent for a
    // multi-slot drag and the plugin moves it to the first destination slot.
    window = await clickSlotChat(window, 18, 0, 'Selected Garchomp Lv.50')
    window = await dragSelected(window, [1, 2], 'Moved Garchomp Lv.50')
    const partySlot = [1, 2].find((slot) =>
      compact(itemText(slotsOf(window)[slot])).includes('garchomp'))
    if (partySlot == null) {
      throw new Error(`Garchomp is missing from the party after the drag: ${describeWindow(window)}`)
    }
    if (slotsOf(window)[18] != null) {
      throw new Error(`PC slot 1 still holds an item after the drag: ${describeWindow(window)}`)
    }
    // Shift-click Garchomp back into the PC.
    window = await clickSlotReopen(window, partySlot, 1, 'Moved Garchomp Lv.50')
    if (!compact(itemText(slotsOf(window)[18])).includes('garchomp')) {
      throw new Error(`Garchomp is not back in PC slot 1: ${describeWindow(window)}`)
    }
    if (slotsOf(window)[partySlot] != null) {
      throw new Error(`Party slot ${partySlot} is not empty after shifting Garchomp back`)
    }

    // Search button asks for chat input, filters Party and PC, opens details
    // for a search result and returns to the search results.
    clearChat()
    await bot.clickWindow(12, 0, 0)
    await waitForChat('Type a species, nickname, type, ability')
    await waitForNoWindow(5000)
    const searchPromise = waitForWindow(9000)
    clearChat()
    bot.chat('pikachu')
    window = await searchPromise
    if (!windowTitle(window).includes('Pokémon Search: pikachu (1/1)')) {
      throw new Error(`Unexpected search GUI title: ${windowTitle(window)}`)
    }
    if (!compact(itemText(slotsOf(window)[0])).includes('pikachu')) {
      throw new Error(`Search result slot 0 is not Pikachu: ${describeWindow(window)}`)
    }
    window = await clickSlotChat(window, 0, 0, 'Selected Pikachu Lv.10')
    if (slotsOf(window)[0] != null) {
      throw new Error(`Search slot 0 still has an item after selection: ${describeWindow(window)}`)
    }
    window = await clickSlotNewWindow(window, 48, 0)
    if (!windowTitle(window).includes('Pokémon Details: Pikachu')) {
      throw new Error(`Details button opened unexpected window: ${windowTitle(window)}`)
    }
    const detailSlots = slotsOf(window)
    if (!compact(itemText(detailSlots[0])).includes('pikachu')) {
      throw new Error(`Details screen has no selected Pokémon: ${describeWindow(window)}`)
    }
    if (!compact(itemText(detailSlots[9])).includes('hp')) {
      throw new Error(`Details screen has no HP stat entry: ${describeWindow(window)}`)
    }
    if (!compact(itemText(detailSlots[27])).includes('ability')) {
      throw new Error(`Details screen has no ability entry: ${describeWindow(window)}`)
    }
    if (!compact(itemText(detailSlots[45])).includes('back')) {
      throw new Error(`Details screen has no Back button: ${describeWindow(window)}`)
    }
    window = await clickSlotNewWindow(window, 45, 0)
    if (!windowTitle(window).includes('Pokémon Search: pikachu (1/1)')) {
      throw new Error(`Back from details did not return to search: ${windowTitle(window)}`)
    }
    await clickSlotClose(window, 53, 0)
    await waitForSound('cobblemon:pc.off', 4000, mark)

    // Selecting a stored Pokémon opens its detailed screen and Back returns to
    // the storage GUI.
    window = await openWindow('/pokemon')
    window = await clickSlotChat(window, 0, 0, 'Selected Pikachu Lv.10')
    window = await clickSlotNewWindow(window, 9, 0)
    if (!windowTitle(window).includes('Pokémon Details: Pikachu')) {
      throw new Error(`Details button on storage opened unexpected window: ${windowTitle(window)}`)
    }
    if (!compact(itemText(slotsOf(window)[18])).includes('move1')) {
      throw new Error(`Details screen has no move entry: ${describeWindow(window)}`)
    }
    window = await clickSlotNewWindow(window, 45, 0)
    if (!windowTitle(window).includes('Pokémon Storage')) {
      throw new Error(`Back from details did not return to storage: ${windowTitle(window)}`)
    }
    await clickSlotClose(window, 53, 0)
  })

  await step('PC block placed in world opens the PC GUI', async () => {
    await giveBlock('pc', 'PC')
    const item = await findInventoryItem((entry) => entry.name === 'ender_chest')
    await equipItem(item)
    const block = await placeHeldBlock('ender_chest', 2, 0)
    const windowPromise = waitForWindow(8000)
    await activateBlock(block)
    const window = await windowPromise
    if (!windowTitle(window).includes('Pokémon Storage')) {
      throw new Error(`PC block opened unexpected window: ${windowTitle(window)}`)
    }
    closeWindow()
  })

  await step('Healing Machine block heals the party', async () => {
    await giveBlock('healing_machine', 'Healing Machine')
    const item = await findInventoryItem((entry) => entry.name === 'blast_furnace')
    await equipItem(item)
    const block = await placeHeldBlock('blast_furnace', 0, 2)
    const mark = sounds.length
    clearChat()
    await activateBlock(block)
    await waitForChat('Healing Machine restored 1 party Pokémon')
    await waitForSound('cobblemon:block.healing_machine.active', 4000, mark)
  })

  await step('Pasture block GUI, deposit/withdraw and marker entity', async () => {
    await giveBlock('pasture', 'Pasture')
    const item = await findInventoryItem((entry) => entry.name === 'barrel')
    await equipItem(item)
    const block = await placeHeldBlock('barrel', -2, 0)
    let windowPromise = waitForWindow(8000)
    await activateBlock(block)
    let window = await windowPromise
    if (!windowTitle(window).includes('Pasture (')) {
      throw new Error(`Pasture block opened unexpected window: ${windowTitle(window)}`)
    }
    if (!slotsOf(window)[0]) throw new Error('Pasture GUI party slot 0 is empty')
    windowPromise = waitForWindow(8000)
    clearChat()
    await bot.clickWindow(0, 0, 0)
    await waitForChat('to the Pasture')
    window = await windowPromise
    if (!windowTitle(window).includes('Pasture (1/16)')) {
      throw new Error(`Pasture did not update after deposit: ${windowTitle(window)}`)
    }
    const marker = await waitForArmorStand((entity) => entityText(entity).includes('Pasture:'))
    if (!marker) throw new Error('Pasture marker entity missing')
    const pastureDisplay = await waitForItemDisplay(marker.position, 2)
    if (!pastureDisplay) throw new Error('Pasture marker has no visible Pokémon ItemDisplay model')
    if (!slotsOf(window)[9]) throw new Error('Pasture GUI slot 9 is empty after deposit')
    windowPromise = waitForWindow(8000)
    clearChat()
    await bot.clickWindow(9, 0, 0)
    await waitForChat('Withdrew Pikachu Lv.10')
    window = await windowPromise
    closeWindow()
  })

  await step('TM Machine block GUI and crafting a TM', async () => {
    await giveBlock('tm_machine', 'TM Machine')
    const item = await findInventoryItem((entry) => entry.name === 'furnace')
    await equipItem(item)
    const block = await placeHeldBlock('furnace', 0, -2)
    let windowPromise = waitForWindow(8000)
    await activateBlock(block)
    let window = await windowPromise
    if (!windowTitle(window).includes('TM Machine')) {
      throw new Error(`TM Machine opened unexpected window: ${windowTitle(window)}`)
    }
    if (!slotsOf(window)[0]) throw new Error('TM Machine page has no TM entries')
    clearChat()
    await bot.clickWindow(0, 0, 0)
    await waitForChat('Missing for TM:')
    closeWindow()

    const mark = sounds.length
    await giveGameItem('blank_tm', 1)
    await giveGameItem('electric_gem', 9)
    await giveGameItem('magnet', 1)
    windowPromise = waitForWindow(8000)
    clearChat()
    bot.chat('/cobblemon tmmachine')
    window = await windowPromise
    await waitForSound('cobblemon:block.tm_machine.open', 4000, mark)
    const findThunderbolt = (current) => slotsOf(current).findIndex((slot) =>
      compact(itemText(slot)).includes('thunderbolt'),
    )
    let thunderSlot = findThunderbolt(window)
    let pages = 0
    while (thunderSlot < 0 && pages < 12) {
      const nextPage = slotsOf(window)[50]
      if (!nextPage || !compact(itemText(nextPage)).includes('nextpage')) {
        throw new Error('TM Machine has no next page button while looking for Thunderbolt')
      }
      window = await clickSlotNewWindow(window, 50, 0)
      thunderSlot = findThunderbolt(window)
      pages++
    }
    if (thunderSlot < 0) throw new Error('Thunderbolt TM entry is missing from the TM Machine GUI')
    window = await clickSlotReopen(window, thunderSlot, 0, 'Crafted TM: Thunderbolt')
    await waitForSound('cobblemon:block.tm_machine.craft', 4000, mark)
    closeWindow()
    const crafted = await findInventoryItem((entry) =>
      entry.name === 'paper' && compact(itemText(entry)).includes('thunderbolt'),
    )
    await equipItem(crafted)
    await command('/cobblemon tm 1 thunderbolt', 'Taught thunderbolt to Pikachu')
    await waitForSound('cobblemon:item.tm.use', 4000, mark)
  })

  await step('Campfire Pot block accepts ingredients and cooks', async () => {
    const mark = sounds.length
    await giveBlock('campfire_pot', 'Campfire Pot')
    const potItem = await findInventoryItem((entry) => entry.name === 'campfire')
    await equipItem(potItem)
    const block = await placeHeldBlock('campfire', 2, 2)
    await giveGameItem('medicinal_brew', 1)
    await giveGameItem('oran_berry', 1)
    const brew = await findInventoryItem((entry) =>
      entry.name === 'paper' && compact(itemText(entry)).includes('medicinalbrew'),
    )
    await equipItem(brew)
    clearChat()
    await activateBlock(block)
    await waitForChat('Added cobblemon:medicinalbrew to the Campfire Pot')
    await waitForSound('cobblemon:block.campfire_pot.set', 4000, mark)
    const berry = await findInventoryItem((entry) =>
      entry.name === 'paper' && compact(itemText(entry)).includes('oranberry'),
    )
    await equipItem(berry)
    clearChat()
    await activateBlock(block)
    await waitForChat('Added seasoning Oranberry to the Campfire Pot')
    bot.setControlState('sneak', true)
    await sleep(200)
    clearChat()
    await activateBlock(block)
    await waitForChat('Cooked potion x1')
    await waitForSound('cobblemon:block.campfire_pot.cook', 4000, mark)
    bot.setControlState('sneak', false)
    await sleep(400)
    await findInventoryItem((entry) =>
      entry.name === 'paper' && compact(itemText(entry)).includes('potion'),
    )
  })

  await step('NPC world entity interaction starts a trainer battle', async () => {
    await command('/cobblemon npc spawn standard', 'Spawned trainer')
    const npc = await waitForArmorStand((entity) => entityText(entity).includes('Trainer'))
    if (!npc) throw new Error('Interactive NPC ArmorStand was not spawned in the world')
    const npcDisplay = await waitForItemDisplay(npc.position, 3)
    if (!npcDisplay) throw new Error('NPC trainer has no visible trainer ItemDisplay model')
    await tpNear(npc, 2.0)
    clearChat()
    await activateEntity(npc)
    await waitForChat('challenged you with')
    await command('/battle status', 'Battle ')
    await forfeitBattle()
    await command('/cobblemon npc list', 'standard')
    await command('/cobblemon npc remove standard', 'Removed trainer')
    await sleep(700)
    const remaining = armorStandsNear().filter((entity) => entityText(entity).includes('Trainer'))
    if (remaining.length > 0) throw new Error('NPC ArmorStand was not removed')
  })

  await step('wild battle command, battle GUI, ball throw and capture', async () => {
    const mark = sounds.length
    await giveBall('master_ball', 1)
    const windowPromise = waitForWindow(9000)
    await command('/pokemon battle 1 pidgey 5', 'A wild Pidgey Lv.5 appeared!')
    await waitForBattle()
    const window = await windowPromise
    if (!windowTitle(window).includes('Battle')) {
      throw new Error(`Battle GUI has unexpected title: ${windowTitle(window)}`)
    }
    const hasMoveOrStatus = slotsOf(window).some((slot) => slot != null)
    if (!hasMoveOrStatus) throw new Error('Battle GUI has no move/Pokémon items')
    clearChat()
    bot.chat('/battle catch master_ball')
    await waitForChat('You caught Pidgey', 12000)
    await waitForSound('cobblemon:poke_ball.throw', 4000, mark)
    await waitUntil(() => bot.currentWindow == null, 6000, 'the battle GUI to close')
  })

  await step('capture command places a caught Pokémon', async () => {
    await command(
      '/pokemon catch CobbleBot pikachu 5 master_ball',
      'caught.',
    )
    await waitForChat('Caught Pikachu Lv.5')
  })

  await step('wild spawner marker starts a battle', async () => {
    let wild = null
    const deadline = Date.now() + 25000
    while (Date.now() < deadline && !wild) {
      wild = armorStandsNear(bot.entity.position, 32).find((entity) => {
        const text = entityText(entity)
        return text.includes('Lv.') &&
          !text.includes('Trainer') &&
          !text.includes('Pasture:') &&
          !text.includes('(LAND)') &&
          !text.includes('(AIR)') &&
          !text.includes('(LIQUID)')
      })
      if (!wild) await sleep(500)
    }
    if (!wild) {
      const labels = armorStandsNear(bot.entity.position, 32)
        .map((entity) => entityText(entity)).slice(0, 12)
      throw new Error(`No wild spawn marker appeared. Nearby: ${labels.join(' | ') || '<none>'}`)
    }
    log(`wild marker: ${entityText(wild)}`)
    clearChat()
    bot.chat('/execute if entity @e[tag=cobblemonpaper_wild,distance=..32] run say WILD_BEHAVIOUR_TRACKED')
    await waitForChat('WILD_BEHAVIOUR_TRACKED', 4000)
    const wildDisplay = await waitForItemDisplay(() => wild.position, 2)
    if (!wildDisplay) throw new Error('Wild Pokémon marker has no visible ItemDisplay model')
    await tpNear(wild, 2.0)
    clearChat()
    await activateEntity(wild)
    await waitForBattle()
    await forfeitBattle()
  })

  await step('throwing a Poké Ball at a wild marker captures it', async () => {
    const mark = sounds.length
    await giveBall('master_ball', 1)
    const ball = await findInventoryItem((entry) =>
      entry.name === 'snowball' && compact(itemText(entry)).includes('masterball'),
    )
    await equipItem(ball)
    const wild = await waitForWildMarker(25000)
    log(`world capture target: ${entityText(wild)}`)
    await tpNear(wild, 2.0)
    clearChat()
    await activateEntity(wild)
    await waitForChat('Gotcha!', 8000)
    await waitForSound('cobblemon:poke_ball.capture_succeeded', 4000, mark)
    await waitUntil(
      () => armorStandsNear(bot.entity.position, 32).every((entity) => entity !== wild || !entity.isValid),
      6000,
      'the captured wild marker to be removed',
    )
  })

  const legacyRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'cobblemon-legacy-'))
  await step('legacy world, MongoDB and SNBT migration commands', async () => {
    const playerUuid = (bot.player && bot.player.uuid) || bot.uuid
    if (!playerUuid) throw new Error('Could not read the bot UUID for legacy files')
    const hex = playerUuid.replace(/-/g, '')
    const legacyDir = path.join(legacyRoot, 'world')
    const partyDir = path.join(legacyDir, 'pokemon', 'playerpartystore', hex.slice(0, 2))
    const pcDir = path.join(legacyDir, 'pokemon', 'pcstore', hex.slice(0, 2))
    fs.mkdirSync(partyDir, { recursive: true })
    fs.mkdirSync(pcDir, { recursive: true })
    const partyStore = {
      SlotCount: 1,
      Slot0: {
        UUID: [1, 2, 3, 4],
        Species: 'cobblemon:bulbasaur',
        Level: 7,
        IVs: { Base: { HP: 31, Speed: 30 } },
        MoveSet: [{ MoveName: 'tackle', MovePP: 35 }],
        Ability: { AbilityName: 'overgrow' },
      },
    }
    const pcStore = {
      BoxCount: 1,
      Box0: {
        BoxName: 'Legacy Box',
        Slot0: {
          UUID: 'bbbbbbbb-1111-2222-3333-444444444444',
          Species: 'cobblemon:charmander',
          Level: 10,
          IVs: { Base: { Attack: 31 } },
          Ability: { AbilityName: 'blaze' },
        },
      },
    }
    fs.writeFileSync(path.join(partyDir, `${playerUuid}.json`), JSON.stringify(partyStore))
    fs.writeFileSync(path.join(pcDir, `${playerUuid}.json`), JSON.stringify(pcStore))
    const mongoFile = path.join(legacyRoot, 'mongo-export.jsonl')
    fs.writeFileSync(
      mongoFile,
      JSON.stringify({
        species: 'cobblemon:squirtle',
        level: { $numberInt: '9' },
        IVs: { HP: { $numberInt: '31' } },
        Ability: { AbilityName: 'torrent' },
      }) + '\n',
    )
    fs.writeFileSync(
      path.join(partyDir, `zzlegacy-${playerUuid}.dat`),
      legacyPokemonNbt(),
    )
    await command(
      `/cobblemon migrate world ${legacyDir}`,
      'Migration finished: 3 files, 3 Pokémon found, 2 imported',
      15000,
    )
    await command(
      `/cobblemon migrate world ${legacyDir}`,
      'Migration finished: 3 files, 3 Pokémon found, 0 imported',
      15000,
    )
    await command(
      `/cobblemon migrate db CobbleBot ${mongoFile}`,
      'Migration finished: 1 files, 1 Pokémon found, 1 imported',
      15000,
    )
    await command('/pokemon info party 5', 'Party slot 5:')
    await waitForChat('Charmander Lv.10')
    await command('/pokemon info party 6', 'Party slot 6:')
    await waitForChat('Bulbasaur Lv.7')
    const window = await openWindow('/pokemon')
    const slots = slotsOf(window)
    if (!slots[19] || !compact(itemText(slots[19])).includes('squirtle')) {
      throw new Error(`Migrated Squirtle is missing from PC slot 2: ${describeWindow(window)}`)
    }
    if (!slots[5] || !compact(itemText(slots[5])).includes('bulbasaur')) {
      throw new Error(`Migrated Bulbasaur is missing from party slot 6: ${describeWindow(window)}`)
    }
    closeWindow()
  })

  await step('doubles trainer battle GUI chooses moves for both actives and targets', async () => {
    await command('/pokemon heal', 'Healed 6 party Pokémon.')
    const windowPromise = waitForWindow(10000)
    await command(
      '/cobblemon trainer standard doubles',
      'challenged you with 6 Pokémon in a doubles battle!',
    )
    const window = await windowPromise
    const title = windowTitle(window)
    if (!title.includes('Battle') || !title.includes('(Doubles)')) {
      throw new Error(`Doubles battle GUI has unexpected title: ${title}`)
    }
    const slots = slotsOf(window)
    // Both active rows must offer at least their first move: the Pokémon on the
    // field can know fewer than four moves.
    for (const slot of [0, 9]) {
      if (!slots[slot]) throw new Error(`Doubles battle GUI move slot ${slot} is empty`)
    }
    for (const slot of [8, 17, 18, 19, 20, 21, 22, 23, 27, 28, 29, 30]) {
      if (!slots[slot]) throw new Error(`Doubles battle GUI slot ${slot} is empty`)
    }
    if (!compact(itemText(slots[8])).includes('active1') ||
        !compact(itemText(slots[17])).includes('active2')) {
      throw new Error(`Doubles active info icons are missing: ${describeWindow(window)}`)
    }

    // Change the move target to foe 2 (+2); the battle GUI re-renders with it.
    let reopened = await clickSlotNewWindow(window, 28, 0)
    if (!itemText(slotsOf(reopened)[0]).includes('+2')) {
      throw new Error(`Target selection is missing from move names: ${describeWindow(reopened)}`)
    }
    const targetTitle = windowTitle(reopened)
    if (!targetTitle.includes('(Doubles)')) {
      throw new Error(`Target click reopened an unexpected window: ${targetTitle}`)
    }

    // Click a move for active slot 1, then for active slot 2.
    clearChat()
    await bot.clickWindow(0, 0, 0)
    await waitForChat('Choose a move for active Pokémon 2.', 6000)
    clearChat()
    await bot.clickWindow(9, 0, 0)
    const outcomeDeadline = Date.now() + 12000
    let resolved = false
    while (Date.now() < outcomeDeadline) {
      const invalid = messages.find((message) => message.includes('[Invalid choice]'))
      if (invalid) throw new Error(`Showdown rejected the doubles choice: ${invalid}`)
      if (messages.some((message) =>
        message.includes('Turn 2') || message.includes('Your turn!'))) {
        resolved = true
        break
      }
      await sleep(100)
    }
    if (!resolved) {
      throw new Error(
        `The doubles turn did not resolve. Recent: ${messages.slice(-6).join(' | ') || '<none>'}`,
      )
    }
    await forfeitBattle()
    await waitUntil(() => bot.currentWindow == null, 6000, 'the doubles battle GUI to close')
  })

  await step('duel invitation, two-click selection, waiting screen and countdown', async () => {
    await command('/pokemon heal', 'Healed 6 party Pokémon.')
    const target = await connectAuxiliaryBot('DuelBot')
    try {
      await sleep(1000)
      let gavePokemon = false
      for (let attempt = 0; attempt < 10 && !gavePokemon; attempt++) {
        clearChat()
        bot.chat('/pokemon give DuelBot pikachu 10')
        try {
          await waitForChat('Gave Pikachu Lv.10', 2500)
          gavePokemon = true
        } catch {
          await sleep(700)
        }
      }
      if (!gavePokemon) {
        throw new Error('Could not give DuelBot a party Pokémon')
      }
      await waitUntil(
        () => target.messages.some((line) => line.includes('You received Pikachu Lv.10')),
        6000,
        'DuelBot to receive a party Pokémon',
      )
      await sleep(500)
      clearChat()
      bot.chat('/duel DuelBot')
      await waitForChat('Duel invitation sent to DuelBot', 6000)
      await waitUntil(
        () => target.messages.some((line) => line.includes('challenged you to a duel')),
        6000,
        'the target duel challenge message',
      )
      await waitUntil(
        () => target.bot.currentWindow != null &&
          windowTitle(target.bot.currentWindow).includes('Duel invitation from CobbleBot'),
        6000,
        'the duel invitation screen on DuelBot',
      )
      const requesterWindowPromise = waitForWindow(9000)
      try {
        await target.bot.clickWindow(11, 0, 0)
      } catch (error) {
        log(`DuelBot accept click response: ${error.message}`)
      }
      const requesterWindow = await requesterWindowPromise
      await waitForChat('Duel accepted! Choose a Pokémon', 6000)
      if (!windowTitle(requesterWindow).includes('Pokémon Storage')) {
        throw new Error(`Accept did not open the existing storage GUI: ${windowTitle(requesterWindow)}`)
      }
      await waitUntil(
        () => target.messages.some((line) => line.includes('Duel accepted! Choose a Pokémon')),
        6000,
        'DuelBot to receive the selection prompt',
      )
      await waitUntil(
        () => target.bot.currentWindow != null &&
          windowTitle(target.bot.currentWindow).includes('Pokémon Storage'),
        6000,
        'the duel selection GUI on DuelBot',
      )
      const slots = slotsOf(requesterWindow)
      let chosen = -1
      for (let slot = 0; slot < 6; slot++) {
        if (slots[slot]) {
          chosen = slot
          break
        }
      }
      if (chosen < 0) {
        throw new Error(`The duel selection GUI has no party Pokémon: ${describeWindow(requesterWindow)}`)
      }
      const targetSlots = slotsOf(target.bot.currentWindow)
      let targetChosen = -1
      for (let slot = 0; slot < 6; slot++) {
        if (targetSlots[slot]) {
          targetChosen = slot
          break
        }
      }
      if (targetChosen < 0) {
        throw new Error(`DuelBot selection GUI has no party Pokémon: ${describeWindow(target.bot.currentWindow)}`)
      }

      // First click highlights and rerenders the existing storage GUI; the
      // second click on the same Pokémon confirms the locked choice.
      clearChat()
      const refreshed = waitForWindow(6000)
      try {
        await bot.clickWindow(chosen, 0, 0)
      } catch (error) {
        log(`duel highlight click response: ${error.message}`)
      }
      await refreshed
      try {
        await bot.clickWindow(chosen, 0, 0)
      } catch (error) {
        log(`duel confirm click response: ${error.message}`)
      }
      await waitForChat('Selection confirmed', 6000)
      await waitUntil(
        () => bot.currentWindow != null && windowTitle(bot.currentWindow).includes('Duel — Waiting'),
        6000,
        'the duel waiting screen with the opponent still choosing',
      )

      const targetRefreshed = waitForBotWindow(target.bot, 6000)
      try {
        await target.bot.clickWindow(targetChosen, 0, 0)
      } catch (error) {
        log(`DuelBot highlight click response: ${error.message}`)
      }
      await targetRefreshed
      try {
        await target.bot.clickWindow(targetChosen, 0, 0)
      } catch (error) {
        log(`DuelBot confirm click response: ${error.message}`)
      }
      await waitUntil(
        () => target.messages.some((line) => line.includes('Selection confirmed')),
        6000,
        'DuelBot to confirm the selection',
      )
      await waitUntil(
        () => bot.currentWindow != null && windowTitle(bot.currentWindow).includes('Starting in'),
        6000,
        'the shared duel countdown screen',
      )
      await waitForChat('Both players confirmed!', 6000)
      const countdownTitle = windowTitle(bot.currentWindow)
      if (!/Starting in [1-5]s/.test(countdownTitle)) {
        throw new Error(`Unexpected duel countdown title: ${countdownTitle}`)
      }
      await waitForChat('Teleporting both players to Duels', 12000)
      await waitUntil(() => bot.currentWindow == null, 6000, 'the duel countdown screen to close')
      await waitUntil(
        () => target.bot.currentWindow == null,
        6000,
        'DuelBot countdown screen to close',
      )
      log('Duel invitation, two-click selection, waiting screen and shared countdown passed')
    } finally {
      try {
        target.bot.quit()
      } catch (_) {
        // The auxiliary bot is already disconnected.
      }
      await sleep(500)
    }
  })

  closeWindow()
  bot.quit()
  await sleep(1000)
  if (failures.length > 0) {
    console.error(`CLIENT_SMOKE_RESULT FAILED (${failures.length})`)
    for (const failure of failures) console.error(`  - ${failure}`)
    process.exit(1)
  }
  console.log('CLIENT_SMOKE_RESULT PASSED')
  process.exit(0)
}

main().catch(async (error) => {
  console.error(`CLIENT_SMOKE_RESULT CRASHED: ${error.stack || error.message}`)
  try {
    closeWindow()
    bot.quit()
  } catch {
    // Ignore cleanup errors.
  }
  await sleep(500)
  process.exit(1)
})
