package dev.quill.journal.data.local

import androidx.room.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import org.json.JSONArray

@Entity(tableName = "entry", indices = [Index("day", "minute", "id")])
data class Entry(
    @PrimaryKey val id: String,
    val day: String,
    val minute: String,
    val zone: String?,
    val title: String,
    val body: String,
    val revision: Long,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
)

@Entity(
    tableName = "entry_mood",
    primaryKeys = ["entryId", "position"],
    foreignKeys = [ForeignKey(
        entity = Entry::class, parentColumns = ["id"], childColumns = ["entryId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class Mood(val entryId: String, val position: Int, val symbol: String)

@Entity(
    tableName = "draft",
    indices = [Index("entryId", unique = true)],
    foreignKeys = [ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["entryId"])],
)
data class Draft(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val entryId: String? = null,
    val baseRevision: Long? = null,
    val day: String = LocalDate.now().toString(),
    val minute: String = LocalTime.now().truncatedTo(ChronoUnit.MINUTES).toString(),
    val zone: String? = ZoneId.systemDefault().id,
    val title: String = "",
    val body: String = "",
    val moods: List<String> = emptyList(),
    val updatedAt: Long = 0,
) {
    val hasContent get() = title.isNotBlank() || body.isNotBlank() || moods.isNotEmpty()
}

class MoodListConverter {
    @TypeConverter fun encode(moods: List<String>): String = JSONArray(moods).toString()

    @TypeConverter
    fun decode(encoded: String): List<String> {
        val array = JSONArray(encoded)
        return List(array.length()) { array.getString(it) }
    }
}

data class SavedEntry(val content: Draft, val favorite: Boolean)

data class Summary(
    val id: String,
    val day: String,
    val minute: String,
    val title: String,
    val excerpt: String,
    @Relation(parentColumn = "id", entityColumn = "entryId") val moodRows: List<Mood>,
    val favorite: Boolean = false,
) {
    val moods get() = moodRows.sortedBy { it.position }.map { it.symbol }
}

data class DraftSummary(
    val id: String,
    val entryId: String?,
    val day: String,
    val minute: String,
    val title: String,
    val excerpt: String,
)

@Entity(
    tableName = "daily_origin",
    foreignKeys = [ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["id"])],
)
data class DailyOrigin(
    @PrimaryKey val id: String,
    val fileDigest: String,
    val ordinal: Int,
    val original: String,
)

@Database(
    entities = [Entry::class, Mood::class, Draft::class, DailyOrigin::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
    exportSchema = true,
)
@TypeConverters(MoodListConverter::class)
abstract class JournalDatabase : RoomDatabase() {
    abstract fun journal(): JournalDao
}
