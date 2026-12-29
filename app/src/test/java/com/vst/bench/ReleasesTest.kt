package com.vst.bench

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

class ReleasesTest {
    private val apk = ByteArray(300_000) { (it * 7).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private fun release(code: Int, url: String) = Release(code, "1.0", url, sha, "", "")

    @Test fun onlyNewerFilesFromOurOwnReleases() {
        val ours = "${Releases.REPO}/releases/download/v1/a.apk"
        assertTrue(Releases.usable(release(22, ours), 21, false))
        assertFalse(Releases.usable(release(21, ours), 21, false))
        assertFalse(Releases.usable(release(22, "https://example.com/a.apk"), 21, true))
        assertFalse(Releases.usable(release(22, "asset:a.apk"), 21, false))
        assertTrue(Releases.usable(release(22, "asset:a.apk"), 21, true))
        assertNull(Releases.parse("<html>"))
        assertNull(Releases.parse("{}"))
    }

    @Test fun atMostOnceADay() {
        val day = 24 * 3600 * 1000L
        assertTrue(Releases.due(0, 1798480000000))
        assertFalse(Releases.due(1000, 1000 + day - 1))
        assertTrue(Releases.due(1000, 1000 + day))
        assertTrue(Releases.due(5000, 1000)) // the clock was set back
    }

    @Test fun whatIsNew() {
        val version = File("build.gradle.kts").readText().substringAfter("versionName = \"").substringBefore('"')
        val notes = File("../release-notes/$version.md").readText()
        assertEquals(notes.lines().count { it.isNotBlank() }, Releases.highlights(notes).size)
        assertEquals("Updates inside the app" to "VST Bench finds new versions by itself and installs them after a tap.", Releases.highlights("- **Updates inside the app:** VST Bench finds new versions by itself and installs them after a tap.")[0])
    }

    /** The part that a test build can't try: a real download, here from a small server on this computer. */
    @Test fun downloadsOverTheNetwork() {
        val json = "{\"versionCode\":22,\"versionName\":\"1.0\",\"apk\":\"x\",\"sha256\":\"$sha\"}".toByteArray()
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { s ->
                    val lines = s.getInputStream().bufferedReader()
                    val path = lines.readLine().split(" ")[1]
                    while (lines.readLine().isNotEmpty()) Unit
                    val body = when (path) { "/app.json" -> json; "/app.apk" -> apk; else -> null }
                    val head = if (body == null) "HTTP/1.1 404 Not Found\r\nContent-Length: 0" else "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}"
                    s.getOutputStream().run { write("$head\r\nConnection: close\r\n\r\n".toByteArray()); body?.let(::write); flush() }
                }
            }
        }
        val file = File.createTempFile("bench", ".apk").also { it.delete() }
        val part = File(file.path + ".part")
        try {
            val at = "http://127.0.0.1:${server.localPort}"
            assertEquals(22, Releases.parse(Releases.open("$at/app.json").stream.use { it.readBytes().decodeToString() })!!.versionCode)
            assertTrue(runCatching { Releases.open("$at/nothing") }.isFailure)
            val steps = mutableListOf<Int?>()
            Releases.save(Releases.open("$at/app.apk"), file, sha, { true }) { steps += it }
            assertTrue(file.readBytes().contentEquals(apk) && steps.last() == 100)
            file.delete()
            // A damaged file, and a test that starts halfway: nothing is left behind.
            assertTrue(runCatching { Releases.save(Releases.open("$at/app.apk"), file, "00", { true }) {} }.exceptionOrNull() is Releases.WrongFile)
            var looks = 0
            assertTrue(runCatching { Releases.save(Releases.open("$at/app.apk"), file, sha, { ++looks < 3 }) {} }.exceptionOrNull() is Releases.Cancelled)
            assertFalse(file.exists() || part.exists())
        } finally {
            server.close()
            file.delete()
        }
    }
}
