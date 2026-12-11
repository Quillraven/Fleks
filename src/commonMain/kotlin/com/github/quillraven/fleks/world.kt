package com.github.quillraven.fleks

import com.github.quillraven.fleks.collection.BitArray
import com.github.quillraven.fleks.collection.EntityBag
import com.github.quillraven.fleks.collection.MutableEntityBag
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlin.native.concurrent.ThreadLocal
import kotlin.time.Duration

/**
 * Snapshot for an [entity][Entity] that contains its [components][Component] and [tags][EntityTag].
 */
@Serializable
data class Snapshot(
    val components: List<Component<out @Contextual Any>>,
    val tags: List<UniqueId<out @Contextual Any>>,
)

/**
 * Utility function to manually create a [Snapshot].
 */
@Suppress("UNCHECKED_CAST")
fun wildcardSnapshotOf(components: List<Component<*>>, tags: List<UniqueId<*>>): Snapshot {
    return Snapshot(components as List<Component<out Any>>, tags as List<UniqueId<out Any>>)
}

/**
 * A world to handle [entities][Entity] and [systems][IntervalSystem].
 *
 * @param entityCapacity the initial maximum capacity of entities.
 */
class World internal constructor(
    entityCapacity: Int,
) : EntityComponentContext(ComponentService()) {
    @PublishedApi
    internal val injectables = mutableMapOf<String, Injectable>()

    /**
     * Returns the time passed to [update][World.update].
     * It represents the time in seconds between two frames.
     */
    var deltaTime = 0f
        private set

    @PublishedApi
    internal val entityService = EntityService(this, entityCapacity)

    /**
     * List of all [families][Family] of the world that are created either via
     * an [IteratingSystem] or via the world's [family] function to
     * avoid creating duplicates.
     */
    @PublishedApi
    internal var allFamilies = emptyArray<Family>()

    /**
     * Returns the number of active entities.
     */
    val numEntities: Int
        get() = entityService.numEntities

    /**
     * Returns the maximum capacity of active entities.
     */
    val capacity: Int
        get() = entityService.capacity

    // Internal mutable list of systems
    // can be replaced in a later version of Kotlin with "backing field" syntax
    internal val mutableSystems = arrayListOf<IntervalSystem>()

    /**
     * Returns the world's systems.
     */
    val systems: List<IntervalSystem>
        get() = mutableSystems

    /**
     * Map of add [FamilyHook] out of the [WorldConfiguration].
     * Only used if there are also aggregated system hooks for the family to remember
     * its original world configuration hook (see [initAggregatedFamilyHooks] and [updateAggregatedFamilyHooks]).
     */
    private val worldCfgFamilyAddHooks = mutableMapOf<Family, FamilyHook?>()

    /**
     * Map of remove [FamilyHook] out of the [WorldConfiguration].
     * Only used if there are also aggregated system hooks for the family to remember
     * its original world configuration hook (see [initAggregatedFamilyHooks] and [updateAggregatedFamilyHooks]).
     */
    private val worldCfgFamilyRemoveHooks = mutableMapOf<Family, FamilyHook?>()

    /**
     * Cache of used [EntityTag] instances. Needed for snapshot functionality.
     */
    @PublishedApi
    internal val tagCache = mutableMapOf<Int, UniqueId<*>>()

    /**
     * Cache of [component types][ComponentType] and [tags][EntityTag] used by [family][Family] definitions.
     * Needed to list them in [componentTypesInUse].
     */
    private val familyTypeCache = mutableMapOf<Int, UniqueId<*>>()

    // optional system that automatically removes components/tags registered via addOneShotComponents
    internal var oneShotComponentSystem: OneShotComponentSystem? = null

    init {
        /**
         * Maybe because of design flaws, the world reference of the ComponentService must be
         * set in the world's constructor because the parent class (=EntityComponentContext) already
         * requires a ComponentService, and it is not possible to pass "this" reference directly.
         *
         * That's why it is happening here to set it as soon as possible.
         */
        componentService.world = this
    }

    /**
     * Returns an already registered injectable of the given [name] and marks it as used.
     *
     * @throws FleksNoSuchInjectableException if there is no injectable registered for [name].
     */
    inline fun <reified T> inject(name: String = T::class.qualifiedName ?: T::class.toString()): T {
        val injectable = injectables[name] ?: throw FleksNoSuchInjectableException(name)
        injectable.used = true
        return injectable.injObj as T
    }

    /**
     * Returns a new map of unused [injectables][Injectable]. An injectable gets set to 'used'
     * when it gets injected at least once via a call to [inject].
     */
    fun unusedInjectables(): Map<String, Any> =
        injectables.filterValues { !it.used }.mapValues { it.value.injObj }

    /**
     * Returns a new [EntityBag] instance containing all [entities][Entity] of the world.
     *
     * Do not call this operation each frame, as it can be expensive depending on the number
     * of entities in your world.
     *
     * For frequent entity operations on specific entities, use [families][Family].
     */
    fun asEntityBag(): EntityBag {
        val result = MutableEntityBag(numEntities)
        entityService.forEach {
            result += it
        }
        return result
    }

    /**
     * Adds a new [entity][Entity] to the world using the given [configuration][EntityCreateContext].
     *
     * **Attention** Make sure that you only modify the entity of the current scope.
     * Otherwise, you will get wrong behavior for families. E.g., don't do this:
     *
     * ```
     * entity {
     *     // modifying the current entity is allowed ✅
     *     it += Position()
     *     // don't modify other entities ❌
     *     someOtherEntity += Position()
     * }
     * ```
     */
    inline fun entity(configuration: EntityCreateContext.(Entity) -> Unit = {}): Entity {
        return entityService.create(configuration)
    }

    /**
     * Returns true if and only if the [entity] is not removed and is part of the [World].
     */
    operator fun contains(entity: Entity) = entityService.contains(entity)

    /**
     * Removes the given [entity] from the world. The [entity] will be recycled and reused for
     * future calls to [World.entity].
     */
    operator fun minusAssign(entity: Entity) {
        entityService -= entity
    }

    /**
     * Removes all [entities][Entity] from the world. The entities will be recycled and reused for
     * future calls to [World.entity].
     * If [clearRecycled] is true then the recycled entities are cleared and the ids for newly
     * created entities start at 0 again.
     */
    fun removeAll(clearRecycled: Boolean = false) {
        entityService.removeAll(clearRecycled)
    }

    /**
     * Performs the given [action] on each active [entity][Entity].
     */
    fun forEach(action: World.(Entity) -> Unit) {
        entityService.forEach(action)
    }

    /**
     * Returns the specified [system][IntervalSystem].
     *
     * @throws [FleksNoSuchSystemException] if there is no such system.
     */
    inline fun <reified T : IntervalSystem> system(): T {
        systems.forEach { system ->
            if (system is T) {
                return system
            }
        }
        throw FleksNoSuchSystemException(T::class)
    }

    /**
     * Returns true if and only if the given [system][IntervalSystem] is part of the world.
     */
    inline fun <reified T : IntervalSystem> contains(): Boolean {
        return systems.any { it is T }
    }

    /**
     * Returns the specified [system][IntervalSystem] or null if there is no such system.
     */
    inline fun <reified T : IntervalSystem> systemOrNull(): T? {
        return systems.firstOrNull { it is T } as T?
    }

    /**
     * Adds the [system] to the world's [systems] at the given [index].
     *
     * @throws FleksSystemAlreadyAddedException if the system was already added before.
     * @throws FleksSystemFamilyReclaimedException if [retireComponentTypes] or [releaseFamily] removed the family of the system.
     */
    fun add(index: Int, system: IntervalSystem) {
        if (systems.any { it::class == system::class }) {
            throw FleksSystemAlreadyAddedException(system::class)
        }

        if (system is IteratingSystem && allFamilies.none { it === system.family }) {
            throw FleksSystemFamilyReclaimedException(system::class)
        }

        mutableSystems.add(index, system)
        if (system is IteratingSystem && (system is FamilyOnAdd || system is FamilyOnRemove)) {
            updateAggregatedFamilyHooks(system.family)
        }
        system.onInit()
    }

    /**
     * Adds the [system] to the world's [systems].
     *
     * @throws FleksSystemAlreadyAddedException if the system was already added before.
     * @throws FleksSystemFamilyReclaimedException if [retireComponentTypes] or [releaseFamily] removed the family of the system.
     */
    fun add(system: IntervalSystem) = add(systems.size, system)

    /**
     * Adds the [system] to the world's [systems].
     *
     * @throws FleksSystemAlreadyAddedException if the system was already added before.
     * @throws FleksSystemFamilyReclaimedException if [retireComponentTypes] or [releaseFamily] removed the family of the system.
     */
    operator fun plusAssign(system: IntervalSystem) = add(system)

    /**
     * Removes the [system] of the world's [systems].
     * The family of an [IteratingSystem] stays part of the world. Use [releaseFamily] to remove it.
     */
    fun remove(system: IntervalSystem) {
        mutableSystems.remove(system)
        if (system is IteratingSystem && (system is FamilyOnAdd || system is FamilyOnRemove)) {
            updateAggregatedFamilyHooks(system.family)
        }
        system.onDispose()
    }

    /**
     * Removes the [system] of the world's [systems].
     */
    operator fun minusAssign(system: IntervalSystem) = remove(system)

    /**
     * Registers the given [components][Component]/[tags][EntityTag] as
     * one-shot, meaning that they are automatically removed from an [entity][Entity]
     * at the end of [update].
     *
     * Types that are already one-shot are ignored, i.e. a type stays one-shot until it is passed
     * to [removeOneShotComponents] or [retireComponentTypes] once.
     *
     * @throws FleksReleaseFamilyException if a family iteration is in process.
     */
    fun addOneShotComponents(vararg types: UniqueId<*>) {
        val oneShotTypes = oneShotComponentSystem?.types.orEmpty()
        val addedTypes = types.distinctBy { it.id }.filter { type -> oneShotTypes.none { it.id == type.id } }
        if (addedTypes.isNotEmpty()) {
            replaceOneShotComponentSystem(oneShotTypes + addedTypes)
        }
    }

    /**
     * Unregisters the given one-shot [components][Component]/[tags][EntityTag]
     * that were registered via [addOneShotComponents] or [WorldConfiguration.oneShotComponents].
     * They are no longer removed at the end of [update]. Types that are not one-shot are ignored.
     *
     * @throws FleksReleaseFamilyException if a family iteration is in process.
     */
    fun removeOneShotComponents(vararg types: UniqueId<*>) {
        val oneShotTypes = oneShotComponentSystem?.types ?: return
        val remainingTypes = oneShotTypes.filter { type -> types.none { it.id == type.id } }
        if (remainingTypes.size != oneShotTypes.size) {
            replaceOneShotComponentSystem(remainingTypes)
        }
    }

    /**
     * Replaces the [oneShotComponentSystem] with one for the given [types] and [releases][releaseFamily]
     * the family of the previous one, unless a [system][IteratingSystem] still iterates over it.
     */
    private fun replaceOneShotComponentSystem(types: List<UniqueId<*>>) {
        if (entityService.delayRemoval) {
            throw FleksReleaseFamilyException("a family iteration is in process")
        }
        val previousFamily = oneShotComponentSystem?.family
        oneShotComponentSystem = if (types.isEmpty()) null else OneShotComponentSystem(types.toTypedArray(), this)
        if (previousFamily != null && systems.none { it is IteratingSystem && it.family === previousFamily }) {
            releaseFamily(previousFamily)
        }
    }

    /**
     * Sets the [hook] as an [EntityService.addHook].
     *
     * @throws FleksHookAlreadyAddedException if the [EntityService] already has an [addHook][EntityService.addHook] set.
     */
    @PublishedApi
    internal fun setEntityAddHook(hook: EntityHook) {
        if (entityService.addHook != null) {
            throw FleksHookAlreadyAddedException("addHook", "Entity")
        }
        entityService.addHook = hook
    }

    /**
     * Sets the [hook] as an [EntityService.removeHook].
     *
     * @throws FleksHookAlreadyAddedException if the [EntityService] already has a remove hook set.
     */
    @PublishedApi
    internal fun setEntityRemoveHook(hook: EntityHook) {
        if (entityService.removeHook != null) {
            throw FleksHookAlreadyAddedException("removeHook", "Entity")
        }
        entityService.removeHook = hook
    }

    /**
     * Creates a new [Family] for the given [cfg][FamilyDefinition].
     *
     * This function internally either creates or reuses an already existing [family][Family].
     * In case a new [family][Family] gets created it will be initialized with any already existing [entity][Entity]
     * that matches its configuration.
     * Therefore, this might have a performance impact on the first call if there are a lot of entities in the world.
     *
     * As a best practice, families should be created as early as possible, ideally during world creation.
     * Also, store the result of this function instead of calling this function multiple times with the same arguments.
     *
     * @throws [FleksFamilyException] if the [FamilyDefinition] is null or empty.
     */
    fun family(cfg: FamilyDefinition.() -> Unit): Family = family(FamilyDefinition().apply(cfg))

    /**
     * Creates a new [Family] for the given [definition][FamilyDefinition].
     *
     * This function internally either creates or reuses an already existing [family][Family].
     * In case a new [family][Family] gets created it will be initialized with any already existing [entity][Entity]
     * that matches its configuration.
     * Therefore, this might have a performance impact on the first call if there are a lot of entities in the world.
     *
     * As a best practice, families should be created as early as possible, ideally during world creation.
     * Also, store the result of this function instead of calling this function multiple times with the same arguments.
     *
     * @throws [FleksFamilyException] if the [FamilyDefinition] is null or empty.
     */
    @PublishedApi
    internal fun family(definition: FamilyDefinition): Family {
        if (definition.isEmpty()) {
            throw FleksFamilyException(definition)
        }

        val (defAll, defNone, defAny) = definition

        var family = allFamilies.find { it.allOf == defAll && it.noneOf == defNone && it.anyOf == defAny }
        if (family == null) {
            family = Family(defAll, defNone, defAny, this)
            allFamilies += family
            definition.types.forEach { familyTypeCache[it.id] = it }
            // initialize a newly created family by notifying it for any already existing entity
            // world.allFamilies.forEach { it.onEntityCfgChanged(entity, compMask) }
            entityService.forEach { family.onEntityCfgChanged(it, entityService.compMasks[it.id]) }
        }
        return family
    }

    /**
     * Returns a map that contains all [entities][Entity] and their components of this world.
     * The keys of the map are the entities.
     * The values are a list of components that a specific entity has. If the entity
     * does not have any components, then the value is an empty list.
     */
    fun snapshot(): Map<Entity, Snapshot> {
        val result = mutableMapOf<Entity, Snapshot>()

        entityService.forEach { result[it] = snapshotOf(it) }

        return result
    }

    /**
     * Returns a list that contains all components of the given [entity] of this world.
     * If the entity does not have any components, then an empty list is returned.
     */
    @Suppress("UNCHECKED_CAST")
    fun snapshotOf(entity: Entity): Snapshot {
        val comps = mutableListOf<Component<*>>()
        val tags = mutableListOf<UniqueId<*>>()

        if (entity in entityService) {
            entityService.compMasks[entity.id].forEachSetBit { cmpId ->
                val holder = componentService.holderByIndexOrNull(cmpId)
                if (holder == null) {
                    // tag instead of a component
                    tags += tagCache[cmpId] ?: throw FleksSnapshotException("Tag with id $cmpId was never assigned")
                } else {
                    comps += holder[entity]
                }
            }
        }

        return Snapshot(comps as List<Component<out Any>>, tags as List<UniqueId<out Any>>)
    }

    /**
     * Loads the given [snapshot] of the world. This will first clear any existing
     * entity of the world. After that it will load all provided entities and components.
     * This will also execute [FamilyHook].
     *
     * @throws FleksSnapshotException if a family iteration is currently in process.
     */
    fun loadSnapshot(snapshot: Map<Entity, Snapshot>) {
        if (entityService.delayRemoval) {
            throw FleksSnapshotException("Snapshots cannot be loaded while a family iteration is in process")
        }

        // Save the valid state of all EntityRefs before removeAll invalidates them.
        // Snapshot components hold references to the same EntityRef objects stored in the
        // refs bag. removeAll invalidates those objects, so we must preserve their state
        // and restore it afterwards for any entity that still exists after loading.
        val savedRefValidity = mutableMapOf<EntityRef, Boolean>()
        for (id in 0 until entityService.refs.size) {
            entityService.refs.getOrNull(id)?.let { ref ->
                savedRefValidity[ref] = ref.valid
            }
        }

        // remove any existing entity and clean up recycled ids
        removeAll(true)
        if (snapshot.isEmpty()) {
            // the snapshot is empty -> nothing to load
            return
        }

        // Set the next entity id to the maximum provided id + 1.
        // All ids before that will be either created or added to the recycled
        // ids to guarantee that the provided snapshot entity ids match the newly created ones.
        with(entityService) {
            val maxId = snapshot.keys.maxOf { it.id }
            repeat(maxId + 1) { id ->
                val entity = Entity(id)
                this.recycle(entity)
                val entitySnapshot = snapshot[entity]
                if (entitySnapshot != null) {
                    // a snapshot for the entity is provided -> create it
                    // note that the id for the entity will be the recycled id from above
                    this.configure(this.create { }, entitySnapshot)
                }
            }
        }

        // Restore EntityRef validity for entities that exist after loading.
        // This ensures components in the snapshot retain the correct ref validity
        // even though removeAll invalidated the shared EntityRef objects.
        savedRefValidity.forEach { (ref, valid) ->
            if (ref.entity in entityService) {
                ref.valid = valid
            }
        }
    }

    /**
     * Loads the given [entity] and its [snapshot][Snapshot].
     * If the entity does not exist yet, it will be created.
     * If the entity already exists, it will be updated with the given components.
     *
     * @throws FleksSnapshotException if a family iteration is currently in process.
     */
    fun loadSnapshotOf(entity: Entity, snapshot: Snapshot) {
        if (entityService.delayRemoval) {
            throw FleksSnapshotException("Snapshots cannot be loaded while a family iteration is in process")
        }

        if (entity !in entityService) {
            // entity not part of service yet -> create it
            entityService.create(entity.id) { }
        }

        // load components for an entity
        entityService.configure(entity, snapshot)
    }

    /**
     * Updates all [enabled][IntervalSystem.enabled] [systems][IntervalSystem] of the world
     * using the given [deltaTime] in seconds.
     */
    fun update(deltaTime: Float) {
        this.deltaTime = deltaTime
        for (i in systems.indices) {
            val system = systems[i]
            if (system.enabled) {
                system.onUpdate()
            }
        }
        oneShotComponentSystem?.onUpdate()
    }

    /**
     * Updates all [enabled][IntervalSystem.enabled] [systems][IntervalSystem] of the world
     * using the given [duration]. The duration is converted to seconds.
     */
    fun update(duration: Duration) {
        update(duration.inWholeNanoseconds * 0.000000001f)
    }

    /**
     * Removes all [entities][Entity] of the world and calls the
     * [onDispose][IntervalSystem.onDispose] function of each system.
     */
    fun dispose() {
        entityService.removeAll()
        systems.forEachReverse { it.onDispose() }
    }

    /**
     * Returns all [component types][ComponentType] and [tags][EntityTag] that are referenced by the world,
     * including the ones only used by a [family][Family], sorted by their id. Use [retireComponentTypes] to release them.
     */
    fun componentTypesInUse(): List<UniqueId<*>> =
        buildList {
            componentService.holdersBag.forEach { holder -> add(holder.type) }
            addAll(tagCache.values)
            addAll(familyTypeCache.values)
        }.distinctBy { it.id }.sortedBy { it.id }

    /**
     * Removes the given [component types][ComponentType] and [tags][EntityTag] from all [entities][Entity]
     * and releases the world's references to them, e.g. when unloading dynamically loaded code.
     *
     * A retired type can be used again, but a [ComponentsHolder] retrieved before must not be used anymore.
     * [Component.onRemove] must not add a retired type again.
     * A [Family] that uses a retired type is removed together with its hooks and must not be used anymore.
     * A family that a [system][IteratingSystem] still iterates is kept and its types stay listed by
     * [componentTypesInUse], so that a later call removes it once the system is removed.
     * A retired type is no longer [one-shot][addOneShotComponents].
     *
     * @throws FleksRetireComponentTypesException if a family iteration is in process
     * or if an [entity][Entity] gets created or configured.
     */
    fun retireComponentTypes(types: Collection<UniqueId<*>>) {
        if (entityService.delayRemoval) {
            throw FleksRetireComponentTypesException("a family iteration is in process")
        }
        if (entityService.createId != -1 || entityService.updateId != -1) {
            throw FleksRetireComponentTypesException("an entity gets created or configured")
        }
        if (types.isEmpty()) {
            return
        }
        val retiredMask = BitArray(64).apply { types.forEach { set(it.id) } }

        // unregister retired one-shot types, so that the family of the previous one-shot system gets removed below
        removeOneShotComponents(*types.toTypedArray())

        // remove the families that use a retired type first, so that none of their hooks run
        val iterated = systems.mapNotNull { (it as? IteratingSystem)?.family }
        val reclaimed = allFamilies.filter { family -> family.usesAny(retiredMask) && iterated.none { it === family } }
        if (reclaimed.isNotEmpty()) {
            detachFamilies(reclaimed)
        }

        // remove the retired types from any entity and update the remaining families like configure does
        entityService.forEach { entity ->
            val compMask = entityService.compMasks[entity.id]
            if (!compMask.intersects(retiredMask)) {
                return@forEach
            }
            types.forEach { type ->
                if (compMask[type.id]) {
                    compMask.clear(type.id)
                    // a tag has no holder -> nothing else to remove
                    componentService.holderByIndexOrNull(type.id)?.minusAssign(entity)
                }
            }
            if (entity !in entityService) {
                // a Component.onRemove removed the entity which already updated the families
                return@forEach
            }
            allFamilies.forEach { it.onEntityCfgChanged(entity, compMask) }
        }

        // reclaim holders and cache entries
        types.forEach { type ->
            if (componentService.holdersBag.hasValueAtIndex(type.id)) {
                componentService.holdersBag.removeAt(type.id)
            }
            tagCache.remove(type.id)
            // a family that a system still iterates keeps its types listed, so that a later call can remove it
            if (allFamilies.none { it.uses(type.id) }) {
                familyTypeCache.remove(type.id)
            }
        }
    }

    /**
     * Removes the given [family] from the world, so that it no longer gets updated when
     * [entities][Entity] are created, configured or removed. Its [hooks][FamilyHook] are removed as well.
     *
     * Use it for families that are no longer needed, e.g. after removing the [system][IteratingSystem]
     * that iterated over it. Families are never released automatically because they are shared
     * and can be stored in user code.
     *
     * A released family must not be used anymore. Iterating it or accessing its [entities][Family.entities]
     * throws a [FleksFamilyReleasedException]. A later call to [family] with the same definition creates a new family.
     * Releasing an already released family does nothing.
     *
     * @throws FleksReleaseFamilyException if a family iteration is in process
     * or if a [system][IteratingSystem] of the world still iterates over the [family].
     */
    fun releaseFamily(family: Family) {
        if (entityService.delayRemoval) {
            throw FleksReleaseFamilyException("a family iteration is in process")
        }
        if (systems.any { it is IteratingSystem && it.family === family } || oneShotComponentSystem?.family === family) {
            throw FleksReleaseFamilyException("a system still iterates over it")
        }
        if (family.released || allFamilies.none { it === family }) {
            return
        }

        detachFamilies(listOf(family))
        family.released = true

        // a type of the released family stays listed only if another family still uses it
        familyTypeCache.keys.removeAll { id -> family.uses(id) && allFamilies.none { it.uses(id) } }
    }

    /**
     * Removes the given [families] from [allFamilies] together with their hooks and entities.
     */
    private fun detachFamilies(families: List<Family>) {
        allFamilies = allFamilies.filter { family -> families.none { it === family } }.toTypedArray()
        families.forEach { family ->
            worldCfgFamilyAddHooks.remove(family)
            worldCfgFamilyRemoveHooks.remove(family)
            family.addHook = null
            family.removeHook = null
            family.activeEntities.clear()
        }
    }

    /**
     * Returns true if the [all][FamilyDefinition.all], [none][FamilyDefinition.none] or [any][FamilyDefinition.any]
     * part of the family uses one of the [retired] types.
     */
    private fun Family.usesAny(retired: BitArray): Boolean =
        allOf?.intersects(retired) == true || noneOf?.intersects(retired) == true || anyOf?.intersects(retired) == true

    /**
     * Returns true if a part of the family uses the type with the given [id].
     */
    private fun Family.uses(id: Int): Boolean = allOf?.get(id) == true || noneOf?.get(id) == true || anyOf?.get(id) == true

    /**
     * Retires the given [component types][ComponentType] and [tags][EntityTag].
     * Refer to [retireComponentTypes] for details.
     */
    fun retireComponentTypes(vararg types: UniqueId<*>) = retireComponentTypes(types.asList())

    /**
     * Extend [Family.addHook] and [Family.removeHook] for all
     * [systems][IteratingSystem] that implement [FamilyOnAdd] and/or [FamilyOnRemove].
     */
    internal fun initAggregatedFamilyHooks() {
        // validate systems against illegal interfaces
        systems.forEach { system ->
            // FamilyOnAdd and FamilyOnRemove interfaces are only meant to be used by IteratingSystem
            if (system !is IteratingSystem) {
                if (system is FamilyOnAdd) {
                    throw FleksWrongSystemInterfaceException(system::class, FamilyOnAdd::class)
                }
                if (system is FamilyOnRemove) {
                    throw FleksWrongSystemInterfaceException(system::class, FamilyOnRemove::class)
                }
            }
        }

        // add all the configured family hooks to the cache
        allFamilies.forEach {
            worldCfgFamilyAddHooks[it] = it.addHook
            worldCfgFamilyRemoveHooks[it] = it.removeHook
        }
        allFamilies.forEach { updateAggregatedFamilyHooks(it) }
    }

    /**
     * Update [Family.addHook] and [Family.removeHook] for all
     * [systems][IteratingSystem] that implement [FamilyOnAdd] and/or [FamilyOnRemove]
     * and iterate over the given [family].
     */
    private fun updateAggregatedFamilyHooks(family: Family) {
        // system validation like in initAggregatedFamilyHooks is not necessary
        // because it is already validated before (in initAggregatedFamilyHooks and in 'add/remove' system)

        // update family add hook by adding systems' onAddEntity calls after its original world cfg hook
        val addSystems = systems.filter { it is IteratingSystem && it is FamilyOnAdd && it.family == family }
        val ownAddHook = worldCfgFamilyAddHooks[family]
        family.addHook = when {
            // no wrapping hook necessary to avoid unnecessary overhead whenever an entity enters the family
            addSystems.isEmpty() -> ownAddHook
            ownAddHook != null -> { entity ->
                ownAddHook(this, entity)
                addSystems.forEach { (it as FamilyOnAdd).onAddEntity(entity) }
            }

            else -> { entity ->
                addSystems.forEach { (it as FamilyOnAdd).onAddEntity(entity) }
            }
        }

        // update family remove hook by adding systems' onRemoveEntity calls before its original world cfg hook
        val removeSystems = systems.filter { it is IteratingSystem && it is FamilyOnRemove && it.family == family }
        val ownRemoveHook = worldCfgFamilyRemoveHooks[family]
        family.removeHook = when {
            // no wrapping hook necessary to avoid unnecessary overhead whenever an entity leaves the family
            removeSystems.isEmpty() -> ownRemoveHook
            ownRemoveHook != null -> { entity ->
                removeSystems.forEachReverse { (it as FamilyOnRemove).onRemoveEntity(entity) }
                ownRemoveHook(this, entity)
            }

            else -> { entity ->
                removeSystems.forEachReverse { (it as FamilyOnRemove).onRemoveEntity(entity) }
            }
        }
    }

    /**
     * Returns a [ComponentsHolder] for the given [componentType].
     */
    inline fun <reified T : Component<*>> componentHolder(componentType: ComponentType<T>): ComponentsHolder<T> =
        componentService.holder(componentType)

    @ThreadLocal
    companion object {
        @PublishedApi
        internal var CURRENT_WORLD: World? = null

        /**
         * Returns an already registered injectable of the given [name] and marks it as used.
         *
         * @throws FleksNoSuchInjectableException if there is no injectable registered for [name].
         * @throws FleksWrongConfigurationUsageException if called outside a [WorldConfiguration] scope.
         */
        inline fun <reified T> inject(name: String = T::class.qualifiedName ?: T::class.toString()): T =
            CURRENT_WORLD?.inject(name) ?: throw FleksWrongConfigurationUsageException()

        /**
         * Creates a new [Family] for the given [cfg][FamilyDefinition].
         *
         * This function internally either creates or reuses an already existing [family][Family].
         * In case a new [family][Family] gets created it will be initialized with any already existing [entity][Entity]
         * that matches its configuration.
         * Therefore, this might have a performance impact on the first call if there are a lot of entities in the world.
         *
         * As a best practice, families should be created as early as possible, ideally during world creation.
         * Also, store the result of this function instead of calling this function multiple times with the same arguments.
         *
         * @throws [FleksFamilyException] if the [FamilyDefinition] is null or empty.
         * @throws FleksWrongConfigurationUsageException if called outside a [WorldConfiguration] scope.
         */
        fun family(cfg: FamilyDefinition.() -> Unit): Family =
            CURRENT_WORLD?.family(cfg) ?: throw FleksWrongConfigurationUsageException()

        /**
         * Returns a [ComponentsHolder] for the given [componentType].
         *
         * @throws FleksWrongConfigurationUsageException if called outside a [WorldConfiguration] scope.
         */
        inline fun <reified T : Component<*>> componentHolder(componentType: ComponentType<T>): ComponentsHolder<T> =
            CURRENT_WORLD?.componentService?.holder(componentType) ?: throw FleksWrongConfigurationUsageException()
    }
}

private inline fun <T> List<T>.forEachReverse(action: (T) -> Unit) {
    val lastIndex = this.lastIndex
    for (i in lastIndex downTo 0) {
        action(this[i])
    }
}
