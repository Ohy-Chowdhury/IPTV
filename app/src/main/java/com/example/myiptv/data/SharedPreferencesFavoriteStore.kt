package com.example.myiptv.data

import android.content.Context
import android.content.SharedPreferences

class SharedPreferencesFavoriteStore(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    @Synchronized
    fun getFavoriteIds(): Set<String> {
        return prefs.getStringSet(KEY_FAVORITE_IDS, emptySet())
            ?.toSet()
            .orEmpty()
    }

    @Synchronized
    fun isFavorite(channelId: String): Boolean {
        return prefs.getStringSet(KEY_FAVORITE_IDS, emptySet())
            ?.contains(channelId) == true
    }

    /**
     * Toggles [channelId] in favorites and returns the new state
     * (`true` if added, `false` if removed).
     */
    @Synchronized
    fun toggleFavorite(channelId: String): Boolean {
        val updated = prefs.getStringSet(KEY_FAVORITE_IDS, emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()

        val isNowFavorite = if (updated.contains(channelId)) {
            updated.remove(channelId)
            false
        } else {
            updated.add(channelId)
            true
        }

        prefs.edit()
            .putStringSet(KEY_FAVORITE_IDS, updated)
            .apply()

        return isNowFavorite
    }

    @Synchronized
    fun setFavorite(channelId: String, favorite: Boolean) {
        val updated = prefs.getStringSet(KEY_FAVORITE_IDS, emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()

        val changed = if (favorite) {
            updated.add(channelId)
        } else {
            updated.remove(channelId)
        }

        if (changed) {
            prefs.edit()
                .putStringSet(KEY_FAVORITE_IDS, updated)
                .apply()
        }
    }

    @Synchronized
    fun clear() {
        prefs.edit()
            .remove(KEY_FAVORITE_IDS)
            .apply()
    }

    companion object {
        const val DEFAULT_PREFS_NAME = "my_iptv_favorites"
        private const val KEY_FAVORITE_IDS = "favorite_channel_ids"
    }
}
