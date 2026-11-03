package com.jjp.karaoke

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale

internal class UsbLibraryScanner(private val context: Context) {
    fun scan(rootUri: Uri, existingSongs: Map<String, SongRecord>): List<SongRecordInput> {
        val root = DocumentFile.fromTreeUri(context, rootUri)
            ?: throw IOException("The selected folder is unavailable.")
        if (!root.isDirectory) throw IOException("The selected location is not a folder.")

        val pendingDirectories = ArrayDeque<DocumentFile>()
        val visitedDirectories = mutableSetOf<String>()
        val songs = mutableListOf<SongRecordInput>()
        pendingDirectories.addLast(root)

        while (pendingDirectories.isNotEmpty()) {
            val directory = pendingDirectories.removeLast()
            if (!visitedDirectories.add(directory.uri.toString())) continue

            val children = try {
                directory.listFiles()
            } catch (exception: RuntimeException) {
                throw IOException("Could not read a folder on the USB drive.", exception)
            }

            for (file in children) {
                val fileName = try {
                    file.name ?: continue
                } catch (exception: RuntimeException) {
                    throw IOException("Could not read a file name on the USB drive.", exception)
                }
                val isDirectory = try {
                    file.isDirectory
                } catch (exception: RuntimeException) {
                    throw IOException("Could not inspect a folder on the USB drive.", exception)
                }

                if (isDirectory) {
                    pendingDirectories.addLast(file)
                    continue
                }

                val extension = fileName.substringAfterLast('.', "")
                    .lowercase(Locale.ROOT)
                if (extension !in SUPPORTED_EXTENSIONS) continue

                val fileUri = file.uri.toString()
                val fileSize: Long
                val modifiedTime: Long
                try {
                    if (!file.isFile) continue
                    fileSize = file.length().coerceAtLeast(0L)
                    modifiedTime = file.lastModified().coerceAtLeast(0L)
                } catch (exception: RuntimeException) {
                    throw IOException("Could not inspect a media file on the USB drive.", exception)
                }

                val fileType = extension.uppercase(Locale.ROOT)
                val previous = existingSongs[fileUri]
                val metadata = if (
                    previous != null &&
                    previous.fileSize == fileSize &&
                    previous.modifiedTime == modifiedTime &&
                    previous.sourceName == fileName &&
                    previous.fileType == fileType
                ) {
                    TrackMetadata(previous.title, previous.artist)
                } else {
                    readTrackMetadata(file.uri, fileName, extension)
                }

                songs.add(
                    SongRecordInput(
                        title = metadata.title,
                        artist = metadata.artist,
                        uri = fileUri,
                        fileType = fileType,
                        fileSize = fileSize,
                        modifiedTime = modifiedTime,
                        sourceName = fileName
                    )
                )
            }
        }

        return songs
    }

    private fun readTrackMetadata(uri: Uri, fileName: String, extension: String): TrackMetadata {
        val fromName = parseFileName(fileName)
        if (extension != "mp3" && extension != "mp4") return fromName

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            TrackMetadata(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                    ?.trim()?.takeIf(String::isNotEmpty) ?: fromName.title,
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()?.takeIf(String::isNotEmpty) ?: fromName.artist
            )
        } catch (_: Exception) {
            fromName
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun parseFileName(fileName: String): TrackMetadata {
        val titleWithoutExtension = fileName.substringBeforeLast('.', fileName).trim()
        val separator = ARTIST_TITLE_SEPARATOR.find(titleWithoutExtension)
        if (separator == null) return TrackMetadata(titleWithoutExtension, "")

        val artist = titleWithoutExtension.substring(0, separator.range.first).trim()
        val title = titleWithoutExtension.substring(separator.range.last + 1).trim()
        return if (artist.isNotEmpty() && title.isNotEmpty()) {
            TrackMetadata(title, artist)
        } else {
            TrackMetadata(titleWithoutExtension, "")
        }
    }

    private data class TrackMetadata(val title: String, val artist: String)

    private companion object {
        val SUPPORTED_EXTENSIONS = setOf("mp4", "mp3", "mid", "midi", "kar")
        val ARTIST_TITLE_SEPARATOR = Regex("\\s+[-–—]\\s+")
    }
}
