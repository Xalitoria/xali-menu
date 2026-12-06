package net.xalitoria.menu

/**
 * One step of a click, open or close sequence, identified in a menu file by its `type` key.
 * Register custom actions through [XaliMenuApi.registerAction] with an [ActionType] factory.
 */
fun interface Action {
    /**
     * Does this step. It is called on the region thread of [MenuContext.player] (Folia); anything that has to happen
     * elsewhere, or later, goes through the context ([MenuContext.runLater], [MenuContext.console]).
     */
    fun run(ctx: MenuContext)
}

/** Thrown by [MenuContext.abort] and caught where a list of actions is run; nothing else should catch it. */
class ActionsAborted : RuntimeException(null, null, false, false)
