package com.lisekmovie.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// The administrator's panel (panel/PanelActivity.kt) is the server's web app. Its session is a
// cookie of its own: the app asks for a ticket (`POST /api/admin/panel-ticket`, feature
// `panel_ticket`) and opens the page it gets, which trades the ticket for the cookie. The app's
// own tokens never reach a page.

@Serializable
internal data class PanelTicketRequest(
    /** The panel opens in this app: its session belongs to this device. */
    @SerialName("in_app") val inApp: Boolean,
)

@Serializable
data class PanelTicket(
    /** `/open-panel?app=1#...`: works once, for a minute. */
    val path: String = "",
) {
    /** Not in a log. */
    override fun toString() = "PanelTicket"
}

/** The web panel of the server at [base]. */
class PanelSite(val base: HttpUrl) {
    /** The panel itself, for servers without tickets: the page asks to sign in. */
    val signInPage: HttpUrl get() = ApiClient.join(base, "admin")

    /** Whether [url] belongs to this server; anything else opens in the browser. */
    fun owns(url: String): Boolean {
        val other = url.toHttpUrlOrNull() ?: return false
        return other.scheme == base.scheme && other.host == base.host && other.port == base.port
    }

    companion object {
        private const val COOKIE = "lisek_session"

        /** The session token in a `Cookie` header, or null: nobody is signed in there. */
        fun sessionIn(cookies: String?): String? = cookies.orEmpty()
            .split(';')
            .map { it.trim().split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == COOKIE }
            ?.get(1)
            ?.takeIf { token -> token.isNotEmpty() && token.all { it.isLetterOrDigit() || it == '-' || it == '_' } }
    }
}
