package com.example.myiptv.data

import android.content.Context
import android.content.SharedPreferences

class SharedPreferencesFavoriteStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getAll(): Set<String> {
        return prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()
    }

    fun isFavorite(channelUrl: String): Boolean {
        return getAll().contains(channelUrl)
    }

    fun toggle(channelUrl: String): Boolean {
        val updated = prefs.getStringSet(KEY_FAVORITES, emptySet())?.toMutableSet() ?: mutableSetOf()
        val nowFavorite = if (updated.contains(channelUrl)) {
            updated.remove(channelUrl)
            false
        } else {
            updated.add(channelUrl)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITES, updated).apply()
        return nowFavorite
    }

    fun setFavorite(channelUrl: String, favorite: Boolean) {
        val updated = prefs.getStringSet(KEY_FAVORITES, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (favorite) updated.add(channelUrl) else updated.remove(channelUrl)
        prefs.edit().putStringSet(KEY_FAVORITES, updated).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_FAVORITES).apply()
    }

    companion object {
        private const val PREFS_NAME = "myiptv_favorites"
        private const val KEY_FAVORITES = "favorite_urls"
    }
}
