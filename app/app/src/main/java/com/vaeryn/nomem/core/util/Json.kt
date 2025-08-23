package com.vaeryn.nomem.core.util

import com.vaeryn.nomem.data.SynchronizationException
import kotlinx.serialization.json.Json

object Json {
    inline fun <reified E> decodeJson(s: String) : E {
        if (s == "") {
            throw SynchronizationException("Empty response body")
        }

        val json = Json {
            ignoreUnknownKeys = true // permissive decoding.
        }

        try {
            return json.decodeFromString<E>(s)
        } catch (e: Exception) {
            throw SynchronizationException("Failed to decode JSON", e)
        }
    }
}