// Real client verification for the Cobblemon Paper Port.
// Connects a mineflayer bot to the offline-mode Paper smoke server and verifies:
// GUI windows and clicks, chat commands, world blocks, NPC trainer entities,
// riding, cooking, TM Machine crafting, wild spawn markers and capture.
import mineflayer from 'mineflayer'

const HOST = process.env.MC_HOST || '127.0.0.1'
const PORT = Number(process.env.MC_PORT || '25565')
const USERNAME = process.env.MC_USER || 'CobbleBot'
const VERSION = process.env.MC_VERSION || '1.21.11'
const START = Date.now()

function log(message) {
  const seconds = ((Date.now() - START) / 1000).toFixed(1)
  console.log(`[client-smoke +${seconds}s] ${message}`)
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

const bot = mineflayer.createBot({
  host: HOST,
  port: PORT,
  username: USERNAME,
  version: VERSION,
  auth: 'offline',
})

const messages = []
bot.on('message', (message) => {
  const text = message.toString()
  messages.push(text)
  log(`chat: ${text}`)
})
bot.on('kicked', (reason) => log(`kicked: ${reason}`))
bot.on('error', (error) => log(`error: ${error.message}`))
bot.on('death', () => log('bot died'))
bot.on('end', (reason) => log(`disconnected: ${reason}`))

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

function closeWindow() {
  try {
    if (bot.currentWindow) bot.closeWindow(bot.currentWindow)
  } catch (error) {
    log(`closeWindow: ${error.message}`)
  }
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
    `[0]=${describeItem(slots[0])} [7]=${describeItem(slots[7])} [18]=${describeItem(slots[18])}`
}

async function clickSlotAndWait(window, slot, mode, expectedChat, timeoutMs = 8000) {
  const previousId = window?.id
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
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const current = bot.currentWindow
    if (current && current.id !== previousId) {
      await sleep(200)
      return current
    }
    await sleep(100)
  }
  throw new Error(
    `Window did not reopen after clicking slot ${slot} (${expectedChat}): previous=${previousId}, ` +
    `${describeWindow(bot.currentWindow)}`,
  )
}

function windowTitle(window) {
  return flattenText(window?.title)
}

function slotsOf(window) {
  return window?.slots || []
}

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
  const deadline = Date.now() + 10000
  while (Date.now() < deadline) {
    if (messages.some((message) =>
      message.includes('forfeited') || message.includes('not in a battle') ||
      message.includes('The battle ended') || message.includes('You won the battle') ||
      message.includes('You lost the battle') || message.includes('You fled') ||
      message.includes('draw'))) {
      await sleep(700)
      return
    }
    await sleep(100)
  }
  throw new Error(`Forfeit produced no result. Recent: ${messages.slice(-6).join(' | ')}`)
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
      await waitForChat('Gave Pikachu Lv.10', 2500)
      return true
    } catch {
      if (messages.some((message) => message.includes('Party slot 1'))) return true
      await sleep(1000)
    }
  }
  throw new Error('Could not give a Pokémon (operator/admin not ready)')
}

async function openWindow(cmd) {
  const windowPromise = waitForWindow(9000)
  clearChat()
  bot.chat(cmd.startsWith('/') ? cmd : `/${cmd}`)
  return await windowPromise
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
  await sleep(3000)
  await waitForPartyData()
  await ensureAdmin()
  await sleep(500)

  await step('pokemon info command', async () => {
    await command('/pokemon info party 1', 'Party slot 1:')
    await waitForChat('IVs:')
  })

  await step('pokemon GUI window and move between party and PC', async () => {
    let window = await openWindow('/pokemon')
    const title = windowTitle(window)
    if (!title.includes('Pokémon Storage')) {
      throw new Error(`Unexpected /pokemon GUI title: ${title}`)
    }
    if (!slotsOf(window)[0]) {
      throw new Error(`Party slot 0 is empty in the /pokemon GUI: ${describeWindow(window)}`)
    }
    // The Pokédex button opens the Pokédex GUI.
    const pokedexPromise = waitForWindow(8000)
    clearChat()
    await bot.clickWindow(7, 0, 0)
    const pokedexWindow = await pokedexPromise
    if (!windowTitle(pokedexWindow).includes('Pokédex')) {
      throw new Error(`Pokédex button opened unexpected window: ${windowTitle(pokedexWindow)}`)
    }
    closeWindow()

    window = await openWindow('/pokemon')
    // Shift-click Pikachu (party slot 1) into PC box 1 slot 1.
    window = await clickSlotAndWait(window, 0, 1, 'Moved Pikachu')
    if (!slotsOf(window)[18]) {
      throw new Error(`PC slot 1 is empty after the shift-click move: ${describeWindow(window)}`)
    }
    // Select the PC Pokémon, clear the selection, then move it back by
    // selecting it and clicking the empty party slot.
    window = await clickSlotAndWait(window, 18, 0, 'Selected Pikachu')
    window = await clickSlotAndWait(window, 18, 0, 'Selection cleared.')
    window = await clickSlotAndWait(window, 18, 0, 'Selected Pikachu')
    window = await clickSlotAndWait(window, 0, 0, 'Moved Pikachu')
    if (!slotsOf(window)[0]) {
      throw new Error(`Party slot 1 is empty after moving back: ${describeWindow(window)}`)
    }
    if (slotsOf(window)[18]) {
      throw new Error(`PC slot 1 is not empty after moving back: ${describeWindow(window)}`)
    }
    closeWindow()
  })

  await step('pc GUI window', async () => {
    const window = await openWindow('/pc')
    const title = windowTitle(window)
    if (!title.includes('Pokémon Storage')) {
      throw new Error(`Unexpected /pc GUI title: ${title}`)
    }
    if (!slotsOf(window)[49]) throw new Error('PC box info button missing')
    closeWindow()
  })

  await step('pokedex GUI list and detail click', async () => {
    let window = await openWindow('/pokedex')
    if (!windowTitle(window).includes('Pokédex')) {
      throw new Error(`Unexpected /pokedex GUI title: ${windowTitle(window)}`)
    }
    let windowPromise = waitForWindow(8000)
    clearChat()
    await bot.clickWindow(0, 0, 0)
    window = await windowPromise
    const detailTitle = windowTitle(window)
    if (!detailTitle.includes('Pokédex')) {
      throw new Error(`Unexpected Pokédex detail title: ${detailTitle}`)
    }
    if (!slotsOf(window)[0]) throw new Error('Pokédex detail page has no species entries')
    clearChat()
    await bot.clickWindow(0, 0, 0)
    await waitForChat('Types:')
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
    await command('/cobblemon usecooked 1', 'Applied riding boosts to Pikachu Lv.10')
  })

  await step('riding command, marker entity and dismount', async () => {
    // Pikachu has no original riding data; Garchomp has LAND, LIQUID and AIR.
    await command('/pokemon give CobbleBot garchomp 50', 'Gave Garchomp Lv.50')
    await sleep(400)
    await command('/cobblemon ride 2', 'Now riding Garchomp Lv.50')
    await waitForChat('LAND')
    const marker = await waitForArmorStand((entity) => entityText(entity).includes('(LAND)'))
    if (!marker) throw new Error('Riding marker entity missing')
    await command('/cobblemon dismount', 'Dismounted Garchomp Lv.50')
    await sleep(700)
    const remaining = armorStandsNear().filter((entity) => entityText(entity).includes('(LAND)'))
    if (remaining.length > 0) throw new Error('Riding marker was not removed on dismount')
    // Keep only Pikachu in the party for the later single-Pokémon steps.
    const window = await openWindow('/pokemon')
    const moved = await clickSlotAndWait(window, 1, 1, 'Moved Garchomp')
    if (!slotsOf(moved)[18]) {
      throw new Error(`Garchomp was not moved into PC slot 1: ${describeWindow(moved)}`)
    }
    closeWindow()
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
    clearChat()
    await activateBlock(block)
    await waitForChat('Healing Machine restored 1 party Pokémon')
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

    await giveGameItem('blank_tm', 1)
    await giveGameItem('electric_gem', 9)
    await giveGameItem('magnet', 1)
    windowPromise = waitForWindow(8000)
    clearChat()
    bot.chat('/cobblemon tmmachine')
    window = await windowPromise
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
      windowPromise = waitForWindow(8000)
      clearChat()
      await bot.clickWindow(50, 0, 0)
      window = await windowPromise
      thunderSlot = findThunderbolt(window)
      pages++
    }
    if (thunderSlot < 0) throw new Error('Thunderbolt TM entry is missing from the TM Machine GUI')
    clearChat()
    await bot.clickWindow(thunderSlot, 0, 0)
    await waitForChat('Crafted TM: Thunderbolt')
    await sleep(500)
    closeWindow()
    const crafted = await findInventoryItem((entry) =>
      entry.name === 'paper' && compact(itemText(entry)).includes('thunderbolt'),
    )
    await equipItem(crafted)
    await command('/cobblemon tm 1 thunderbolt', 'Taught thunderbolt to Pikachu')
  })

  await step('Campfire Pot block accepts ingredients and cooks', async () => {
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

  await step('wild battle command, battle GUI and forfeit', async () => {
    await command('/pokemon battle 1 pidgey 5', 'A wild Pidgey Lv.5 appeared!')
    await waitForBattle()
    const windowPromise = waitForWindow(9000)
    clearChat()
    bot.chat('/battle')
    const window = await windowPromise
    if (!windowTitle(window).includes('Battle')) {
      throw new Error(`Battle GUI has unexpected title: ${windowTitle(window)}`)
    }
    const hasMoveOrStatus = slotsOf(window).some((slot) => slot != null)
    if (!hasMoveOrStatus) throw new Error('Battle GUI has no move/Pokémon items')
    closeWindow()
    await forfeitBattle()
  })

  await step('capture command places a caught Pokémon', async () => {
    await command(
      '/pokemon catch CobbleBot pikachu 5 master_ball',
      'caught.',
    )
    await waitForChat('Caught Pikachu Lv.5')
  })

  await step('wild spawner marker visible in the world and starts a battle', async () => {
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
    await tpNear(wild, 2.0)
    clearChat()
    await activateEntity(wild)
    await waitForBattle()
    await forfeitBattle()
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
