package com.example.smartattendance.ui.home

import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.smartattendance.R

class HomeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        val tvWelcome = findViewById<TextView>(R.id.tvWelcome)
        val btnStartAttendance = findViewById<Button>(R.id.btnStartAttendance)
        val btnHistory = findViewById<Button>(R.id.btnHistory)

        // Tạm thời hiển thị thông tin giả lập, Chặng 4 sẽ cấu hình lấy Real-time từ Firestore
        tvWelcome.text = "Xin chào, Nhân viên / Sinh viên!"

        btnStartAttendance.setOnClickListener {
            // Luồng chuyển sang ScannerActivity
            val intent = android.content.Intent(
                this,
                com.example.smartattendance.ui.scanner.ScannerActivity::class.java
            )
            startActivity(intent)
        }

        btnHistory.setOnClickListener {
            Toast.makeText(this, "Hiển thị lịch sử điểm danh...", Toast.LENGTH_SHORT).show()
        }
    }
}