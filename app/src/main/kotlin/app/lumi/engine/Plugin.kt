package app.lumi.engine

import eu.kanade.tachiyomi.source.Source

/** What a plugin file says about itself, read without running any of its code. */
data class PluginInfo(
    val packageName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    /** The version of the plugin format it was built for, such as 1.4. Null for novels. */
    val libVersion: Double?,
    /** SHA-256 of the keys it's signed with. */
    val signers: List<String>,
    val adult: Boolean,
    /** It's a script that brings novels, see [app.lumi.novels.NovelSource]. */
    val novels: Boolean = false,
    /** The list a script came from. Scripts have no signature, so only that list can bring a newer version. */
    val from: String? = null,
)

/** A plugin that the user added. One plugin can bring several sources, for example one per language. */
sealed interface Plugin {
    val packageName: String
    val name: String

    data class Ready(val info: PluginInfo, val sources: List<Source>) : Plugin {
        override val packageName get() = info.packageName
        override val name get() = info.name
        val novels get() = info.novels
    }

    /** It's on the phone but doesn't work, for example after an update to Lumi. */
    data class Broken(override val packageName: String, override val name: String, val problem: PluginProblem) : Plugin
}

sealed class PluginProblem(message: String) : Exception(message) {
    class NotAPlugin : PluginProblem("This file isn't a source.")
    class WrongVersion(val version: Double?) : PluginProblem(
        "It was made for plugin version ${version ?: "unknown"}. Lumi reads ${PluginLoader.LIB_VERSIONS.joinToString(" and ")}.",
    )
    class Unsigned : PluginProblem("It isn't signed, so Lumi can't tell who made it.")
    class OtherSigner : PluginProblem("It has the same name as a source you have, but someone else signed it.")
    class Older : PluginProblem("You already have a newer version.")
    class Crashed(val details: String) : PluginProblem("It stopped working: $details")
}
