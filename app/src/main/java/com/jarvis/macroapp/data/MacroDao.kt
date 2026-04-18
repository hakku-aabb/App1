package com.jarvis.macroapp.data

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface MacroDao {

    @Query("SELECT * FROM macros ORDER BY createdAt DESC")
    fun getAllMacros(): LiveData<List<Macro>>

    @Query("SELECT * FROM macros WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun getMacroByName(name: String): Macro?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMacro(macro: Macro): Long

    @Delete
    suspend fun deleteMacro(macro: Macro)
}
