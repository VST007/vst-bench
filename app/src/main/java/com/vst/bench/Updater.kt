package com.vst.bench

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.UnknownHostException
import kotlin.concurrent.thread

/**
 * Looks for a newer version and the newest list of phones (Community), downloads an update after a tap on Update and hands it to Android, which checks that it is signed with
 * the same key and installs it over this one. Never during a test: Runner calls [stop] before every test.
 * Everything here is called, and changes its state, on the main thread. Only the work itself has its own thread.
 */
@SuppressLint("StaticFieldLeak") // the context of the whole app
object Updater {
    sealed interface State
    /** Nothing newer, or not checked yet. */
    data object None : State
    sealed interface Found : State { val release: Release }
    data class Available(override val release: Release) : Found
    data class Downloading(override val release: Release, val percent: Int?) : Found
    data class Installing(override val release: Release) : Found
    data class Failed(override val release: Release, val why: String) : Found

    /** How the button "Check for updates" went. */
    enum class Answer { NOT_ASKED, CHECKING, FOUND, NEWEST, FAILED }

    var state: State = None; private set
    var answer = Answer.NOT_ASKED; private set
    var changed: () -> Unit = {}

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var turn = 0 // work from an earlier turn is no longer wanted
    @Volatile private var connection: HttpURLConnection? = null
    private var checking = false
    @Volatile private var session = -1

    private fun prefs(context: Context) = context.getSharedPreferences("update", 0)
    private val folder get() = File(app.cacheDir, "update")

    fun automatic(context: Context) = prefs(context).getBoolean("automatic", true)
    fun setAutomatic(context: Context, on: Boolean) = prefs(context).edit().putBoolean("automatic", on).apply()

    /** The panel opens by itself only once for every version. */
    fun isUnseen(release: Release) = release.versionCode > prefs(app).getInt("seen", 0)
    fun seen(release: Release) {
        prefs(app).edit().putInt("seen", release.versionCode).apply()
        if (answer == Answer.FOUND) answer = Answer.NOT_ASKED
    }

    /** Remembers a version that was found earlier, so it doesn't take another check. */
    fun open(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val text = prefs(app).getString("found", null) ?: return
        val release = Releases.parse(text)
        if (release != null && usable(release)) state = Available(release) else forget()
    }

    /** Nothing newer any more: also deletes the download of the update that was just installed. */
    private fun forget() {
        prefs(app).edit().remove("found").apply()
        val old = folder
        thread { old.deleteRecursively() }
    }

    private fun usable(release: Release) = Releases.usable(release, BuildConfig.VERSION_CODE, BuildConfig.DEBUG)

    private fun set(state: State) { this.state = state; changed() }

    /** From the thread that works: changes something, unless a test or something newer came first. */
    private fun tell(mine: Int, change: () -> Unit) { main.post { if (mine == turn) change() } }

    private fun alive(mine: Int) = mine == turn && !Runner.running

    /** Only for the phone test: another place for the list of phones. */
    var phonesUrl: String? = null

    private fun openPhones(opened: (HttpURLConnection) -> Unit = { connection = it }) = open(phonesUrl?.takeIf { BuildConfig.DEBUG } ?: BuildConfig.PHONES_URL, opened).stream.use { it.readBytes().decodeToString() }

    private fun open(url: String, opened: (HttpURLConnection) -> Unit = { connection = it }): Releases.Answer =
        // Test builds carry their own pretend update, see android.yml.
        if (BuildConfig.DEBUG && url.startsWith(Releases.ASSET)) Releases.Answer(-1, app.assets.open(url.removePrefix(Releases.ASSET)))
        else Releases.open(url, opened)

    /** Quiet: without internet there is simply no notice, and the next time the app opens it tries again. */
    fun checkOnceADay() {
        if (automatic(app) && Releases.due(prefs(app).getLong("checked", 0), System.currentTimeMillis())) check(asked = false)
    }

    fun check(asked: Boolean = true) {
        if (Runner.running) return
        if (state is Downloading || state is Installing) { if (asked) { answer = Answer.FOUND; changed() }; return }
        if (checking) { if (asked) { answer = Answer.CHECKING; changed() }; return }
        val mine = ++turn
        checking = true
        if (asked) { answer = Answer.CHECKING; changed() }
        thread(name = "update check") {
            val text = runCatching { if (alive(mine)) open(BuildConfig.UPDATE_URL).stream.use { it.readBytes().decodeToString() } else null }.getOrNull()
            val release = text?.let(Releases::parse)
            // The phones that other people tested. Without them the last good list stays, and the check for updates counts anyway.
            val phones = runCatching { if (alive(mine)) openPhones() else null }.getOrNull()
            tell(mine) {
                if (phones != null && Community.save(app, phones) && refresh != Refresh.RUNNING) refresh = Refresh.NONE
                checking = false
                val wanted = answer == Answer.CHECKING // also a tap on the button during a check that ran by itself
                if (release != null) prefs(app).edit().putLong("checked", System.currentTimeMillis()).apply()
                if (release != null && usable(release)) {
                    prefs(app).edit().putString("found", text).apply()
                    if (wanted) answer = Answer.FOUND
                    set(Available(release))
                } else {
                    if (wanted) answer = if (release == null) Answer.FAILED else Answer.NEWEST
                    if (release != null) { forget(); set(None) } else changed()
                }
            }
        }
    }

    /** The button Refresh in Compare: only the list of phones. */
    enum class Refresh { NONE, RUNNING, NO_INTERNET, FAILED }

    var refresh = Refresh.NONE; private set
    private var refreshTurn = 0
    @Volatile private var refreshing: HttpURLConnection? = null

    fun refreshPhones() {
        if (Runner.running || refresh == Refresh.RUNNING) return
        val mine = ++refreshTurn
        refresh = Refresh.RUNNING
        changed()
        thread(name = "refresh") {
            val answer = runCatching { openPhones { refreshing = it } }
            main.post {
                if (mine != refreshTurn) return@post
                refreshing = null
                refresh = when {
                    answer.exceptionOrNull() is UnknownHostException -> Refresh.NO_INTERNET
                    answer.getOrNull()?.let { Community.save(app, it) } == true -> Refresh.NONE
                    else -> Refresh.FAILED // the old list stays
                }
                changed()
            }
        }
    }

    fun update() {
        val release = (state as? Found)?.release ?: return
        if (Runner.running || state is Downloading) return
        cut()
        val mine = turn
        set(Downloading(release, null))
        thread(name = "update") {
            try {
                val apk = File(folder.apply { mkdirs() }, "${release.versionCode}.apk")
                apk.delete()
                Releases.save(open(release.apk), apk, release.sha256, { alive(mine) }) { percent -> tell(mine) { set(Downloading(release, percent)) } }
                tell(mine) { set(Installing(release)) }
                runCatching { install(apk, mine) }.onFailure { tell(mine) { failed(PackageInstaller.STATUS_FAILURE) } }
            } catch (e: Releases.WrongFile) {
                tell(mine) { set(Failed(release, "The download was damaged, so nothing was installed. Please try again.")) }
            } catch (e: Exception) {
                tell(mine) { set(Failed(release, "The update couldn\u2019t be downloaded. Check your internet connection and free storage.")) }
            }
        }
    }

    /** Ends whatever runs now: nobody waits for it any more. */
    private fun cut() {
        turn++
        checking = false
        connection?.let { c -> thread { runCatching { c.disconnect() } } }
        connection = null
        if (session >= 0) runCatching { app.packageManager.packageInstaller.abandonSession(session) }
        session = -1
    }

    /** A test starts. A found version stays, so the update can go on after it. */
    fun stop() {
        if (!::app.isInitialized) return
        cut()
        refreshTurn++
        refresh = Refresh.NONE
        refreshing?.let { c -> thread { runCatching { c.disconnect() } } }
        refreshing = null
        answer = Answer.NOT_ASKED
        (state as? Found)?.let { state = Available(it.release) }
        changed()
    }

    private fun install(apk: File, mine: Int) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            // An app may update itself without a second question. The phone can still decide to ask.
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { open ->
                open.openWrite("app", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    open.fsync(out)
                }
                // Mutable, because Android adds the result to it.
                val result = PendingIntent.getBroadcast(app, id, Intent(app, InstallResult::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                // On the main thread, where a test starts too: so a test can never start between this look and the install.
                val done = java.util.concurrent.CountDownLatch(1)
                var problem: Throwable? = null
                main.post {
                    problem = runCatching { if (!alive(mine)) throw Releases.Cancelled(); session = id; open.commit(result.intentSender) }.exceptionOrNull()
                    done.countDown()
                }
                done.await()
                problem?.let { throw it }
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Android reports how session [id] goes. [question]: it wants the user to confirm. */
    fun onResult(id: Int, status: Int, question: Intent?) {
        if (id != session) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (question != null && runCatching { app.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
            return failed(PackageInstaller.STATUS_FAILURE)
        }
        failed(status)
    }

    /** After a success Android closes the app, so there is nothing to show. */
    private fun failed(status: Int) {
        session = -1
        val release = (state as? Found)?.release ?: return
        set(when (status) {
            PackageInstaller.STATUS_SUCCESS -> None
            PackageInstaller.STATUS_FAILURE_ABORTED -> Available(release) // the user said no
            PackageInstaller.STATUS_FAILURE_BLOCKED -> Failed(release, "Your phone blocked the update. On a Samsung phone, Auto Blocker may be on.")
            PackageInstaller.STATUS_FAILURE_STORAGE -> Failed(release, "There isn\u2019t enough free storage for the update.")
            else -> Failed(release, "Android couldn\u2019t install the update. Please try again.")
        })
    }
}

/** Android reports here how an update goes. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Updater.open(context)
        Updater.onResult(
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1), intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java),
        )
    }
}
