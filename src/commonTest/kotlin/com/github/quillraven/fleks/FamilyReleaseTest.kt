package com.github.quillraven.fleks

import com.github.quillraven.fleks.World.Companion.family
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

private data class ReleaseComponent(val value: Int = 0) : Component<ReleaseComponent> {
    override fun type(): ComponentType<ReleaseComponent> = ReleaseComponent

    companion object : ComponentType<ReleaseComponent>()
}

// a tag that is only used by a family definition and never set on an entity
private data object ReleaseFamilyOnlyTag : EntityTag()

private class ReleaseSystem : IteratingSystem(family { all(ReleaseComponent) }) {
    override fun onTickEntity(entity: Entity) = Unit
}

internal class FamilyReleaseTest {
    @Test
    fun releasedFamilyIsNoLongerUpdated() {
        lateinit var system: ReleaseSystem
        var addHookCalls = 0
        val world = configureWorld {
            systems { add(ReleaseSystem().also { system = it }) }
            families { onAdd(family { all(ReleaseComponent) }) { addHookCalls++ } }
        }
        val family = system.family
        world.entity { it += ReleaseComponent() }
        assertEquals(1, addHookCalls)

        world -= system
        world.releaseFamily(family)

        assertFalse(family in world.allFamilies)
        assertTrue(family.isEmpty, "the released family is cleared")
        world.entity { it += ReleaseComponent() }
        assertTrue(family.isEmpty, "a new matching entity does not enter a released family")
        assertEquals(1, addHookCalls, "the hook of a released family does not run")
    }

    @Test
    fun removedSystemFamilyIsKeptWithoutRelease() {
        lateinit var system: ReleaseSystem
        val world = configureWorld { systems { add(ReleaseSystem().also { system = it }) } }

        world -= system
        world.entity { it += ReleaseComponent() }

        assertTrue(system.family in world.allFamilies, "a family is only removed via releaseFamily")
        assertEquals(1, system.family.numEntities)
    }

    @Test
    fun cannotReleaseFamilyOfRegisteredSystem() {
        lateinit var system: ReleaseSystem
        val world = configureWorld { systems { add(ReleaseSystem().also { system = it }) } }

        assertFailsWith<FleksReleaseFamilyException> { world.releaseFamily(system.family) }
        assertTrue(system.family in world.allFamilies)
    }

    @Test
    fun cannotReleaseFamilyOfOneShotComponentSystem() {
        val world = configureWorld { oneShotComponents(ReleaseComponent) }
        val family = world.family { any(ReleaseComponent) }

        assertFailsWith<FleksReleaseFamilyException> { world.releaseFamily(family) }
        assertTrue(family in world.allFamilies)
    }

    @Test
    fun cannotReleaseFamilyDuringIteration() {
        val world = configureWorld { }
        val family = world.family { all(ReleaseComponent) }
        world.entity { it += ReleaseComponent() }

        assertFailsWith<FleksReleaseFamilyException> {
            family.forEach { world.releaseFamily(family) }
        }
        assertTrue(family in world.allFamilies)
    }

    @Test
    fun usingReleasedFamilyThrows() {
        val world = configureWorld { }
        val family = world.family { all(ReleaseComponent) }

        world.releaseFamily(family)

        assertFailsWith<FleksFamilyReleasedException> { family.forEach { } }
        assertFailsWith<FleksFamilyReleasedException> { family.entities }
        assertFailsWith<FleksFamilyReleasedException> { family.firstOrNull() }
    }

    @Test
    fun cannotReAddSystemWhoseFamilyWasReleased() {
        lateinit var system: ReleaseSystem
        val world = configureWorld { systems { add(ReleaseSystem().also { system = it }) } }

        world -= system
        world.releaseFamily(system.family)

        assertFailsWith<FleksSystemFamilyReclaimedException> { world += system }
    }

    @Test
    fun sameDefinitionCreatesNewFamilyAfterRelease() {
        val world = configureWorld { }
        val family = world.family { all(ReleaseComponent) }
        world.entity { it += ReleaseComponent() }

        world.releaseFamily(family)
        val newFamily = world.family { all(ReleaseComponent) }

        assertNotSame(family, newFamily)
        assertTrue(newFamily in world.allFamilies)
        assertEquals(1, newFamily.numEntities, "the new family contains the existing matching entities")
    }

    @Test
    fun releasingTwiceDoesNothing() {
        val world = configureWorld { }
        val family = world.family { all(ReleaseComponent) }
        val numFamilies = world.allFamilies.size

        world.releaseFamily(family)
        world.releaseFamily(family)

        assertEquals(numFamilies - 1, world.allFamilies.size)
    }

    @Test
    fun releasedFamilyTypesAreNoLongerInUse() {
        val world = configureWorld { }
        val family = world.family { none(ReleaseFamilyOnlyTag) }
        assertTrue(ReleaseFamilyOnlyTag in world.componentTypesInUse())

        world.releaseFamily(family)

        assertFalse(ReleaseFamilyOnlyTag in world.componentTypesInUse())
    }

    @Test
    fun typesOfRemainingFamilyStayInUse() {
        val world = configureWorld { }
        val family = world.family { none(ReleaseFamilyOnlyTag) }
        world.family { all(ReleaseComponent).none(ReleaseFamilyOnlyTag) }

        world.releaseFamily(family)

        assertTrue(ReleaseFamilyOnlyTag in world.componentTypesInUse())
    }
}
