package io.github.berusella.wesearch.data

import io.github.berusella.wesearch.logic.BrowseLayout
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file() = File(tmp.root, "settings.json")

    @Test
    fun roundTrip() {
        val s = AppSettings(
            layout = "list", favoritesLayout = "g2", showWebApp = true,
            downloadDir = "/storage/emulated/0/Download/Walls", imageCacheMb = 500, animatePreviews = true,
        )
        SettingsStore(file()).save(s)
        assertEquals(s, SettingsStore(file()).load())
    }

    @Test
    fun sceneConversionSettings() {
        // older files: on by default, Auto
        file().writeText("""{"v":2,"layout":"g2"}""")
        val old = SettingsStore(file()).load()
        assertEquals(true, old.convertAfterDownload)
        assertEquals(weworkshop.mpkg.Quality.AUTO, old.quality)
        SettingsStore(file()).save(old.copy(convertAfterDownload = false, convertQuality = "quarter"))
        val back = SettingsStore(file()).load()
        assertFalse(back.convertAfterDownload)
        assertEquals(weworkshop.mpkg.Quality.QUARTER, back.quality)
        file().writeText("""{"v":2,"convertQuality":"tiny"}""")
        assertEquals("auto", SettingsStore(file()).load().convertQuality)
    }

    @Test
    fun versionOneFileMigrates() {
        // What stages 3 to 5 wrote: one layout for Browse and Favorites.
        file().writeText("""{"v":1,"layout":"g2","showWebApp":true}""")
        val s = SettingsStore(file()).load()
        assertEquals(AppSettings.VERSION, s.v)
        assertEquals(BrowseLayout.G2, s.browseLayout)
        assertEquals(BrowseLayout.G2, s.favLayout) // Favorites keeps what it showed
        assertEquals("g2", s.favoritesLayout)
        assertEquals(true, s.showWebApp)
        assertNull(s.downloadDir)
        assertEquals(250, s.imageCacheMb)
        assertFalse(s.animatePreviews)
    }

    @Test
    fun badValuesFallBack() {
        file().writeText("""{"v":2,"layout":"huge","favoritesLayout":"x","imageCacheMb":7,"downloadDir":"  ","animatePreviews":"yes"}""")
        val s = SettingsStore(file()).load()
        assertEquals(BrowseLayout.G3, s.browseLayout)
        assertEquals("g3", s.favoritesLayout)
        assertEquals(250, s.imageCacheMb)
        assertNull(s.downloadDir)
    }

    @Test
    fun missingFileIsDefaults() {
        val s = SettingsStore(file()).load()
        assertEquals(AppSettings.migrate(AppSettings()), s)
        assertEquals(BrowseLayout.G3, s.favLayout)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun repoSavesChangesAndLayoutsAreSeparate() {
        val scope = TestScope(UnconfinedTestDispatcher())
        val repo = SettingsRepo(SettingsStore(file()), scope)
        repo.update { it.copy(layout = "list") }
        repo.update { it.copy(favoritesLayout = "g2") }
        assertEquals(BrowseLayout.LIST, repo.state.value.browseLayout)
        assertEquals(BrowseLayout.G2, repo.state.value.favLayout)
        // Written on IO; wait for the file to catch up.
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && SettingsStore(file()).load().favoritesLayout != "g2") Thread.sleep(20)
        val back = SettingsStore(file()).load()
        assertEquals("list", back.layout)
        assertEquals("g2", back.favoritesLayout)
    }
}
