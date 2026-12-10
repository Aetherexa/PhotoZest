package com.aetherexa.photoflow.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.aetherexa.photoflow.core.Category
import com.aetherexa.photoflow.core.FaceCacheCodec
import com.aetherexa.photoflow.core.FaceCandidate
import com.aetherexa.photoflow.core.FaceRegion
import com.aetherexa.photoflow.core.LibraryPeople
import com.aetherexa.photoflow.core.LibraryPerson
import com.aetherexa.photoflow.core.PersonExclusion
import com.aetherexa.photoflow.core.PersonGroup
import com.aetherexa.photoflow.core.PhotoMetadata
import com.aetherexa.photoflow.core.SmartTag
import org.json.JSONArray
import org.json.JSONObject

internal data class LibrarySnapshot(
    val entries: List<LibraryEntry>,
    val favorites: Set<String>,
    val people: List<LibraryPerson>,
    val peopleDirty: Boolean,
    val nextPersonId: Int
)

/** App-private, disposable analysis data. No original image bytes or raw OCR are stored. */
internal class LibraryStore(context: Context) : SQLiteOpenHelper(context.applicationContext, "photozest_library_v1.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE analysis (id TEXT PRIMARY KEY, version TEXT NOT NULL, payload TEXT, faces BLOB, failed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE favorites (id TEXT PRIMARY KEY, version TEXT NOT NULL)")
        db.execSQL("CREATE TABLE people (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL("CREATE TABLE members (person INTEGER NOT NULL, photo TEXT NOT NULL, version TEXT NOT NULL, l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL, PRIMARY KEY(person,photo))")
        db.execSQL("CREATE TABLE exclusions (person INTEGER, photo TEXT, version TEXT, region TEXT, PRIMARY KEY(person,photo,version,region))")
        db.execSQL("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("Unsupported library schema migration $oldVersion → $newVersion")

    /** Only call after a successful MediaStore enumeration. Inaccessible/changed assets are purged. */
    fun sync(media: List<LibraryMedia>): LibrarySnapshot = transaction { db ->
        val byId = media.associateBy { it.id }
        val versions = media.associate { it.id to it.version }
        val cached = HashMap<String, LibraryEntry>()
        val stale = ArrayList<String>()
        db.rawQuery("SELECT id,version,payload,faces IS NOT NULL,failed FROM analysis", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val item = byId[id]
                if (item == null || item.version != c.getString(1)) {
                    stale.add(id)
                    continue
                }
                val photo = if (c.isNull(2)) null else runCatching { decodePhoto(item, c.getString(2)) }.getOrNull()
                if (!c.isNull(2) && photo == null) {
                    stale.add(id)
                    continue
                }
                cached[id] = LibraryEntry(item, photo, c.getInt(3) != 0, c.getInt(4) != 0)
            }
        }
        for (id in stale) db.delete("analysis", "id=?", arrayOf(id))
        if (stale.isNotEmpty()) put(db, "people_dirty", "1")

        val favorites = mutableSetOf<String>()
        val expiredFavorites = mutableListOf<String>()
        db.rawQuery("SELECT id,version FROM favorites", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                if (versions[id] == c.getString(1)) favorites.add(id) else expiredFavorites.add(id)
            }
        }
        expiredFavorites.forEach { db.delete("favorites", "id=?", arrayOf(it)) }
        val previous = readPeople(db)
        val visible = LibraryPeople.visible(previous, versions)
        if (previous != visible) {
            replacePeople(db, visible)
            put(db, "people_dirty", "1")
        }
        val expiredExclusions = mutableListOf<Pair<String, String>>()
        db.rawQuery("SELECT DISTINCT photo,version FROM exclusions", null).use { c ->
            while (c.moveToNext()) {
                if (versions[c.getString(0)] != c.getString(1))
                    expiredExclusions.add(c.getString(0) to c.getString(1))
            }
        }
        expiredExclusions.forEach { (id, version) ->
            db.delete("exclusions", "photo=? AND version=?", arrayOf(id, version))
        }
        LibrarySnapshot(media.map { cached[it.id] ?: LibraryEntry(it) }, favorites, visible,
            get(db, "people_dirty") == "1", nextId(db))
    }

    fun saveAnalysis(entry: LibraryEntry, faces: List<FaceCandidate>? = null) = transaction { db ->
        ensureRow(db, entry.media)
        val values = ContentValues().apply {
            if (entry.analysis != null) put("payload", encodePhoto(entry.analysis))
            put("failed", if (entry.failed) 1 else 0)
            if (faces != null) put("faces", FaceCacheCodec.encode(faces))
        }
        db.update("analysis", values, "id=? AND version=?", arrayOf(entry.id, entry.media.version))
        if (faces != null) put(db, "people_dirty", "1")
    }

    fun saveFaces(entry: LibraryEntry, faces: List<FaceCandidate>) = transaction { db ->
        ensureRow(db, entry.media)
        db.update("analysis", ContentValues().apply { put("faces", FaceCacheCodec.encode(faces)) },
            "id=? AND version=?", arrayOf(entry.id, entry.media.version))
        put(db, "people_dirty", "1")
    }

    private fun ensureRow(db: SQLiteDatabase, media: LibraryMedia) {
        db.insertWithOnConflict("analysis", null, ContentValues().apply {
            put("id", media.id); put("version", media.version)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** Stream each cached face blob into the grouping worker, not into Compose state. */
    fun visitFaces(versions: Map<String, String>, visit: (String, List<FaceCandidate>) -> Unit) {
        readableDatabase.rawQuery("SELECT id,version,faces FROM analysis WHERE faces IS NOT NULL", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                if (versions[id] == c.getString(1)) {
                    FaceCacheCodec.decode(c.getBlob(2))?.let { visit(id, it) }
                }
            }
        }
    }

    fun saveFavorite(media: LibraryMedia, favorite: Boolean) {
        val db = writableDatabase
        if (!favorite) db.delete("favorites", "id=?", arrayOf(media.id))
        else db.insertWithOnConflict("favorites", null, ContentValues().apply {
            put("id", media.id); put("version", media.version)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun reconcilePeople(detected: List<PersonGroup>, versions: Map<String, String>): List<LibraryPerson> =
        transaction { db ->
            val reconciled = LibraryPeople.reconcile(detected, readPeople(db), versions, nextId(db), readExclusions(db))
            replacePeople(db, reconciled.groups)
            put(db, "next_person_id", reconciled.nextId.toString())
            put(db, "people_dirty", "0")
            reconciled.groups
        }

    fun renamePerson(id: Int, name: String) = transaction { db ->
        db.update("people", ContentValues().apply { put("name", name) }, "id=?", arrayOf(id.toString()))
        readPeople(db)
    }

    fun exclude(personId: Int, media: LibraryMedia): List<LibraryPerson> = transaction { db ->
        val people = readPeople(db)
        val person = people.firstOrNull { it.group.id == personId } ?: return@transaction people
        val region = person.group.photos[media.id]
        if (region == null || person.versions[media.id] != media.version) return@transaction people
        db.insertWithOnConflict("exclusions", null, ContentValues().apply {
            put("person", personId); put("photo", media.id); put("version", media.version)
            put("region", regionJson(region).toString())
        }, SQLiteDatabase.CONFLICT_IGNORE)
        val updated = people.mapNotNull {
            if (it.group.id != personId) it else {
                val photos = it.group.photos - media.id
                if (photos.isEmpty()) null else LibraryPerson(it.group.copy(photos = photos), it.versions - media.id)
            }
        }
        replacePeople(db, updated)
        updated
    }

    fun resetFailures() { writableDatabase.execSQL("UPDATE analysis SET failed=0") }

    fun clearPeople() = transaction { db ->
        db.execSQL("UPDATE analysis SET faces=NULL")
        db.delete("members", null, null)
        db.delete("people", null, null)
        db.delete("exclusions", null, null)
        put(db, "people_dirty", "0")
        // Keep the monotonic ID counter; stale UI selections must not target new identities.
    }

    fun clearAll() = transaction { db ->
        listOf("analysis", "favorites", "members", "people", "exclusions", "settings").forEach { db.delete(it, null, null) }
    }

    private fun readPeople(db: SQLiteDatabase): List<LibraryPerson> {
        val names = linkedMapOf<Int, String>()
        val photos = HashMap<Int, LinkedHashMap<String, FaceRegion>>()
        val versions = HashMap<Int, LinkedHashMap<String, String>>()
        db.rawQuery("SELECT id,name FROM people ORDER BY id", null).use { c ->
            while (c.moveToNext()) names[c.getInt(0)] = c.getString(1)
        }
        db.rawQuery("SELECT person,photo,version,l,t,r,b FROM members ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getInt(0)
                if (id !in names) continue
                val photo = c.getString(1)
                photos.getOrPut(id) { linkedMapOf() }[photo] =
                    FaceRegion(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6))
                versions.getOrPut(id) { linkedMapOf() }[photo] = c.getString(2)
            }
        }
        return names.mapNotNull { (id, name) ->
            photos[id]?.takeIf { it.isNotEmpty() }?.let { members ->
                LibraryPerson(PersonGroup(id, members, name), versions.getValue(id))
            }
        }.sortedWith(compareByDescending<LibraryPerson> { it.group.photos.size }.thenBy { it.group.id })
    }

    private fun replacePeople(db: SQLiteDatabase, people: List<LibraryPerson>) {
        db.delete("members", null, null)
        db.delete("people", null, null)
        val insert = db.compileStatement("INSERT INTO members(person,photo,version,l,t,r,b) VALUES(?,?,?,?,?,?,?)")
        insert.use { statement ->
            for (person in people) {
                db.insertOrThrow("people", null, ContentValues().apply {
                    put("id", person.group.id); put("name", person.group.name)
                })
                person.group.photos.forEach { (id, region) ->
                    val version = person.versions[id] ?: return@forEach
                    statement.clearBindings()
                    statement.bindLong(1, person.group.id.toLong())
                    statement.bindString(2, id); statement.bindString(3, version)
                    statement.bindDouble(4, region.left.toDouble()); statement.bindDouble(5, region.top.toDouble())
                    statement.bindDouble(6, region.right.toDouble()); statement.bindDouble(7, region.bottom.toDouble())
                    statement.executeInsert()
                }
            }
        }
    }

    private fun readExclusions(db: SQLiteDatabase): Set<PersonExclusion> = buildSet {
        db.rawQuery("SELECT person,photo,version,region FROM exclusions", null).use { c ->
            while (c.moveToNext()) runCatching {
                add(PersonExclusion(c.getInt(0), c.getString(1), c.getString(2), readRegion(JSONArray(c.getString(3)))))
            }
        }
    }

    private fun nextId(db: SQLiteDatabase) = get(db, "next_person_id")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    private fun get(db: SQLiteDatabase, key: String): String? =
        db.rawQuery("SELECT value FROM settings WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    private fun put(db: SQLiteDatabase, key: String, value: String) {
        db.insertWithOnConflict("settings", null, ContentValues().apply {
            put("key", key); put("value", value)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    private fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            block(db).also { db.setTransactionSuccessful() }
        } finally { db.endTransaction() }
    }

    private fun regionJson(r: FaceRegion) = JSONArray(listOf(r.left, r.top, r.right, r.bottom))
    private fun readRegion(a: JSONArray) = FaceRegion(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(),
        a.getDouble(2).toFloat(), a.getDouble(3).toFloat())

    private fun encodePhoto(p: PhotoItem): String = JSONObject().apply {
        put("width", p.width); put("height", p.height); put("hash", p.hash)
        put("category", p.category.name); put("confidence", p.confidence.toDouble())
        put("reason", p.reason); put("labels", p.labels)
        put("tags", JSONArray(p.tags.map { it.name })); put("visual", JSONArray(p.visualTags.toList()))
        put("manual", JSONArray(p.manualTags.toList())); put("city", p.manualCity)
        put("metadata", JSONObject().apply {
            val m = p.metadata
            put("captured", m.capturedAt); put("timeSource", m.timeSource)
            put("latitude", m.latitude); put("longitude", m.longitude); put("city", m.approximateCity)
            put("make", m.cameraMake); put("model", m.cameraModel); put("iso", m.iso)
            put("aperture", m.aperture); put("exposure", m.exposureSeconds); put("focal", m.focalLength)
        })
    }.toString()

    private fun decodePhoto(media: LibraryMedia, text: String): PhotoItem {
        val json = JSONObject(text)
        val m = json.getJSONObject("metadata")
        fun JSONObject.optional(key: String) = if (isNull(key)) null else optString(key)
        fun JSONObject.doubleOrNull(key: String) = if (isNull(key)) null else optDouble(key).takeIf { it.isFinite() }
        fun stringSet(key: String) = json.getJSONArray(key).let { a -> (0 until a.length()).map(a::getString).toSet() }
        return PhotoItem(media.source, json.getInt("width"), json.getInt("height"), json.getLong("hash"),
            Category.valueOf(json.getString("category")), json.getDouble("confidence").toFloat(),
            json.getString("reason"), stringSet("tags").map(SmartTag::valueOf).toSet(), json.getString("labels"),
            metadata = PhotoMetadata(m.optional("captured"), m.optional("timeSource"),
                m.doubleOrNull("latitude"), m.doubleOrNull("longitude"), m.optional("city"),
                m.optional("make"), m.optional("model"), if (m.isNull("iso")) null else m.optInt("iso"),
                m.optional("aperture"), m.optional("exposure"), m.optional("focal")),
            visualTags = stringSet("visual"), manualTags = stringSet("manual"), manualCity = json.optional("city"))
    }
}
