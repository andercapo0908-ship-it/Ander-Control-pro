package com.example.db;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "agenda")
public class DbAgendaItem {
    @PrimaryKey(autoGenerate = true)
    public int id = 0;
    public String title = "";
    public String description = "";
    public String time = "";
    public String date = "";
    public String category = "";
    public boolean isHighPriority = false;
}
