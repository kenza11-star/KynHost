// Import into a trusted project with its own Baileys dependency.
import { mkdir, rename, writeFile, rm } from 'node:fs/promises'
import { join } from 'node:path'

export async function attachKynHostLink(socket, saveCredentials, phone) {
  const directory = process.env.KYNHOST_LINK_DIR
  socket.ev.on('creds.update', saveCredentials)
  if (!directory) return
  await mkdir(directory, { recursive: true, mode: 0o700 })
  const state = join(directory, 'link.json')
  const temporary = join(directory, 'link.tmp')
  await rm(state, { force: true })
  let requested = false
  let pending = Promise.resolve()
  socket.ev.on('connection.update', event => {
    pending = pending.then(async () => {
      if (event.connection === 'open' || event.connection === 'close') {
        await rm(state, { force: true })
        return
      }
      if (!event.qr) return
      let result
      if (phone) {
        if (requested) return
        if (!/^\d{8,15}$/.test(phone)) throw new Error('Invalid pairing phone number')
        requested = true
        result = { code: await socket.requestPairingCode(phone) }
      } else result = { qr: event.qr }
      await writeFile(temporary, JSON.stringify(result), { mode: 0o600 })
      await rename(temporary, state)
    }).catch(error => console.error('KynHost link update failed:', error.name))
  })
}
