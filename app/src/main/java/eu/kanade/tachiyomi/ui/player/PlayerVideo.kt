package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.torrentServer.service.TorrentServerService
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.torrentutils.TorrentUtils
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.ank.ANKMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.net.Proxy

private const val TORRENT_SERVER = "http://127.0.0.1:8090"

/** Most files need no server. Do not start the torrent service for ordinary local or network media. */
internal suspend fun Video.playbackUrl(context: Context): String {
    val magnet = videoUrl.startsWith("magnet:")
    val stream = videoUrl.startsWith("$TORRENT_SERVER/stream/")
    val torrent = videoUrl.substringBefore('?').endsWith(".torrent", ignoreCase = true)
    if (!magnet && !stream && !torrent) return videoUrl
    check(TorrentServerService.start(context) && TorrentServerService.setTrackersAndWait(10)) {
        context.stringResource(ANKMR.strings.torrentserver_not_responding)
    }
    if (stream) return videoUrl
    return withIOContext {
        val index = videoUrl.substringAfter("&index=", "").substringBefore('&').toIntOrNull()?.coerceAtLeast(0) ?: 0
        val (hash, name) = if (isLocalFile()) {
            val uri = if (videoUrl.startsWith("/")) Uri.fromFile(File(videoUrl)) else videoUrl.toUri()
            uploadTorrent(context, uri, videoTitle) to videoTitle
        } else {
            val info = TorrentUtils.getTorrentInfo(videoUrl, videoTitle)
            val file = info.files.firstOrNull { it.indexFile == index }
            info.hash to (file?.path?.substringAfterLast('/') ?: info.title)
        }
        "$TORRENT_SERVER/stream/${Uri.encode(name)}?link=${Uri.encode(hash)}&index=$index&play"
    }
}

private fun uploadTorrent(context: Context, uri: Uri, title: String): String {
    val file = object : RequestBody() {
        override fun contentType() = "application/x-bittorrent".toMediaType()

        override fun writeTo(sink: BufferedSink) {
            checkNotNull(context.contentResolver.openInputStream(uri)).source().use { sink.writeAll(it) }
        }
    }
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("title", title)
        .addFormDataPart("save", "false")
        .addFormDataPart("file1", "episode.torrent", file)
        .build()
    val request = Request.Builder().url("$TORRENT_SERVER/torrent/upload").post(body).build()
    val client = Injekt.get<NetworkHelper>().client.newBuilder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .build()
    return client.newCall(request).execute().use {
        check(it.isSuccessful) { "TorrServer returned HTTP ${it.code}" }
        Json.parseToJsonElement(it.body.string()).jsonObject.getValue("hash").jsonPrimitive.content
    }
}
