package com.vaeryn.echomem.core

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import kotlin.collections.iterator

enum class PrefKey(val key: String) {
    TRUSTED_CA("trusted_ca_pem"),
    BOUND_SERVER_ID("bound_server_id"),
    BOUND_SERVER_NAME("bound_server_name"),
    PROFILE_ID("profile_id"),
}

class AppPreferences @Inject constructor(
    private val prefs : SharedPreferences
) {
    fun hasString(key: PrefKey): Boolean {
        return getString(key) != null
    }

    private val _profileId = MutableStateFlow(getString(PrefKey.PROFILE_ID))
    val profileId: StateFlow<String?> = _profileId

    fun getString(key: PrefKey): String? {
        return prefs.getString(key.key, null)
    }

    fun requireString(key: PrefKey): String {
        return prefs.getString(key.key, null)
            ?: throw RuntimeException("Cannot get ${key.key} as string as it is not set")
    }

    fun hasEverPaired() : Boolean {
        return hasString(PrefKey.BOUND_SERVER_ID) && hasString(PrefKey.TRUSTED_CA)
    }

    fun saveStrings(values: Map<PrefKey, String?>) {
        prefs.edit(commit = true) {
            for (entry in values) {
                if (entry.key == PrefKey.PROFILE_ID) {
                    _profileId.value = entry.value
                }
                putString(entry.key.key, entry.value)
            }
        }
    }

    fun clear(keys: List<PrefKey>) {
        prefs.edit(commit = true) {
            for (key in keys) {
                if (key == PrefKey.PROFILE_ID) {
                    _profileId.value = null
                }
                remove(key.key)
            }
        }
    }
}