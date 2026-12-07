package com.github.quillraven.fleks

/**
 * An [IteratingSystem] that automatically removes any [components][Component]
 * or [tags][EntityTag] of an [entity][Entity] that are passed as the [types] argument.
 *
 * This system is only used internally and is called at the end of a [World.update].
 * The world replaces it whenever its one-shot types change.
 */
class OneShotComponentSystem(
    types: Array<out UniqueId<*>>,
    world: World,
) : IteratingSystem(
    family = world.family { any(*types) },
    world = world,
) {
    // the world replaces this system when one of its types gets retired, so that retired types are not kept alive
    internal val types: List<UniqueId<*>> = types.toList()

    private val typeIds = types.map { it.id }.toIntArray()

    override fun onTickEntity(entity: Entity) {
        entity.configure {
            typeIds.forEach {
                world.componentService.holderByIndexOrNull(it)?.minusAssign(entity)
                compMasks[entity.id].clear(it)
            }
        }
    }

}
