package com.toonmaker.studio.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Primary source video (content:// or file://). */
    val sourceUri: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    /** Current Edit Plan JSON (single source of truth). */
    val planJson: String,
    /** Extra media used by the plan: JSON map of media id -> uri. */
    val mediaJson: String = "{}",
    /** Cached Analysis Index JSON, null until analysis ran. */
    val analysisJson: String? = null,
    val lastExportUri: String? = null,
    val favorite: Boolean = false,
)

@Entity(tableName = "favorites")
data class FavoriteAsset(@PrimaryKey val assetId: String, val addedAt: Long)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: String): ProjectEntity?

    @Query("SELECT * FROM projects")
    suspend fun all(): List<ProjectEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(p: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM favorites")
    fun observeFavorites(): Flow<List<FavoriteAsset>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavorite(f: FavoriteAsset)

    @Query("DELETE FROM favorites WHERE assetId = :id")
    suspend fun removeFavorite(id: String)
}

@Database(entities = [ProjectEntity::class, FavoriteAsset::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "toonmaker.db").build()
    }
}
