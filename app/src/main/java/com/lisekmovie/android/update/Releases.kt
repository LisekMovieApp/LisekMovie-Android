package com.lisekmovie.android.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/*
 * Checking for a newer app version on GitHub Releases, as LisekMovie-Desktop
 * does (`lisek-core/src/updates.rs`).
 *
 * The check reads the public release list of the repository and sends no data
 * about the user or their servers. A release's APK is used only after it
 * matches the release's `SHA256SUMS`.
 */

/** Repository whose GitHub releases are this app's updates. */
const val RELEASES_REPO = "LisekMovieApp/LisekMovie-Android"

/** Name of the checksum file every release carries. */
const val CHECKSUMS = "SHA256SUMS"

/** Largest package the app downloads. */
const val MAX_PACKAGE_BYTES: Long = 256L * 1024 * 1024

/** Name of the APK in a release, as `release.yml` uploads it. */
fun apkName(version: String) = "LisekMovie-$version.apk"

/** A published release. */
data class Release(
    /** Git tag, e.g. `v0.2.0`. */
    val tag: String,
    /** Version without the leading `v`. */
    val version: String,
    val name: String,
    /** Web page of the release. */
    val url: String,
    val prerelease: Boolean,
    val assets: List<Asset>,
) {
    fun asset(name: String): Asset? = assets.firstOrNull { it.name == name }
}

/** One file of a release. */
data class Asset(val name: String, val url: String, val size: Long)

class UpdateException(message: String) : IOException(message)

@Serializable
internal data class GithubAsset(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long = 0,
)

@Serializable
internal data class GithubRelease(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val assets: List<GithubAsset> = emptyList(),
)

private val json = Json { ignoreUnknownKeys = true }

internal fun parseReleases(body: String): List<GithubRelease> = json.decodeFromString(body)

/**
 * Newest release that is newer than [current], or null when [current] is up
 * to date. Drafts never count; pre-releases count only when
 * [includePrereleases] is set or [current] is a pre-release itself.
 */
internal fun pickNewer(releases: List<GithubRelease>, current: String, includePrereleases: Boolean): Release? {
    val now = Version.parse(current) ?: return null
    val allowPre = includePrereleases || now.pre != null
    return releases
        .asSequence()
        .filter { !it.draft && (allowPre || !it.prerelease) }
        .mapNotNull { r -> Version.parse(r.tagName)?.let { it to r } }
        .filter { (version, _) -> version > now }
        .maxByOrNull { it.first }
        ?.let { (version, r) ->
            Release(
                tag = r.tagName,
                version = version.toString(),
                name = r.name?.takeIf { it.isNotEmpty() } ?: r.tagName,
                url = r.htmlUrl,
                prerelease = r.prerelease,
                assets = r.assets.map { Asset(it.name, it.browserDownloadUrl, it.size) },
            )
        }
}

/** Parses `sha256sum` output (`<hex>  <name>` or `<hex> *<name>`): file name to lower-case digest. */
fun parseChecksums(text: String): Map<String, String> =
    text.lineSequence()
        .mapNotNull { line ->
            val trimmed = line.trim()
            val split = trimmed.indexOfFirst { it.isWhitespace() }
            if (split < 0) return@mapNotNull null
            val digest = trimmed.substring(0, split)
            val name = trimmed.substring(split).trimStart().trimStart('*')
            val valid = digest.length == 64 && digest.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            if (valid && name.isNotEmpty()) name to digest.lowercase() else null
        }
        .toMap()

/**
 * Copies [input] to [dest], at most [limit] bytes, and checks the SHA-256
 * against [expected] (hex). [expected] null skips the check (debug builds
 * only, see [ReleaseClient.download]). On any error [dest] is removed.
 */
fun copyVerified(
    input: InputStream,
    dest: File,
    expected: String?,
    limit: Long = MAX_PACKAGE_BYTES,
    progress: (Long) -> Unit = {},
) {
    try {
        val sha = MessageDigest.getInstance("SHA-256")
        var received = 0L
        dest.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                received += n
                if (received > limit) throw UpdateException("the package is too large")
                sha.update(buffer, 0, n)
                out.write(buffer, 0, n)
                progress(received)
            }
            out.fd.sync()
        }
        val digest = sha.digest().joinToString("") { "%02x".format(it) }
        if (expected != null && !digest.equals(expected, ignoreCase = true)) {
            throw UpdateException("checksum mismatch for ${dest.name}")
        }
    } catch (e: Throwable) {
        dest.delete()
        throw e
    }
}

/** `https://` only: the APK and its checksums never come over plain HTTP. */
internal fun allowedUrl(url: String) = url.startsWith("https://")

/** Talks to the GitHub API and downloads release files. */
class ReleaseClient(http: OkHttpClient, private val userAgent: String) {
    // Redirects (GitHub sends downloads to its CDN) may not drop to plain HTTP.
    private val http = http.newBuilder().followSslRedirects(false).build()

    /** Newest release newer than [current], or null when up to date. */
    suspend fun newerRelease(current: String, includePrereleases: Boolean = false): Release? =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("https://api.github.com/repos/$RELEASES_REPO/releases?per_page=30")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", userAgent)
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw UpdateException("GitHub answered HTTP ${response.code}")
                pickNewer(parseReleases(response.body?.string().orEmpty()), current, includePrereleases)
            }
        }

    /** The release's `SHA256SUMS`, or null when the release has none. */
    suspend fun checksums(release: Release): Map<String, String>? = withContext(Dispatchers.IO) {
        val asset = release.asset(CHECKSUMS) ?: return@withContext null
        if (!allowedUrl(asset.url)) throw UpdateException("insecure download address")
        http.newCall(get(asset.url)).execute().use { response ->
            if (!response.isSuccessful) throw UpdateException("$CHECKSUMS: HTTP ${response.code}")
            val body = response.body ?: throw UpdateException("$CHECKSUMS is empty")
            if (body.contentLength() > 1024 * 1024) throw UpdateException("$CHECKSUMS is too large")
            parseChecksums(body.string())
        }
    }

    /**
     * Downloads [asset] to [dest] and checks it against [expected]. [progress]
     * gets the bytes received so far and the total (0 when unknown).
     */
    suspend fun download(asset: Asset, expected: String?, dest: File, progress: (Long, Long) -> Unit) =
        withContext(Dispatchers.IO) {
            if (!allowedUrl(asset.url)) throw UpdateException("insecure download address")
            if (asset.size > MAX_PACKAGE_BYTES) throw UpdateException("the package is too large")
            http.newCall(get(asset.url)).execute().use { response ->
                if (!response.isSuccessful) throw UpdateException("${asset.name}: HTTP ${response.code}")
                val body = response.body ?: throw UpdateException("${asset.name} is empty")
                val total = asset.size.takeIf { it > 0 } ?: body.contentLength().coerceAtLeast(0)
                body.byteStream().use { input ->
                    copyVerified(input, dest, expected) { got -> progress(got, total) }
                }
            }
        }

    private fun get(url: String) = Request.Builder().url(url).header("User-Agent", userAgent).build()
}

/**
 * `MAJOR.MINOR.PATCH[-PRE]`, ordered like SemVer, except that pre-release
 * parts compare naturally (`m10` after `m9`). Same rules as the desktop client.
 */
data class Version(val major: Long, val minor: Long, val patch: Long, val pre: String?) : Comparable<Version> {
    override fun compareTo(other: Version): Int {
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch }).let { if (it != 0) return it }
        return when {
            pre == null && other.pre == null -> 0
            // A release is newer than its pre-releases.
            pre == null -> 1
            other.pre == null -> -1
            else -> comparePre(pre, other.pre)
        }
    }

    override fun toString() = "$major.$minor.$patch" + (pre?.let { "-$it" } ?: "")

    companion object {
        /** Parses `1.2.3`, `v1.2.3-m4`; build metadata (`+…`) is ignored. */
        fun parse(text: String): Version? {
            val plain = text.trim().trimStart('v', 'V').substringBefore('+')
            val core: String
            val pre: String?
            val dash = plain.indexOf('-')
            if (dash >= 0) {
                core = plain.substring(0, dash)
                pre = plain.substring(dash + 1).ifEmpty { return null }
            } else {
                core = plain
                pre = null
            }
            val parts = core.split('.')
            if (parts.size != 3) return null
            val numbers = parts.map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
            return Version(numbers[0], numbers[1], numbers[2], pre)
        }

        private fun comparePre(a: String, b: String): Int {
            val left = a.split('.')
            val right = b.split('.')
            for (i in 0 until maxOf(left.size, right.size)) {
                if (i >= left.size) return -1
                if (i >= right.size) return 1
                val c = natural(left[i], right[i])
                if (c != 0) return c
            }
            return 0
        }

        /** Compares `m4` and `m10` as (`m`, 4) and (`m`, 10). */
        private fun natural(a: String, b: String): Int {
            fun split(s: String): Pair<String, Long?> {
                val text = s.trimEnd { it.isDigit() }
                return text to s.substring(text.length).toLongOrNull()
            }
            val (ta, na) = split(a)
            val (tb, nb) = split(b)
            return compareValues(ta, tb).takeIf { it != 0 }
                ?: compareValues(na, nb).takeIf { it != 0 }
                ?: a.compareTo(b)
        }
    }
}
