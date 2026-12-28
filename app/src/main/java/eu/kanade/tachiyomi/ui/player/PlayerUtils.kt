/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.logcat
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

internal fun Uri.openContentFd(context: Context): String? {
    // The fdclose protocol transfers ownership to MPV, including for pipes from content providers.
    return context.contentResolver.openFileDescriptor(this, "r")?.detachFd()?.let { "fdclose://$it" }
}

internal fun Uri.resolveUri(context: Context): String? {
    val filepath = when (scheme) {
        "file" -> path
        "content" -> openContentFd(context)
        "data" -> "data://$schemeSpecificPart"
        in Utils.PROTOCOLS -> toString()
        else -> null
    }

    if (filepath == null) logcat(LogPriority.ERROR) { "unknown scheme: $scheme" }
    return filepath
}

internal fun Uri.getFileName(context: Context): String? {
    return context.contentResolver.query(this, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
    }
}

internal inline fun <reified T> MPVNode?.decodeList(json: Json): List<T> {
    if (this == null) return emptyList()
    return try {
        json.decodeFromString<List<T>>(toJson())
    } catch (_: SerializationException) {
        // MPV can publish a null node while unloading a file.
        emptyList()
    }
}

fun <T> Flow<T>.collectAsState(scope: CoroutineScope, initialValue: T? = null) =
    object : ReadOnlyProperty<Any?, T?> {
        private var value: T? = initialValue
        init {
            scope.launch { collect { value = it } }
        }
        override fun getValue(thisRef: Any?, property: KProperty<*>) = value
    }

internal fun String.resolveForMpv(context: Context): String = when {
    startsWith("file:") || startsWith("content:") || startsWith("data:") ->
        checkNotNull(Uri.parse(this).resolveUri(context)) { "Cannot open video" }
    else -> this
}

internal fun eu.kanade.tachiyomi.animesource.model.Video.isLocalFile(): Boolean =
    videoUrl.startsWith("file:") || videoUrl.startsWith("content:") || videoUrl.startsWith("/")

private val optionName = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
private val plainValue = Regex("^[a-zA-Z0-9_.:/+-]*$")

/** MPV's key-value list uses UTF-8 byte counts to escape commas, quotes and spaces. */
internal fun formatMpvOptions(options: List<Pair<String, String>>): String =
    options.filter { (name, _) -> optionName.matches(name) }.joinToString(",") { (name, value) ->
        if (plainValue.matches(value)) "$name=$value" else "$name=%${value.encodeToByteArray().size}%$value"
    }

internal fun <T> tachiyomi.core.common.preference.Preference<T>.deleteAndGet(): T {
    delete()
    return get()
}
