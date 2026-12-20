// The editor's way to a server that cannot be reached from the page: through a relay. The page and the plugin share a key that is only in
// the link's fragment; each request is encrypted with it (AES-GCM) and posted to the relay, which holds it until the plugin fetches it,
// and the answer comes back the same way. The relay only ever sees encrypted bytes, and the plugin refuses what is not made with the key.
//
//   request  {rid, t, from, method, path, body}      (JSON, encrypted, bound to the session by the associated data "xm1:<session>:q")
//   answer   {rid, status, type, body}              (JSON with body in base64, "xm1:<session>:a")
//   message  12 bytes of iv, then the AES-GCM output

import { Server } from './source.js'
import { createRangePackFile, createRelayTransport } from './shared/net.js'
import { createRelayCrypto } from './shared/relayCore.js'

const { deriveCode, seal, open, importKey } = createRelayCrypto({
  salt: 'xalimenu:session:v2',
  aadPrefix: 'xm1',
})

export { deriveCode, seal, open, importKey }

/** The editor's server when it is reached through a relay. */
export class RelayServer extends Server {
  /**
   * @param {string} relay the address of the relay
   * @param {Promise<{session: string, key: CryptoKey}>} credsPromise derived session id + AES-GCM key from `deriveCode`
   * @param {string} [from] the name the admin sees on shared edits
   */
  constructor(relay, credsPromise, from = '') {
    super(relay, '')
    this.session = null
    this.from = from
    this.credsPromise = credsPromise
    /** True after a save the admin has yet to approve. */
    this.held = false
    /** True after a save that was also reloaded live on the server (`--auto-reload`). */
    this.reloaded = false
    this._send = createRelayTransport({
      seal,
      open,
      messages: {
        unreachable: (url, detail) => `Cannot reach the relay at ${url} (${detail}).`,
        expired: 'This link has ended or the server restarted. Run /xmenu edit again or save to another server.',
        disconnected: 'The Minecraft server disconnected. Reconnect with a new /xmenu edit link or save to another server.',
        timeout: 'The server did not answer. It may be offline, or the session may have ended.',
        relayStatus: (status) => `The relay answered ${status}`,
        decrypt: 'The answer could not be read: the key of the link is wrong.',
        ridMismatch: 'The answer is not for this request.',
        ended: 'The link has ended.',
        serverStatus: (status) => `The server answered ${status}`,
      },
    })
  }

  /** Connects to [relay] using a short 12-character base64url code from `/xmenu edit` or `/xmenu share`. */
  static fromCode(relay, code, from = '') {
    return new RelayServer(relay, deriveCode(code), from)
  }

  async request(path, options = {}) {
    const { session, key } = await this.credsPromise
    this.session = session
    const { status, type, body, nullBody } = await this._send({
      url: this.url,
      session,
      key,
      from: this.from,
      path,
      options,
    })
    return new Response(nullBody ? null : body, { status, headers: { 'Content-Type': type } })
  }

  /** The pack is read in parts of 1 MB as the zip asks for them, cached in IndexedDB by [hash] so unchanged packs transfer zero bytes. */
  async packFile(size, hash = null) {
    if (!size) return super.packFile(size, hash)
    return createRangePackFile(
      size,
      hash,
      async (Range) => new Uint8Array(await (await this.request('/pack', { headers: { Range } })).arrayBuffer()),
    )
  }
}
