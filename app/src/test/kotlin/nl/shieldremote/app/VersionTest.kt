package nl.shieldremote.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {
    @Test fun `vergelijkt getallen en geen tekst`() {
        assertTrue(isNewer("v1.10.0", "1.9.3"))
        assertTrue(isNewer("v1.0.1", "1.0"))
        assertFalse(isNewer("v1.0.0", "1.0.0"))
        assertFalse(isNewer("v0.9.9", "1.0.0"))
        assertFalse(isNewer("nightly", "1.0.0"))
    }

    @Test fun `elke bekende app heeft een unieke id en een startmethode`() {
        assertEquals(AppCatalog.all.size, AppCatalog.all.map { it.id }.toSet().size)
        assertTrue(AppCatalog.all.all { it.links.isNotEmpty() && it.packages.isNotEmpty() })
    }

    @Test fun `eigen app kan package of link zijn`() {
        assertEquals(setOf("a.b.c"), AppCatalog.custom("X", "a.b.c").packages)
        assertTrue(AppCatalog.custom("X", "plex://").packages.isEmpty())
        assertTrue(isLaunchable("a.b.c") && isLaunchable("https://x.nl/a"))
        assertFalse(isLaunchable("netflix") || isLaunchable("a b.c"))
    }
}
