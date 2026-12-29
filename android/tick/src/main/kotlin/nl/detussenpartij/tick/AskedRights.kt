package nl.detussenpartij.tick

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import java.security.MessageDigest

/**
 * Which permissions Android asked for already, so Tick knows whether it still does. `shouldShowRequestPermissionRationale`
 * alone cannot say: it is false before anybody asked, true after the first refusal, and false again once it is refused
 * for good. So the phone keeps a mark per permission ([after]); it is of this phone, not of an account, and goes when the
 * permission is given.
 */
internal object AskedRights {
    /** Nobody asked, or it was allowed since. */
    const val NEVER = 0

    /** Asked once, and the answer was no without a refusal that Android counts: put aside, or refused for good before Tick kept this. */
    const val ASKED = 1

    /** Refused at least once. Android asks again while it would like it explained; when it does not any more, it is for good. */
    const val REFUSED = 2

    /** The mark that follows on [mark]. [rationale]: Android would like it explained; [answered]: the question was just answered, not only looked at. */
    fun after(mark: Int, granted: Boolean, rationale: Boolean, answered: Boolean): Int = when {
        granted -> NEVER
        rationale -> REFUSED
        answered -> (mark + 1).coerceAtMost(REFUSED)
        else -> mark
    }

    /** Does Android not ask any more? */
    fun final(mark: Int, granted: Boolean, rationale: Boolean): Boolean = !granted && !rationale && mark == REFUSED

    /** The question for [answers] (`RequestMultiplePermissions`; empty when it was called off) was answered. For every place that asks. */
    fun answered(context: Context, answers: Map<String, Boolean>) {
        val activity = context.activity() ?: return
        for (check in PhoneCheck.entries) PhoneChecks.permission(check)?.takeIf { it in answers }?.let { look(activity, it, answered = true) }
    }

    /** What Android does not ask for any more. Cheap; nothing without an activity behind [context], for that is what Android wants to know. */
    fun refused(context: Context): Set<PhoneCheck> {
        val activity = context.activity() ?: return emptySet()
        return PhoneCheck.entries.filterTo(mutableSetOf()) { check -> PhoneChecks.permission(check)?.let { look(activity, it, answered = false) } == true }
    }

    private fun look(activity: Activity, permission: String, answered: Boolean): Boolean {
        val prefs = RightsKept.prefs(activity)
        val key = "asked_" + permission.substringAfterLast('.')
        val mark = prefs.getInt(key, NEVER)
        val granted = activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val rationale = !granted && activity.shouldShowRequestPermissionRationale(permission)
        val now = after(mark, granted, rationale, answered)
        if (now != mark) prefs.edit().apply { if (now == NEVER) remove(key) else putInt(key, now) }.apply()
        return final(now, granted, rationale)
    }

    private tailrec fun Context.activity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext?.activity()
        else -> null
    }
}

/** The file where the phone keeps what was said about its permissions. It is read at the start of the app ([BatteryChoice.load]), so nobody waits for it. */
internal object RightsKept {
    fun prefs(context: Context) = context.applicationContext.getSharedPreferences("tick_phone", Context.MODE_PRIVATE)!!
}

/** Which account something kept on the phone is of, without saying who: only a mark of it. */
internal fun accountMark(base: String, userId: String): String =
    MessageDigest.getInstance("SHA-256").digest("$base\n$userId".toByteArray()).take(8).joinToString("") { "%02x".format(it) }
