package com.cubit.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreVersionTest {
    @Test fun githubsNewestReleaseIsItsTagWithoutTheV() {
        assertEquals("1.12.0", Versions.github("""{"url":"https://api.github.com/x","tag_name":"v1.12.0","name":"Cubit 1.12.0"}"""))
        assertEquals("1.9", Versions.github("""{ "tag_name" : "1.9" }"""))
        assertNull(Versions.github("""{"message":"Not Found"}"""))
    }

    @Test fun fdroidOffersItsSuggestedVersionNotTheNewestItLists() {
        val body = """{"packageName":"de.taymaerz.cubit","suggestedVersionCode":30,"packages":[{"versionName":"1.11.2","versionCode":32},{"versionName":"1.11.0","versionCode":30},{"versionName":"1.10.4","versionCode":29}]}"""
        assertEquals("1.11.0", Versions.fdroid(body))
        // Either order of the two fields, and a code that is only the start of another doesn't match.
        assertEquals("1.2.0", Versions.fdroid("""{"suggestedVersionCode":3,"packages":[{"versionCode":30,"versionName":"1.11.0"},{"versionCode":3,"versionName":"1.2.0"}]}"""))
        assertNull(Versions.fdroid("""{"suggestedVersionCode":31,"packages":[{"versionName":"1.11.0","versionCode":30}]}"""))
        assertNull(Versions.fdroid("<html>not found</html>"))
    }

    @Test fun aStoresVersionIsNewerOnlyWhenItIs() {
        assertTrue(Versions.newer("1.12.0", "1.11.2")); assertTrue(Versions.newer("1.10.0", "1.9.9"))
        assertFalse(Versions.newer("1.11.0", "1.11.2")); assertFalse(Versions.newer("1.12.0", "1.12.0")); assertFalse(Versions.newer("1.12.0", "1.12.0-preview"))
    }
}
