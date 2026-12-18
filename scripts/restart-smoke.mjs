// Real client verification after a Paper restart on the same world and MySQL
// database: connects with mineflayer and checks that saved Pokémon data and
// Pokédex progress are loaded again.
import mineflayer from 'mineflayer'

const HOST = process.env.MC_HOST || '127.0.0.1'
const PORT = Number(process.env.MC_PORT || '25565')
const USERNAME = process.env.MC_USER || 'CobbleBot'
const VERSION = process.env.MC_VERSION || '1.21.11'
const START = Date.now()

function log(message) {
  const seconds = ((Date.now() - START) / 1000).toFixed(1)
  console.log(`[restart-smoke +${seconds}s] ${message}`)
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
bot.on('end', (reason) => log(`disconnected: ${reason}`))
bot._client.on('resource_pack_send', (packet) => {
  try {
    if (packet && packet.uuid) {
      bot._client.write('resource_pack_receive', { uuid: packet.uuid, result: 3 })
      bot._client.write('resource_pack_receive', { uuid: packet.uuid, result: 0 })
    } else if (packet && packet.hash) {
      bot._client.write('resource_pack_receive', { hash: packet.hash, result: 3 })
      bot._client.write('resource_pack_receive', { hash: packet.hash, result: 0 })
    }
  } catch (error) {
    log(`resource pack response failed: ${error.message}`)
  }
})

function clearChat() {
  messages.length = 0
}

async function waitForChat(text, timeoutMs = 8000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const line = messages.find((message) => message.includes(text))
    if (line) return line
    await sleep(100)
  }
  throw new Error(
    `Timed out waiting for chat "${text}". Recent: ${messages.slice(-6).join(' | ') || '<none>'}`,
  )
}

async function command(text, expect, timeoutMs = 8000) {
  clearChat()
  bot.chat(text)
  return waitForChat(expect, timeoutMs)
}

async function waitForSpawn(timeoutMs = 60000) {
  if (bot.entity) return
  await new Promise((resolve, reject) => {
    const timer = setTimeout(
      () => reject(new Error('Timed out waiting for the bot to spawn')),
      timeoutMs,
    )
    bot.once('spawn', () => {
      clearTimeout(timer)
      resolve()
    })
  })
}

let failed = false
try {
  await waitForSpawn()
  log('Spawned after the server restart')
  await sleep(2500)
  await command('/pokemon list', 'Party (6/6)')
  await command('/pokemon info pc 2', 'Squirtle Lv.9')
  await command('/pokemon info party 1', 'IVs:')
  if (!messages.some((message) => message.includes('Pikachu Lv.10'))) {
    throw new Error(`Saved party slot 1 was not restored: ${messages.slice(-8).join(' | ')}`)
  }
  if (!messages.some((message) => message.includes('Nickname: Sparky'))) {
    throw new Error(`Saved nickname was not restored: ${messages.slice(-8).join(' | ')}`)
  }
  clearChat()
  bot.chat('/pokemon dex')
  const dexLine = await waitForChat('kanto:')
  const counts = /kanto:\s+(\d+)\/151 seen, (\d+)\/151 caught/.exec(dexLine)
  if (!counts || (Number(counts[1]) === 0 && Number(counts[2]) === 0)) {
    throw new Error(`Pokédex progress was not restored after restart: ${dexLine}`)
  }
  await command('/pokemon heal', 'Healed 6 party Pokémon.')
  log('Saved party, PC, nickname, Pokédex progress and healing survived the restart')
} catch (error) {
  failed = true
  log(`FAIL ${error.message}`)
} finally {
  log(failed ? 'RESTART_SMOKE_RESULT FAILED' : 'RESTART_SMOKE_RESULT PASSED')
  try {
    bot.quit()
  } catch (_) {
    // The bot is already disconnected.
  }
  await sleep(300)
  process.exit(failed ? 1 : 0)
}
