package com.github.quillraven.fleks

import com.github.quillraven.fleks.World.Companion.family
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class OneShotComp : Component<OneShotComp> {
    override fun type() = OneShotComp

    companion object : ComponentType<OneShotComp>()
}

private data object OneShotTag : EntityTag()

private class NormalComp : Component<NormalComp> {
    override fun type() = NormalComp

    companion object : ComponentType<NormalComp>()
}

private class OneShotAddingSystem : IntervalSystem() {
    override fun onTick() {
        world.addOneShotComponents(OneShotComp)
    }
}

// iterates the same family as a one-shot system for OneShotComp
private class OneShotCompSystem : IteratingSystem(family { any(OneShotComp) }) {
    override fun onTickEntity(entity: Entity) = Unit
}

internal class OneShotComponentSystemTest {
    @Test
    fun oneShotComponentShouldGetRemovedAfterOnUpdate() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val entity = world.entity { it += OneShotComp() }

        with(world) {
            assertTrue { entity has OneShotComp }

            world.update(0f)

            assertFalse { entity has OneShotComp }
            assertNull(entity.getOrNull(OneShotComp))
        }
    }

    @Test
    fun oneShotTagShouldGetRemovedAfterOnUpdate() {
        val world = configureWorld {
            oneShotComponents(OneShotTag)
        }
        val entity = world.entity { it += OneShotTag }

        with(world) {
            assertTrue { entity has OneShotTag }

            world.update(0f)

            assertFalse { entity has OneShotTag }
        }
    }

    @Test
    fun normalComponentShouldNotGetRemovedAfterOnUpdate() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val entity = world.entity { it += NormalComp() }

        with(world) {
            assertTrue { entity has NormalComp }

            world.update(0f)

            assertTrue { entity has NormalComp }
            assertNotNull(entity.getOrNull(NormalComp))
        }
    }

    @Test
    fun listOfOneShotsShouldGetRemovedAfterOnUpdate() {
        val world = configureWorld {
            oneShotComponents(OneShotComp, OneShotTag)
        }
        val entity = world.entity {
            it += NormalComp()
            it += OneShotComp()
            it += OneShotTag
        }

        with(world) {
            assertTrue { entity has NormalComp }
            assertTrue { entity has OneShotComp }
            assertTrue { entity has OneShotTag }

            world.update(0f)

            assertTrue { entity has NormalComp }
            assertNotNull(entity.getOrNull(NormalComp))
            assertFalse { entity has OneShotComp }
            assertNull(entity.getOrNull(OneShotComp))
            assertFalse { entity has OneShotTag }
        }
    }

    @Test
    fun oneShotsAddedAfterConfigurationShouldGetRemovedAfterOnUpdate() {
        val world = configureWorld { }
        val entity = world.entity {
            it += NormalComp()
            it += OneShotComp()
            it += OneShotTag
        }

        world.addOneShotComponents(OneShotComp, OneShotTag)

        with(world) {
            world.update(0f)

            assertTrue { entity has NormalComp }
            assertFalse { entity has OneShotComp }
            assertNull(entity.getOrNull(OneShotComp))
            assertFalse { entity has OneShotTag }
        }
    }

    @Test
    fun oneShotsAddedAfterConfigurationShouldExtendConfiguredOneShots() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        world.addOneShotComponents(OneShotTag)
        val entity = world.entity {
            it += OneShotComp()
            it += OneShotTag
        }

        with(world) {
            world.update(0f)

            assertFalse { entity has OneShotComp }
            assertFalse { entity has OneShotTag }
        }
    }

    @Test
    fun oneShotAddedDuringUpdateShouldGetRemovedAtTheEndOfThatUpdate() {
        val world = configureWorld {
            systems {
                add(OneShotAddingSystem())
            }
        }
        val entity = world.entity { it += OneShotComp() }

        with(world) {
            world.update(0f)

            assertFalse { entity has OneShotComp }
        }
    }

    @Test
    fun removedOneShotShouldNotGetRemovedAfterOnUpdate() {
        val world = configureWorld {
            oneShotComponents(OneShotComp, OneShotTag)
        }
        world.removeOneShotComponents(OneShotComp)
        val entity = world.entity {
            it += OneShotComp()
            it += OneShotTag
        }

        with(world) {
            world.update(0f)

            assertTrue { entity has OneShotComp }
            assertNotNull(entity.getOrNull(OneShotComp))
            assertFalse { entity has OneShotTag }
        }
    }

    @Test
    fun removingAllOneShotsShouldRemoveOneShotComponentSystem() {
        val world = configureWorld {
            oneShotComponents(OneShotComp, OneShotTag)
        }

        world.removeOneShotComponents(OneShotComp, OneShotTag)

        assertNull(world.oneShotComponentSystem)
    }

    @Test
    fun removingNonOneShotsShouldBeIgnored() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val oneShotSystem = world.oneShotComponentSystem

        world.removeOneShotComponents(NormalComp, OneShotTag)

        assertSame(oneShotSystem, world.oneShotComponentSystem)
    }

    @Test
    fun oneShotAddedTwiceShouldGetUnregisteredByOneRemoval() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val oneShotSystem = world.oneShotComponentSystem

        world.addOneShotComponents(OneShotComp)
        assertSame(oneShotSystem, world.oneShotComponentSystem)

        world.removeOneShotComponents(OneShotComp)
        val entity = world.entity { it += OneShotComp() }

        with(world) {
            world.update(0f)

            assertTrue { entity has OneShotComp }
        }
    }

    @Test
    fun addingOneShotsShouldReleasePreviousFamily() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val previousFamily = world.oneShotComponentSystem!!.family

        world.addOneShotComponents(OneShotTag)

        assertFalse(previousFamily in world.allFamilies)
        assertTrue(previousFamily.released)
        assertTrue(world.oneShotComponentSystem!!.family in world.allFamilies)
    }

    @Test
    fun removingOneShotsShouldReleasePreviousFamily() {
        val world = configureWorld {
            oneShotComponents(OneShotComp, OneShotTag)
        }
        val previousFamily = world.oneShotComponentSystem!!.family

        world.removeOneShotComponents(OneShotComp)

        assertFalse(previousFamily in world.allFamilies)
        assertFalse(OneShotComp in world.componentTypesInUse())
        assertTrue(OneShotTag in world.componentTypesInUse())
    }

    @Test
    fun removingAllOneShotsShouldReleasePreviousFamily() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val previousFamily = world.oneShotComponentSystem!!.family

        world.removeOneShotComponents(OneShotComp)

        assertFalse(previousFamily in world.allFamilies)
        assertTrue(world.componentTypesInUse().isEmpty())
    }

    @Test
    fun previousFamilyIteratedBySystemShouldBeKept() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
            systems {
                add(OneShotCompSystem())
            }
        }
        val previousFamily = world.oneShotComponentSystem!!.family
        assertSame(world.system<OneShotCompSystem>().family, previousFamily)

        world.addOneShotComponents(OneShotTag)

        assertTrue(previousFamily in world.allFamilies)
        assertFalse(previousFamily.released)
    }

    @Test
    fun cannotChangeOneShotsDuringFamilyIteration() {
        val world = configureWorld {
            oneShotComponents(OneShotComp)
        }
        val family = world.family { any(NormalComp) }
        world.entity { it += NormalComp() }
        val oneShotSystem = world.oneShotComponentSystem

        family.forEach {
            assertFailsWith<FleksReleaseFamilyException> { world.addOneShotComponents(OneShotTag) }
            assertFailsWith<FleksReleaseFamilyException> { world.removeOneShotComponents(OneShotComp) }
        }

        assertSame(oneShotSystem, world.oneShotComponentSystem)
        assertTrue(oneShotSystem!!.family in world.allFamilies)
    }
}
