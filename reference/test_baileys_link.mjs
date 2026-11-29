import assert from 'node:assert/strict'
import { EventEmitter } from 'node:events'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { setTimeout } from 'node:timers/promises'
import { attachKynHostLink, kynhostAuthState } from '../integrations/baileys/kynhost-link.mjs'

test('publishes QR, pairing and connection state and delegates credential persistence', async () => {
  const home = await mkdtemp(join(tmpdir(), 'kynhost-link-'))
  process.env.KYNHOST_LINK_DIR = join(home, 'link')
  process.env.KYNHOST_AUTH_DIR = join(home, 'session')
  try {
    async function state(expected) {
      const path = join(process.env.KYNHOST_LINK_DIR, 'link.json')
      for (let attempt = 0; attempt < 100; attempt++) {
        const value = await readFile(path, 'utf8').catch(() => '')
        if (value === JSON.stringify(expected)) return
        await setTimeout(10)
      }
      assert.fail('Expected link state was never published')
    }
    assert.equal(await kynhostAuthState(async path => path, 'fallback'), join(home, 'session'))
    const qr = { ev: new EventEmitter() }
    let saves = 0
    const ready = attachKynHostLink(qr, () => saves++)
    qr.ev.emit('connection.update', { qr: 'test-qr' })
    await ready
    await state({ qr: 'test-qr' })
    qr.ev.emit('creds.update', {})
    assert.equal(saves, 1)
    qr.ev.emit('connection.update', { connection: 'open' })
    await state({ connection: 'open' })

    let requests = 0
    const code = { ev: new EventEmitter(), requestPairingCode: async phone => {
      assert.equal(phone, '1234567890')
      requests++
      return 'ABCD1234'
    } }
    await attachKynHostLink(code, () => {}, '1234567890')
    code.ev.emit('connection.update', { qr: 'trigger' })
    code.ev.emit('connection.update', { qr: 'retry' })
    qr.ev.emit('connection.update', { connection: 'close' })
    await state({ code: 'ABCD1234' })
    code.ev.emit('connection.update', { connection: 'close' })
    await state({ connection: 'close' })
    assert.equal(requests, 1)
  } finally {
    delete process.env.KYNHOST_AUTH_DIR
    delete process.env.KYNHOST_LINK_DIR
    await rm(home, { recursive: true, force: true })
  }
})
