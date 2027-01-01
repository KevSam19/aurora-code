package com.androidcode.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Prefs(
    val model: String? = null,
    val favourites: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    val variants: Map<String, String> = emptyMap(),
    val theme: String = "system",
    val dynamic: Boolean = false,
    val seed: Int = 0xFF00BFA5.toInt(),
    val style: String = "expressive",
    val amoled: Boolean = false,
    val wallpaper: Boolean = false,
    val wallBlur: Float = 12f,
    val wallLight: Float = -0.35f,
    val fontScale: Float = 1f,
    val font: String = "default",
    val animations: Boolean = true,
    val auroraBg: Boolean = true,
    val bubbleGradient: Boolean = true,
    val deviceControl: Boolean = false,
    val pinned: List<String> = emptyList(),
    val voiceMode: String = "standard",
    val voiceLangs: List<String> = listOf("en-US"),
    val voiceLanguage: String = "en-US",
    val ramblerProvider: String = "gemini",
    val geminiKey: String = "",
    val groqKey: String = "",
    val geminiModel: String = "",
    val groqModel: String = "",
    val collapsed: List<String> = emptyList(),
    val folder: String = "",
    val folderUri: String = "",
    val engineVersion: String = "",
    val externalUrl: String = "",
    val externalPassword: String = "",
    val netMode: String = "direct",
    val autoRotate: Boolean = true,
    val attempts: Int = 15,
    val proxies: List<String> = emptyList(),
    val socks: List<String> = emptyList(),
    val proxyListUrl: String = "",
    val torHost: String = "127.0.0.1",
    val torPort: Int = 9050,
    val rootShell: Boolean = false,
    val termuxTools: Boolean = true,
    val rootTools: Boolean = true,
    val adbTools: Boolean = true,
    val adbAutoConnect: Boolean = true,
    val adbHost: String = "127.0.0.1",
    val adbPort: Int = 5555,
    val adbMode: String = "",
    val adbSource: String = "shizuku",
    val adbSourceChosen: Boolean = false,
) {
    fun json() = jsonOf(
        "model" to model,
        "favourites" to JSONArray(favourites),
        "recent" to JSONArray(recent),
        "variants" to JSONObject(variants),
        "theme" to theme,
        "dynamic" to dynamic,
        "seed" to seed,
        "style" to style,
        "lookVersion" to 2,
        "amoled" to amoled,
        "wallpaper" to wallpaper,
        "wallBlur" to wallBlur.toDouble(),
        "wallLight" to wallLight.toDouble(),
        "fontScale" to fontScale.toDouble(),
        "font" to font,
        "animations" to animations,
        "auroraBg" to auroraBg,
        "bubbleGradient" to bubbleGradient,
        "deviceControl" to deviceControl,
        "pinned" to JSONArray(pinned),
        "voiceMode" to voiceMode,
        "voiceLangs" to JSONArray(voiceLangs),
        "voiceLanguage" to voiceLanguage,
        "ramblerProvider" to ramblerProvider,
        "geminiKey" to Secure.encrypt(geminiKey),
        "groqKey" to Secure.encrypt(groqKey),
        "geminiModel" to geminiModel,
        "groqModel" to groqModel,
        "collapsed" to JSONArray(collapsed),
        "folder" to folder,
        "folderUri" to folderUri,
        "engineVersion" to engineVersion,
        "externalUrl" to externalUrl,
        "externalPassword" to Secure.encrypt(externalPassword),
        "netMode" to netMode,
        "autoRotate" to autoRotate,
        "attempts" to attempts,
        "proxies" to JSONArray(proxies),
        "socks" to JSONArray(socks),
        "proxyListUrl" to proxyListUrl,
        "torHost" to torHost,
        "torPort" to torPort,
        "rootShell" to rootShell,
        "termuxTools" to termuxTools,
        "rootTools" to rootTools,
        "adbTools" to adbTools,
        "adbAutoConnect" to adbAutoConnect,
        "adbHost" to adbHost,
        "adbPort" to adbPort,
        "adbMode" to adbMode,
        "adbSource" to adbSource,
        "adbSourceChosen" to adbSourceChosen,
    )

    companion object {
        private fun file(context: Context) = File(context.filesDir, "prefs.json")

        fun load(context: Context): Prefs {
            val o = runCatching { JSONObject(file(context).readText()) }.getOrNull() ?: return Prefs()
            val freshLook = o.optInt("lookVersion", 0) < 2
            return Prefs(
                model = o.str("model"),
                favourites = o.optJSONArray("favourites").strings(),
                recent = o.optJSONArray("recent").strings(),
                variants = o.optJSONObject("variants")?.let { m -> m.keys().asSequence().associateWith { m.optString(it) } } ?: emptyMap(),
                theme = o.str("theme") ?: "system",
                dynamic = if (freshLook) false else o.optBoolean("dynamic", false),
                seed = if (freshLook) 0xFF00BFA5.toInt() else o.optInt("seed", 0xFF00BFA5.toInt()),
                style = if (freshLook) "expressive" else o.str("style") ?: "expressive",
                amoled = o.optBoolean("amoled"),
                wallpaper = o.optBoolean("wallpaper"),
                wallBlur = o.optDouble("wallBlur", 12.0).toFloat(),
                wallLight = o.optDouble("wallLight", -0.35).toFloat(),
                fontScale = o.optDouble("fontScale", 1.0).toFloat().coerceIn(0.85f, 1.3f),
                font = o.str("font")?.takeIf { it in setOf("default", "sans", "serif", "mono", "cursive") } ?: "default",
                animations = o.optBoolean("animations", true),
                auroraBg = if (freshLook) true else o.optBoolean("auroraBg", true),
                bubbleGradient = if (freshLook) true else o.optBoolean("bubbleGradient", true),
                deviceControl = o.optBoolean("deviceControl"),
                pinned = o.optJSONArray("pinned").strings(),
                voiceMode = o.str("voiceMode") ?: "standard",
                voiceLangs = o.optJSONArray("voiceLangs").strings().ifEmpty { listOf("en-US") }.take(5),
                voiceLanguage = o.str("voiceLanguage") ?: "en-US",
                ramblerProvider = o.str("ramblerProvider") ?: "gemini",
                geminiKey = Secure.decrypt(o.str("geminiKey") ?: ""),
                groqKey = Secure.decrypt(o.str("groqKey") ?: ""),
                geminiModel = o.str("geminiModel") ?: "",
                groqModel = o.str("groqModel") ?: "",
                collapsed = o.optJSONArray("collapsed").strings(),
                folder = o.str("folder") ?: "",
                folderUri = o.str("folderUri") ?: "",
                engineVersion = o.str("engineVersion") ?: "",
                externalUrl = o.str("externalUrl") ?: "",
                externalPassword = Secure.decrypt(o.str("externalPassword") ?: ""),
                netMode = o.str("netMode") ?: "direct",
                autoRotate = o.optBoolean("autoRotate", true),
                attempts = o.optInt("attempts", 15).coerceIn(1, 50),
                proxies = o.optJSONArray("proxies").strings(),
                socks = o.optJSONArray("socks").strings(),
                proxyListUrl = o.str("proxyListUrl") ?: "",
                torHost = o.str("torHost") ?: "127.0.0.1",
                torPort = o.optInt("torPort", 9050),
                rootShell = o.optBoolean("rootShell"),
                termuxTools = o.optBoolean("termuxTools", true),
                rootTools = o.optBoolean("rootTools", true),
                adbTools = o.optBoolean("adbTools", true),
                adbAutoConnect = o.optBoolean("adbAutoConnect", true),
                adbHost = o.str("adbHost") ?: "127.0.0.1",
                adbPort = o.optInt("adbPort", 5555),
                adbMode = o.str("adbMode") ?: "",
                adbSource = if (o.optBoolean("adbSourceChosen")) o.str("adbSource") ?: "shizuku" else "shizuku",
                adbSourceChosen = o.optBoolean("adbSourceChosen"),
            )
        }

        @Synchronized
        fun save(context: Context, prefs: Prefs) {
            val target = file(context)
            val tmp = File(context.filesDir, "prefs.json.tmp")
            tmp.writeText(prefs.json().toString(1))
            if (!tmp.renameTo(target)) {
                runCatching {
                    java.nio.file.Files.move(tmp.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                }.onFailure {
                    target.writeText(prefs.json().toString(1))
                    tmp.delete()
                }
            }
        }
    }
}
