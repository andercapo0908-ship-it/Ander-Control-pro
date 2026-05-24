package com.example.db;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "profile")
public class DbProfile {
    @PrimaryKey
    public int id = 1;
    public String name = "";
    public String role = "";
    public String email = "";
    public String phone = "";
}
