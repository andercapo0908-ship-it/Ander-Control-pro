package com.example.db;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "transaction")
public class DbTransaction {
    @PrimaryKey(autoGenerate = true)
    public int id = 0;
    public String title = "";
    public double amount = 0.0;
    public String category = "";
    public String date = "";
    public boolean isIncome = false;
}
