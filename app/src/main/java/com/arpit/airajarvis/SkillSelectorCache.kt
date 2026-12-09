package com.arpit.airajarvis

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject

/**
 * Caches successful UI node selectors ("skills") per app package + app versionName.
 * Automatically invalidates stale entries when an app updates.
 */
object SkillSelectorCache {
    private const val PREF = "aira_skill_selectors"
    private const val KEY_MAP = "selectors_json"
    private const val MAX_ENTRIES = 120

    data class CachedSelector(
        val viewId: String,
        val text: String,
        val contentDesc: String,
        val className: String,
        val appVersion: String
    )

    private fun getAppVersion(ctx: Context, pkg: String): String {
        if (pkg.isBlank()) return "0"
        return try {
            @Suppress("DEPRECATION")
            val pi = ctx.packageManager.getPackageInfo(pkg, 0)
            pi.versionName ?: "0"
        } catch (_: PackageManager.NameNotFoundException) {
            "0"
        } catch (_: Exception) {
            "0"
        }
    }

    private fun makeKey(pkg: String, query: String): String =
        "${pkg.lowercase().trim()}::${query.lowercase().trim()}"

    fun get(ctx: Context, pkg: String, query: String): CachedSelector? {
        if (pkg.isBlank() || query.isBlank()) return null
        return try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val root = JSONObject(sp.getString(KEY_MAP, "{}") ?: "{}")
            val key = makeKey(pkg, query)
            if (!root.has(key)) return null
            val obj = root.optJSONObject(key) ?: return null
            val currentVer = getAppVersion(ctx, pkg)
            val cachedVer = obj.optString("ver", "")
            if (cachedVer.isNotEmpty() && currentVer != "0" && cachedVer != currentVer) {
                // App updated — invalidate so Pilot re-learns fresh selector
                root.remove(key)
                sp.edit().putString(KEY_MAP, root.toString()).apply()
                return null
            }
            CachedSelector(
                viewId = obj.optString("viewId", ""),
                text = obj.optString("text", ""),
                contentDesc = obj.optString("desc", ""),
                className = obj.optString("cls", ""),
                appVersion = cachedVer
            )
        } catch (_: Exception) {
            null
        }
    }

    fun recordSuccess(
        ctx: Context,
        pkg: String,
        query: String,
        viewId: String,
        text: String,
        contentDesc: String,
        className: String
    ) {
        if (pkg.isBlank() || query.isBlank()) return
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val root = JSONObject(sp.getString(KEY_MAP, "{}") ?: "{}")
            if (root.length() >= MAX_ENTRIES) {
                val firstKey = root.keys().next()
                root.remove(firstKey)
            }
            root.put(makeKey(pkg, query), JSONObject().apply {
                put("viewId", viewId)
                put("text", text.take(80))
                put("desc", contentDesc.take(80))
                put("cls", className.take(60))
                put("ver", getAppVersion(ctx, pkg))
                put("ts", System.currentTimeMillis())
            })
            sp.edit().putString(KEY_MAP, root.toString()).apply()
        } catch (_: Exception) {}
    }

    fun invalidate(ctx: Context, pkg: String, query: String) {
        if (pkg.isBlank() || query.isBlank()) return
        try {
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val root = JSONObject(sp.getString(KEY_MAP, "{}") ?: "{}")
            root.remove(makeKey(pkg, query))
            sp.edit().putString(KEY_MAP, root.toString()).apply()
        } catch (_: Exception) {}
    }
}
