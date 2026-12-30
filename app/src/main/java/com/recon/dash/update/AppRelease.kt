package com.recon.dash.update

import org.json.JSONObject

/** A version published on GitHub, with the installer that fits this build. */
data class AppRelease(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
    /** Lower-case hex; null when GitHub gave none. */
    val sha256: String?,
) {
    fun isNewerThan(installed: String): Boolean {
        val mine = numbers(version)
        val theirs = numbers(installed)
        for (i in 0 until maxOf(mine.size, theirs.size)) {
            val d = mine.getOrElse(i) { 0 }.compareTo(theirs.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    companion object {
        /**
         * GitHub's "latest release" answer. A debug build is another app for Android, so it only takes
         * the file ending in "-debug.apk", and a release build only the other. Null when there is none.
         */
        fun parse(json: String, debug: Boolean): AppRelease? = runCatching {
            val root = JSONObject(json)
            val version = root.getString("tag_name").trim().removePrefix("v")
            if (numbers(version).isEmpty()) return null
            val assets = root.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull {
                val name = it.getString("name").lowercase()
                name.endsWith(".apk") && name.endsWith("-debug.apk") == debug
            } ?: return null
            AppRelease(
                version = version,
                notes = if (root.isNull("body")) "" else plain(root.optString("body")),
                apkUrl = apk.getString("browser_download_url"),
                sizeBytes = apk.getLong("size"),
                sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
            )
        }.getOrNull()

        /** "v0.2.0" from where the releases page sends to for its latest one; null when there is none. */
        fun tagIn(location: String?): String? =
            location?.substringAfter("/releases/tag/", "")?.takeIf { TAG.matches(it) }

        /** The installer's name in every release: the releases page is not asked for the list. */
        fun apkName(tag: String, debug: Boolean): String =
            "Waydash-${tag.removePrefix("v")}${if (debug) "-debug" else ""}.apk"

        /** What [parse] reads, for a release found without GitHub's own answer: no notes and no checksum. */
        fun json(tag: String, apkName: String, apkUrl: String, sizeBytes: Long): String = JSONObject()
            .put("tag_name", tag)
            .put("assets", org.json.JSONArray().put(JSONObject()
                .put("name", apkName).put("browser_download_url", apkUrl).put("size", sizeBytes)))
            .toString()

        private val TAG = Regex("v?[0-9]+(\\.[0-9]+)*")

        /** "0.12.1-beta" → 0, 12, 1. */
        private fun numbers(version: String): List<Int> =
            version.substringBefore('-').split('.').map { it.toIntOrNull() ?: return emptyList() }

        /** Release notes are Markdown: drop the marks a dialog would show as they are. */
        private fun plain(markdown: String): String = markdown.replace("\r", "").lines().joinToString("\n") { line ->
            line.replace(Regex("^#+ +"), "").replace(Regex("^( *)[-*] +"), "$1• ").replace("**", "").replace("`", "")
        }.trim()
    }
}
