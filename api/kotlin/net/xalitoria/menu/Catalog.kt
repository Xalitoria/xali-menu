package net.xalitoria.menu

/**
 * A list of entries displayed one page at a time by a paged menu (`pages` in a menu file). Each entry is a map of
 * named values available as `{name}` placeholders in item text, materials, and commands, alongside the 1-based `index`
 * value added automatically by XaliMenu. Register custom catalogs through [XaliMenuApi.registerCatalog], optionally
 * supplying sample value and setting maps so the web editor can offer autocomplete and form fields.
 */
fun interface Catalog {
    /**
     * The elements now, in the order they are to be listed unless the menu sorts them. It is called on the region thread
     * of [MenuContext.player], on every refresh of the menu, so it must be cheap and must not change anything. The
     * values reach text the way a menu's arguments do (`%` and control characters taken out), so they may come from
     * players.
     */
    fun elements(ctx: MenuContext): List<Map<String, String>>
}
