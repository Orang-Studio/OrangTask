package lt.oranges.orangtask.core.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class Converters {
    @TypeConverter
    fun listToJson(value: List<String>): String =
        Json.encodeToString(ListSerializer(String.serializer()), value)

    @TypeConverter
    fun jsonToList(value: String): List<String> =
        runCatching { Json.decodeFromString(ListSerializer(String.serializer()), value) }
            .getOrDefault(emptyList())
}

// keeps queued offline edits across the update
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tasks ADD COLUMN remindAt TEXT")
        db.execSQL("ALTER TABLE tasks ADD COLUMN remindAtMillis INTEGER")
        db.execSQL("ALTER TABLE lists ADD COLUMN isInbox INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tasks ADD COLUMN color TEXT")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE lists ADD COLUMN doneCount INTEGER NOT NULL DEFAULT 0")
    }
}

@Database(
    entities = [
        TaskEntity::class,
        ListEntity::class,
        TagEntity::class,
        ScratchpadEntity::class,
        PendingOpEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class OrangDb : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun listDao(): ListDao
    abstract fun tagDao(): TagDao
    abstract fun scratchpadDao(): ScratchpadDao
    abstract fun pendingOpDao(): PendingOpDao
}
