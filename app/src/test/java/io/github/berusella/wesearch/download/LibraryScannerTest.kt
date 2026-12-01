package io.github.berusella.wesearch.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LibraryScannerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** open() returns null for a symlinked item folder; delete must turn that into Refused and touch nothing. */
    @Test
    fun deleteRefusesASymlinkedItemFolder() {
        val root = tmp.newFolder("WE-Workshop")
        val outside = tmp.newFolder("victim")
        val precious = File(outside, "precious.txt").apply { writeText("keep me") }
        Files.createSymbolicLink(File(root, "50").toPath(), outside.toPath())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val scanner = LibraryScanner(scope, { root }, { emptyList() })
            val r = scanner.delete(50, null)
            assertTrue(r.toString(), r is ItemFolder.DeleteResult.Refused)
            assertEquals("not a Workshop item folder", (r as ItemFolder.DeleteResult.Refused).reason)
            assertEquals("keep me", precious.readText())
            assertTrue(Files.isSymbolicLink(File(root, "50").toPath()))
        } finally {
            scope.cancel()
        }
    }
}
