package com.example.db;

import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import java.util.List;

@Dao
public interface AppDao {
    @Query("SELECT * FROM agenda ORDER BY date ASC, time ASC")
    List<DbAgendaItem> getAgendaItemsSync();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAgendaItem(DbAgendaItem item);

    @Delete
    void deleteAgendaItem(DbAgendaItem item);

    @Query("SELECT * FROM `transaction` ORDER BY id DESC")
    List<DbTransaction> getTransactionsSync();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertTransaction(DbTransaction item);

    @Delete
    void deleteTransaction(DbTransaction item);

    @Query("SELECT * FROM goal ORDER BY id ASC")
    List<DbGoal> getGoalsSync();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertGoal(DbGoal item);

    @Delete
    void deleteGoal(DbGoal item);

    @Query("SELECT * FROM profile WHERE id = 1 LIMIT 1")
    DbProfile getProfileSync();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertProfile(DbProfile item);
}
