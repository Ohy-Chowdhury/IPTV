package com.example.myiptv.data

import android.content.Context

class SharedPreferencesFavoriteStore(context: Context) : FavoriteStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet().orEmpty()

    override fun save(favoriteIds: Set<String>) {
        // Save a defensive copy so SharedPreferences persists changes reliably
        prefs.edit().putStringSet(KEY_FAVORITES, HashSet(favoriteIds)).apply()
    }

    companion object {
        private const val PREFS_NAME = "iptv_prefs"
        private const val KEY_FAVORITES = "favorite_channel_ids"
    }
}
