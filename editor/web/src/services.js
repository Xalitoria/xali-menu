// The things that draw with the files of the game, made together so that they all see the same resource pack: when the pack changes,
// everything is made again.

import { Assets, setMinecraftVersion } from './shared/assets.js'
import { Text } from './shared/text.js'
import { WindowView } from './shared/window.js'
import { ItemRenderer } from './shared/itemrender.js'
import { settings as iconSettings } from './shared/icons.js'
import { loadCatalog } from './catalog.js'
import { loadRegistries } from './registry.js'

export const services = {
  assets: null, text: null, window: null, renderer: null, pack: null, version: null,
  /** Screen pixels to a pixel of the game (the GUI scale), or 0 to fit the window to the space there is. */
  scale: 0,
  /** The server the editor is connected to, if any. */
  server: null,
  catalogPromise: null,
  /** Called when the registries (the values of enchantments, effects...) have been read from the language file: the form is drawn again to offer them. */
  onRegistries: null,
}

/** Every item a menu can use, loaded the first time it is asked for. */
export function catalog() {
  services.catalogPromise ??= loadCatalog(services.server, services.assets)
  return services.catalogPromise
}

/** Forgets the list, for when the server changes. */
export function forgetCatalog() {
  services.catalogPromise = null
}

/** Starts over with [pack] (or none) in front of the game's own files, optionally targeting Minecraft [version]. */
export function configure(pack = null, version = services.version) {
  if (version) {
    services.version = version
    setMinecraftVersion(version)
  }
  const prevPreprocess = services.text?.preprocess
  services.pack = pack
  services.assets = new Assets({ pack, version: services.version })
  services.text = new Text(services.assets, () => services.pack)
  if (prevPreprocess) services.text.preprocess = prevPreprocess
  services.window = new WindowView(services.text, services.assets)
  services.renderer = new ItemRenderer(services.assets)
  iconSettings.pack = pack
  iconSettings.renderer = services.renderer
  const assets = services.assets
  assets.json('minecraft', 'lang', 'en_us').then((lang) => {
    if (services.assets !== assets) return
    loadRegistries(lang ?? {})
    services.onRegistries?.()
  }).catch(() => {
    if (services.assets !== assets) return
    loadRegistries({})
    services.onRegistries?.()
  })
}

configure(null)
