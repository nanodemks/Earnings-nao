package az.pdr.earning

import android.content.Context
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.sqlite.driver.AndroidSQLiteDriver
import java.io.File

@Entity(tableName = "records")
data class RecordRow(
    val batch: Long, val oldId: Long, val type: String, val date: String,
    val startTime: String, val endTime: String, val brk: Double, val mins: Double,
    val rate: Int, val cents: Long, val remote: Boolean, val note: String, val deletedAt: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "payments")
data class PaymentRow(
    val id: Long, val paidAt: String, val due: Long, val received: Long,
    val carryIn: Long, val remain: Long, val adj: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "pays")
data class PayRow(
    val batch: Long, val oldId: Long, val date: String, val cents: Long, val note: String,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "jobs")
data class JobRow(
    val batch: Long, val oldId: Long, val date: String, val t: Long, val dev: String, val pr: String,
    val cents: Long, val remote: Boolean, val rid: Long, val wage: Long, val deletedAt: Long, val ab: Long,
    @PrimaryKey(autoGenerate = true) val n: Long = 0
)

@Entity(tableName = "meta")
data class MetaRow(val header: String, @PrimaryKey val n: Int = 0)

data class Snapshot(
    val header: String,
    val currency: String,
    val carry: Long,
    val records: List<RecordRow>,
    val payments: List<PaymentRow>,
    val pays: List<PayRow>,
    val jobs: List<JobRow>,
    val oddRates: Int
)

@Dao
abstract class StoreDao {
    @Query("SELECT * FROM records ORDER BY n") abstract suspend fun records(): List<RecordRow>
    @Query("SELECT * FROM payments ORDER BY n") abstract suspend fun payments(): List<PaymentRow>
    @Query("SELECT * FROM pays ORDER BY n") abstract suspend fun pays(): List<PayRow>
    @Query("SELECT * FROM jobs ORDER BY n") abstract suspend fun jobs(): List<JobRow>
    @Query("SELECT header FROM meta WHERE n = 0") abstract suspend fun header(): String?

    @Query("DELETE FROM records") abstract suspend fun clearRecords()
    @Query("DELETE FROM payments") abstract suspend fun clearPayments()
    @Query("DELETE FROM pays") abstract suspend fun clearPays()
    @Query("DELETE FROM jobs") abstract suspend fun clearJobs()
    @Query("DELETE FROM meta") abstract suspend fun clearMeta()

    @Insert abstract suspend fun addRecords(rows: List<RecordRow>)
    @Insert abstract suspend fun addPayments(rows: List<PaymentRow>)
    @Insert abstract suspend fun addPays(rows: List<PayRow>)
    @Insert abstract suspend fun addJobs(rows: List<JobRow>)
    @Insert abstract suspend fun addMeta(row: MetaRow)

    @Insert abstract suspend fun addRecord(row: RecordRow): Long
    @Update abstract suspend fun updateRecord(row: RecordRow)
    @Query("DELETE FROM records WHERE n = :n") abstract suspend fun removeRecord(n: Long)

    @Transaction
    open suspend fun replace(s: Snapshot) {
        clearRecords()
        clearPayments()
        clearPays()
        clearJobs()
        clearMeta()
        addRecords(s.records)
        addPayments(s.payments)
        addPays(s.pays)
        addJobs(s.jobs)
        addMeta(MetaRow(s.header))
    }
}

@Database(
    entities = [RecordRow::class, PaymentRow::class, PayRow::class, JobRow::class, MetaRow::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): StoreDao
}

object Store {
    private var database: AppDatabase? = null

    @Synchronized
    private fun dao(c: Context): StoreDao {
        val db = database ?: Room.databaseBuilder<AppDatabase>(c.applicationContext, "earning.db")
            .setDriver(AndroidSQLiteDriver())
            .build()
            .also { database = it }
        return db.dao()
    }

    suspend fun save(c: Context, snapshot: Snapshot, original: String) {
        dao(c).replace(snapshot)
        File(c.filesDir, "import-original.json").writeText(original)
    }

    suspend fun put(c: Context, row: RecordRow): Long {
        val dao = dao(c)
        if (row.n != 0L) {
            dao.updateRecord(row)
            return row.n
        }
        if (dao.header() == null) dao.addMeta(MetaRow("{}"))
        return dao.addRecord(row)
    }

    suspend fun remove(c: Context, n: Long) = dao(c).removeRecord(n)

    suspend fun load(c: Context): Snapshot? {
        val dao = dao(c)
        val header = dao.header() ?: return null
        val (currency, carry) = Backup.headerValues(header)
        return Snapshot(header, currency, carry, dao.records(), dao.payments(), dao.pays(), dao.jobs(), 0)
    }
}
