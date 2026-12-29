package com.vst.bench

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A version of the app, as app.json on the web describes it. [page]: the release page, [notes]: what is new, in Markdown. */
data class Release(val versionCode: Int, val versionName: String, val apk: String, val sha256: String, val page: String, val notes: String)

/** Reading and downloading releases. No Android in here, so it can be tested on a computer. */
object Releases {
    const val REPO = "https://github.com/VST007/vst-bench"
    const val ASSET = "asset:"
    private const val DAY = 24 * 60 * 60 * 1000L
    private val BULLET = Regex("""^- \*\*(.+?):?\*\*\s*(.+)$""")

    fun parse(text: String): Release? = runCatching {
        val r = JSONObject(text)
        Release(r.getInt("versionCode"), r.getString("versionName"), r.getString("apk"), r.getString("sha256"), r.optString("page"), r.optString("notes"))
    }.getOrNull()

    /** Newer, and a file from the app's own releases, whatever app.json says. [inside]: also the pretend update in a test build. */
    fun usable(release: Release, installed: Int, inside: Boolean) = release.versionCode > installed &&
        (release.apk.startsWith("$REPO/releases/download/") || inside && release.apk.startsWith(ASSET))

    /** At most once a day. A clock that was set back doesn't stop it. */
    fun due(last: Long, now: Long) = now - last !in 0 until DAY

    /** The bullets of release-notes/<version>.md: a title and its text. */
    fun highlights(notes: String): List<Pair<String, String>> =
        notes.lines().mapNotNull { line -> BULLET.find(line.trim())?.destructured?.let { (title, text) -> title to text } }

    /** [length] is -1 when it isn't known. */
    class Answer(val length: Long, val stream: InputStream)

    /** [opened] gets the connection, so that it can be cut off when a test starts. */
    fun open(url: String, opened: (HttpURLConnection) -> Unit = {}): Answer {
        val c = URL(url).openConnection() as HttpURLConnection
        opened(c)
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "VST Bench Android")
        if (c.responseCode != 200) { c.disconnect(); throw IOException("HTTP ${c.responseCode}") }
        return Answer(c.contentLengthLong, c.inputStream)
    }

    class WrongFile : IOException("not the right file")
    class Cancelled : IOException("cancelled")

    /** Saves a download as [file], but only when it is exactly the file that app.json promised. [alive]: false stops it. */
    fun save(answer: Answer, file: File, sha256: String, alive: () -> Boolean, progress: (Int?) -> Unit) {
        val part = File(file.path + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            answer.stream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var shown: Int? = null
                    while (true) {
                        if (!alive()) throw Cancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        val percent = if (answer.length > 0) (done * 100 / answer.length).toInt().coerceAtMost(100) else null
                        if (percent != shown) { shown = percent; progress(percent) }
                    }
                }
            }
            if (!alive()) throw Cancelled()
            if (!digest.digest().joinToString("") { "%02x".format(it) }.equals(sha256, ignoreCase = true)) throw WrongFile()
            if (!part.renameTo(file)) throw IOException("couldn't save the file")
        } finally {
            part.delete()
        }
    }
}
