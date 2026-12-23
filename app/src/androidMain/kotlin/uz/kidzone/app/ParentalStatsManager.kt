package uz.kidzone.app

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import uz.kidzone.app.auth.AuthGraph

class ParentalStatsManager {

    companion object {
        @JvmStatic
        fun todayPtKey(profileId: String): String =
            "${profileId}_kz_pt_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

        @JvmStatic
        fun todayGlKey(profileId: String): String =
            "${profileId}_kz_gl_" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

        @JvmStatic
        fun parseList(csv: String?): MutableList<String> {
            if (csv.isNullOrEmpty()) return mutableListOf()
            return csv.split(",").toMutableList()
        }

        @JvmStatic
        fun joinList(list: List<String>): String = list.joinToString(",")
    }

    private val prefs: SharedPreferences
    private val profileIdOf: () -> String
    private val profileId: String get() = profileIdOf()
    private var sessionStartMs: Long = 0L
    private val sessionGames: MutableList<String> = mutableListOf()
    private var monitoringSessionId: String? = null
    private var monitoringSessionStarted = false
    private var currentGameId: String? = null
    private var currentGameStartMs = 0L

    /**
     * Follows the active profile (`active_profile_id`), so the session being recorded and the
     * parent dashboard reading it always mean the same child, also after switching profiles.
     */
    constructor(ctx: Context) : this(ctx.getSharedPreferences("kz_prefs", Context.MODE_PRIVATE))

    internal constructor(prefs: SharedPreferences) {
        this.prefs = prefs
        this.profileIdOf = { prefs.getString("active_profile_id", null) ?: "default" }
    }

    // Package-private-equivalent constructor for testing
    internal constructor(prefs: SharedPreferences, profileId: String) {
        this.prefs = prefs
        this.profileIdOf = { profileId }
    }

    fun onSessionStart() {
        if (sessionStartMs != 0L) onSessionEnd()
        sessionStartMs = System.currentTimeMillis()
        sessionGames.clear()
        monitoringSessionId = UUID.randomUUID().toString()
        monitoringSessionStarted = false
        ensureMonitoringSessionStarted()
    }

    fun onSessionEnd() {
        if (sessionStartMs == 0L) return
        val endedAt = System.currentTimeMillis()
        val elapsedMs = endedAt - sessionStartMs
        closeCurrentGame(endedAt)
        ensureMonitoringSessionStarted()
        if (monitoringSessionStarted && FirestoreSync.monitoringEnabled) {
            FirestoreSync.getInstance().recordActivity(
                AuthGraph.currentUid,
                profileId,
                "session_ended",
                sessionId = monitoringSessionId,
                durationSeconds = elapsedMs.coerceAtLeast(0L) / 1000L,
            )
        }
        val elapsed = (elapsedMs / 60_000L).toInt()
        sessionStartMs = 0L
        monitoringSessionId = null
        monitoringSessionStarted = false
        if (elapsed <= 0) return
        val key = todayPtKey(profileId)
        prefs.edit().putInt(key, prefs.getInt(key, 0) + elapsed).apply()
    }

    fun onGameLaunched(gameId: String?) {
        if (gameId.isNullOrEmpty()) return
        val now = System.currentTimeMillis()
        closeCurrentGame(now)
        currentGameId = gameId
        currentGameStartMs = now
        ensureMonitoringSessionStarted()
        FirestoreSync.getInstance().recordActivity(
            AuthGraph.currentUid,
            profileId,
            "game_started",
            sessionId = monitoringSessionId,
            gameId = gameId,
        )
        if (!sessionGames.contains(gameId)) sessionGames.add(gameId)
        val key = todayGlKey(profileId)
        val existing = prefs.getString(key, "") ?: ""
        val list = parseList(existing)
        if (!list.contains(gameId)) {
            list.add(gameId)
            prefs.edit().putString(key, joinList(list)).apply()
        }
    }

    fun getSessionMinutes(): Long {
        if (sessionStartMs == 0L) return 0L
        return (System.currentTimeMillis() - sessionStartMs) / 60_000L
    }

    fun getSessionGames(): List<String> = ArrayList(sessionGames)

    fun getTodayMinutes(): Int {
        val saved = prefs.getInt(todayPtKey(profileId), 0)
        val current = if (sessionStartMs > 0L)
            ((System.currentTimeMillis() - sessionStartMs) / 60_000L).toInt()
        else 0
        return saved + current
    }

    // Second-level granularity of getTodayMinutes(), for a live countdown display.
    // Minutes already flushed to prefs from earlier sessions today keep whole-minute
    // precision (they were rounded down in onSessionEnd); only the in-progress
    // session contributes sub-minute precision.
    fun getTodaySeconds(): Long {
        val savedMinutes = prefs.getInt(todayPtKey(profileId), 0)
        val currentSeconds = if (sessionStartMs > 0L)
            (System.currentTimeMillis() - sessionStartMs) / 1000L
        else 0L
        return savedMinutes * 60L + currentSeconds
    }

    fun getWeeklyMinutes(): IntArray {
        val result = IntArray(7)
        val sdf = SimpleDateFormat("yyyyMMdd", Locale.US)
        val cal = Calendar.getInstance()
        for (i in 6 downTo 0) {
            val key = "${profileId}_kz_pt_" + sdf.format(cal.time)
            result[i] = prefs.getInt(key, 0)
            if (i == 6 && sessionStartMs > 0L) {
                result[i] += ((System.currentTimeMillis() - sessionStartMs) / 60_000L).toInt()
            }
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return result
    }

    fun getTodayGames(): List<String> =
        parseList(prefs.getString(todayGlKey(profileId), "") ?: "")

    /** Back on the home screen: the game's time ends here, not at the next game or session end. */
    fun onGameClosed() = closeCurrentGame(System.currentTimeMillis())

    fun onMonitoringConsentChanged() {
        ensureMonitoringSessionStarted()
    }

    fun onAppError(errorCode: String) {
        FirestoreSync.getInstance().recordActivity(
            AuthGraph.currentUid,
            profileId,
            "error",
            sessionId = monitoringSessionId,
            errorCode = errorCode,
        )
    }

    private fun ensureMonitoringSessionStarted() {
        val sessionId = monitoringSessionId ?: return
        if (monitoringSessionStarted || !FirestoreSync.monitoringEnabled) return
        monitoringSessionStarted = FirestoreSync.getInstance().recordActivity(
            AuthGraph.currentUid,
            profileId,
            "session_started",
            sessionId = sessionId,
        )
    }

    private fun closeCurrentGame(endedAt: Long) {
        val gameId = currentGameId ?: return
        ensureMonitoringSessionStarted()
        FirestoreSync.getInstance().recordActivity(
            AuthGraph.currentUid,
            profileId,
            "game_ended",
            sessionId = monitoringSessionId,
            gameId = gameId,
            durationSeconds = ((endedAt - currentGameStartMs).coerceAtLeast(0L) / 1000L),
        )
        currentGameId = null
        currentGameStartMs = 0L
    }
}
