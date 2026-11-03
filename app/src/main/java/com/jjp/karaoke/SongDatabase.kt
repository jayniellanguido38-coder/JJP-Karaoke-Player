package com.jjp.karaoke

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class SongRecord(
    val songNumber: Int,
    val title: String,
    val artist: String,
    val uri: String,
    val fileType: String,
    val fileSize: Long,
    val modifiedTime: Long,
    val available: Boolean,
    val sourceName: String = ""
)

data class SongRecordInput(
    val title: String,
    val artist: String = "",
    val uri: String,
    val fileType: String,
    val fileSize: Long,
    val modifiedTime: Long,
    val sourceName: String = ""
)

class SongDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        private const val DATABASE_NAME = "jjp_karaoke.db"
        private const val DATABASE_VERSION = 2

        private const val TABLE_SONGS = "songs"
        private const val START_SONG_NUMBER = 10000
        private const val MAX_SONG_NUMBER = 99999
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_SONGS (
                song_number INTEGER PRIMARY KEY,
                title TEXT NOT NULL,
                artist TEXT NOT NULL DEFAULT '',
                file_uri TEXT NOT NULL UNIQUE,
                file_type TEXT NOT NULL,
                file_size INTEGER NOT NULL DEFAULT 0,
                modified_time INTEGER NOT NULL DEFAULT 0,
                tree_uri TEXT NOT NULL,
                last_seen_scan INTEGER NOT NULL,
                available INTEGER NOT NULL DEFAULT 1,
                source_name TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX idx_song_title ON $TABLE_SONGS(title)")
        db.execSQL("CREATE INDEX idx_song_artist ON $TABLE_SONGS(artist)")
        db.execSQL("CREATE INDEX idx_song_available ON $TABLE_SONGS(available)")
    }

    override fun onUpgrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int
    ) {
        if (oldVersion < 2) {
            db.execSQL(
                "ALTER TABLE $TABLE_SONGS " +
                    "ADD COLUMN source_name TEXT NOT NULL DEFAULT ''"
            )
        }
    }

    /**
     * Saves scanned songs while preserving existing song numbers.
     * New songs receive the next available five-digit number.
     */
    fun saveScannedSongs(
        songs: List<SongRecordInput>,
        treeUri: String,
        scanId: Long
    ): Int {
        val db = writableDatabase
        var savedCount = 0

        db.beginTransaction()
        try {
            for (song in songs) {
                val existingNumber = findSongNumber(db, song.uri)

                if (existingNumber != null) {
                    val values = ContentValues().apply {
                        put("title", song.title)
                        put("artist", song.artist)
                        put("file_type", song.fileType)
                        put("file_size", song.fileSize)
                        put("modified_time", song.modifiedTime)
                        put("tree_uri", treeUri)
                        put("last_seen_scan", scanId)
                        put("available", 1)
                        put("source_name", song.sourceName)
                    }

                    db.update(
                        TABLE_SONGS,
                        values,
                        "song_number = ?",
                        arrayOf(existingNumber.toString())
                    )
                } else {
                    val nextNumber = getNextSongNumber(db)

                    val values = ContentValues().apply {
                        put("song_number", nextNumber)
                        put("title", song.title)
                        put("artist", song.artist)
                        put("file_uri", song.uri)
                        put("file_type", song.fileType)
                        put("file_size", song.fileSize)
                        put("modified_time", song.modifiedTime)
                        put("tree_uri", treeUri)
                        put("last_seen_scan", scanId)
                        put("available", 1)
                        put("source_name", song.sourceName)
                    }

                    db.insertOrThrow(TABLE_SONGS, null, values)
                }

                savedCount++
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        return savedCount
    }

    private fun findSongNumber(
        db: SQLiteDatabase,
        uri: String
    ): Int? {
        db.rawQuery(
            "SELECT song_number FROM $TABLE_SONGS WHERE file_uri = ?",
            arrayOf(uri)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else null
        }
    }

    private fun getNextSongNumber(db: SQLiteDatabase): Int {
        db.rawQuery(
            "SELECT MAX(song_number) FROM $TABLE_SONGS",
            null
        ).use { cursor ->
            val maxNumber = if (cursor.moveToFirst() && !cursor.isNull(0)) {
                cursor.getInt(0)
            } else {
                START_SONG_NUMBER - 1
            }

            val nextNumber = maxOf(START_SONG_NUMBER, maxNumber + 1)

            check(nextNumber <= MAX_SONG_NUMBER) {
                "Five-digit song number limit reached."
            }

            return nextNumber
        }
    }

    /**
     * Marks files not found in the latest scan as unavailable.
     * Their song numbers are retained for future reconnection.
     */
    fun finishScan(treeUri: String, scanId: Long) {
        val db = writableDatabase

        val values = ContentValues().apply {
            put("available", 0)
        }

        db.update(
            TABLE_SONGS,
            values,
            "tree_uri = ? AND last_seen_scan != ?",
            arrayOf(treeUri, scanId.toString())
        )
    }

    fun getAllSongs(): List<SongRecord> {
        val songs = mutableListOf<SongRecord>()

        readableDatabase.rawQuery(
            """
            SELECT song_number, title, artist, file_uri,
                   file_type, file_size, modified_time, available,
                   source_name
            FROM $TABLE_SONGS
            WHERE available = 1
            ORDER BY song_number ASC
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(
                    SongRecord(
                        songNumber = cursor.getInt(0),
                        title = cursor.getString(1),
                        artist = cursor.getString(2),
                        uri = cursor.getString(3),
                        fileType = cursor.getString(4),
                        fileSize = cursor.getLong(5),
                        modifiedTime = cursor.getLong(6),
                        available = cursor.getInt(7) == 1,
                        sourceName = cursor.getString(8)
                    )
                )
            }
        }

        return songs
    }

    /**
     * Searches by song number, title, or artist.
     */
    fun searchSongs(query: String): List<SongRecord> {
        val songs = mutableListOf<SongRecord>()
        val searchText = query.trim()

        if (searchText.isEmpty()) return getAllSongs()

        readableDatabase.rawQuery(
            """
            SELECT song_number, title, artist, file_uri,
                   file_type, file_size, modified_time, available,
                   source_name
            FROM $TABLE_SONGS
            WHERE available = 1
              AND (
                CAST(song_number AS TEXT) LIKE ?
                OR title LIKE ? COLLATE NOCASE
                OR artist LIKE ? COLLATE NOCASE
              )
            ORDER BY song_number ASC
            """.trimIndent(),
            arrayOf(
                "$searchText%",
                "%$searchText%",
                "%$searchText%"
            )
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(
                    SongRecord(
                        songNumber = cursor.getInt(0),
                        title = cursor.getString(1),
                        artist = cursor.getString(2),
                        uri = cursor.getString(3),
                        fileType = cursor.getString(4),
                        fileSize = cursor.getLong(5),
                        modifiedTime = cursor.getLong(6),
                        available = cursor.getInt(7) == 1,
                        sourceName = cursor.getString(8)
                    )
                )
            }
        }

        return songs
    }

    /** Returns one available song by its permanent five-digit number. */
    fun getSongByNumber(songNumber: Int): SongRecord? {
        readableDatabase.rawQuery(
            """
            SELECT song_number, title, artist, file_uri,
                   file_type, file_size, modified_time, available,
                   source_name
            FROM $TABLE_SONGS
            WHERE song_number = ? AND available = 1
            LIMIT 1
            """.trimIndent(),
            arrayOf(songNumber.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null

            return SongRecord(
                songNumber = cursor.getInt(0),
                title = cursor.getString(1),
                artist = cursor.getString(2),
                uri = cursor.getString(3),
                fileType = cursor.getString(4),
                fileSize = cursor.getLong(5),
                modifiedTime = cursor.getLong(6),
                available = cursor.getInt(7) == 1,
                sourceName = cursor.getString(8)
            )
        }
    }

    fun getSongCount(): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_SONGS WHERE available = 1",
            null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }
}
