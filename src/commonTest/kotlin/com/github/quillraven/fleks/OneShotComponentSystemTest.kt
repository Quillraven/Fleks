package com.github.quillraven.fleks

import kotlin.test.Test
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
}
