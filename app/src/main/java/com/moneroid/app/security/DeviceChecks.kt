package com.moneroid.app.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import com.moneroid.app.R
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** Worst last. */
enum class CheckLevel { GOOD, WARNING, BAD }

/** One line of Settings › Info › Device security: what was looked at and what was found. */
class DeviceCheck(@param:StringRes val title: Int, @param:StringRes val result: Int, val level: CheckLevel)

/**
 * Settings › Info › Device security: signs of root are red, settings that
 * weaken the phone are yellow. Local only, needs no permission, never blocks anything.
 */
object DeviceChecks {
    private const val MAX_PATCH_AGE_DAYS = 90L

    fun run(context: Context): List<DeviceCheck> {
        val signs = RootCheck.signs()
        val locked = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        val debugging = Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) != 0
        return listOf(
            check(RootCheck.SU !in signs, CheckLevel.BAD, R.string.check_su, R.string.check_su_ok, R.string.check_su_bad),
            check(RootCheck.TEST_KEYS !in signs, CheckLevel.BAD, R.string.check_keys, R.string.check_keys_ok, R.string.check_keys_bad),
            check(locked, CheckLevel.WARNING, R.string.check_lock, R.string.check_lock_ok, R.string.check_lock_bad),
            check(isRecent(Build.VERSION.SECURITY_PATCH, LocalDate.now()), CheckLevel.WARNING, R.string.check_patch, R.string.check_patch_ok, R.string.check_patch_bad),
            check(!debugging, CheckLevel.WARNING, R.string.check_adb, R.string.check_adb_ok, R.string.check_adb_bad),
        )
    }

    /** The worst single result decides the light. */
    fun overall(checks: List<DeviceCheck>): CheckLevel = checks.maxOfOrNull { it.level } ?: CheckLevel.GOOD

    /** [patch]: Android's "YYYY-MM-DD". Unreadable counts as old. */
    internal fun isRecent(patch: String?, today: LocalDate): Boolean = try {
        ChronoUnit.DAYS.between(LocalDate.parse(patch.orEmpty()), today) <= MAX_PATCH_AGE_DAYS
    } catch (_: DateTimeParseException) {
        false
    }

    private fun check(ok: Boolean, otherwise: CheckLevel, @StringRes title: Int, @StringRes good: Int, @StringRes bad: Int) =
        DeviceCheck(title, if (ok) good else bad, if (ok) CheckLevel.GOOD else otherwise)
}
