// Compatible with the Baileys API pinned in runtime/upstreams.lock.
import { mkdir, rename, writeFile, rm } from 'node:fs/promises'
import { join } from 'node:path'
import { randomUUID } from 'node:crypto'

const activeSockets = new Map()

export function kynhostAuthState(useMultiFileAuthState, fallback) {
  return useMultiFileAuthState(process.env.KYNHOST_AUTH_DIR || fallback)
}

export async function attachKynHostLink(socket, saveCredentials, phone) {
  if (phone && !/^\d{8,15}$/.test(phone)) throw new Error('Invalid pairing phone number')
  socket.ev.on('creds.update', saveCredentials)
  const directory = process.env.KYNHOST_LINK_DIR
  if (!directory) return
  const state = join(directory, 'link.json')
  const temporary = join(directory, 'link-' + randomUUID() + '.tmp')
  const owner = Symbol()
  activeSockets.set(directory, owner)
  let requested = false
  let pending = mkdir(directory, { recursive: true, mode: 0o700 }).then(async () => {
    if (activeSockets.get(directory) === owner) await rm(state, { force: true })
  })
  pending.catch(error => console.error('KynHost link setup failed:', error.name))
  socket.ev.on('connection.update', event => {
    pending = pending.catch(() => {}).then(async () => {
      if (activeSockets.get(directory) !== owner) return
      let result
      if (event.connection === 'open' || event.connection === 'close') {
        result = { connection: event.connection }
      } else if (event.qr) {
        if (phone) {
          if (requested) return
          requested = true
          try { result = { code: await socket.requestPairingCode(phone) } }
          catch (error) {
            requested = false
            throw error
          }
        } else result = { qr: event.qr }
      } else return
      try {
        await writeFile(temporary, JSON.stringify(result), { mode: 0o600 })
        if (activeSockets.get(directory) === owner) await rename(temporary, state)
      } finally {
        await rm(temporary, { force: true })
      }
    }).catch(error => console.error('KynHost link update failed:', error.name))
  })
  await pending
}
