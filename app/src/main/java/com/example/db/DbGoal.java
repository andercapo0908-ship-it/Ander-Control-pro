package com.example.db;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "goal")
public class DbGoal {
    @PrimaryKey(autoGenerate = true)
    public int id = 0;
    public String title = "";
    public String description = "";
    public String target = "";
    public int progressPercent = 0;
}
