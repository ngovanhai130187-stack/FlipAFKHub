package vn.chrelay.dexbpersonal2.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SessionLogEntity::class,
        DisplayProfileEntity::class,
        AutomationRuleEntity::class,
        DiagnosticEventEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class DexbDatabase : RoomDatabase() {
    abstract fun sessionLogDao(): SessionLogDao
    abstract fun displayProfileDao(): DisplayProfileDao
    abstract fun automationRuleDao(): AutomationRuleDao
    abstract fun diagnosticEventDao(): DiagnosticEventDao

    companion object {
        private const val DB_NAME = "dexb_personal_2.db"

        @Volatile
        private var instance: DexbDatabase? = null

        fun getInstance(context: Context): DexbDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    DexbDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
        }
    }
}
