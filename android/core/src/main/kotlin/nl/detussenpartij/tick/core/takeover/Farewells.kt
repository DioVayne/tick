package nl.detussenpartij.tick.core.takeover

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.text
import java.net.URLEncoder

/**
 * The logouts the app before this one could not finish (`Farewell.java`): somebody logged out without a connection, and
 * the changes that still waited and the end of the key are owed to the server. Each has its own address and key; nothing
 * of it is of who is logged in now. Kept under [OldApp.FAREWELL] until it is done, so it survives an app that is ended.
 */
internal class Farewells(context: Context, private val login: Login, private val clock: () -> Long = System::currentTimeMillis) {
    private val prefs: SharedPreferences by lazy { context.applicationContext.getSharedPreferences(OldApp.FILE, Context.MODE_PRIVATE) }

    /** Is there one left? */
    fun waits(): Boolean = !OldApp.text(prefs, OldApp.FAREWELL).isNullOrEmpty()

    /** Goes on with what is left; blocks on the network. True: nothing is left. */
    @Synchronized
    fun run(): Boolean {
        if (!waits()) return true
        val all = OldApp.objects(OldApp.text(prefs, OldApp.FAREWELL)).toMutableList()
        if (all.isEmpty()) keep(all) // nothing in it can be read
        var i = 0
        while (i < all.size) {
            if (finish(all[i]) { all[i] = it; keep(all) }) all.removeAt(i) else i++
            keep(all)
        }
        return all.isEmpty()
    }

    /** One goodbye. [step] keeps how far it is. False: later again. */
    private fun finish(one: JsonObject, step: (JsonObject) -> Unit): Boolean {
        val account = Account(one.text("base").orEmpty(), one.text("token").orEmpty(), "")
        if (account.base.isEmpty() || account.token.isEmpty()) return true // nothing can be said without them
        val ops = OldApp.objects(one["ops"]?.toString()).toMutableList()
        while (ops.isNotEmpty()) {
            val item = ops.first()
            val body = OldApp.json(item.text("body")) as? JsonObject
            val path = path(item)
            if (path != null && body != null) {
                val sent = JsonObject(body + ("sent" to JsonPrimitive(IsoTime.format(clock()))))
                val res = login.last(account, "POST", path, sent)
                if (res is ApiResult.Unauthorized) return true // the key is over already
                if (!answered(res)) return false
            }
            ops.removeAt(0)
            step(JsonObject(one + ("ops" to JsonArray(ops))))
        }
        return login.last(account, "DELETE", "/api/keys/self").let { it is ApiResult.Unauthorized || answered(it) }
    }

    /** Tick itself answered, yes or no; not: no connection, an error that passes, or a page of something in between. */
    private fun answered(res: ApiResult): Boolean = when (res) {
        is ApiResult.Ok -> res.obj != null
        is ApiResult.Refused -> !ApiResult.passing(res.status)
        else -> false
    }

    private fun path(item: JsonObject): String? {
        val id = item.text("id")?.takeIf { it.isNotBlank() } ?: return null
        return when (item.text("op")) {
            "create" -> "/api/tasks"
            "done", "reopen" -> "/api/tasks/${URLEncoder.encode(id, "UTF-8").replace("+", "%20")}/${item.text("op")}"
            else -> null
        }
    }

    private fun keep(all: List<JsonObject>) {
        val edit = prefs.edit()
        if (all.isEmpty()) edit.remove(OldApp.FAREWELL) else edit.putString(OldApp.FAREWELL, JsonArray(all).toString())
        edit.commit()
    }
}
