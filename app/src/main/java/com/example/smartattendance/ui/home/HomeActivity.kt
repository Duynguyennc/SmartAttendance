package com.example.smartattendance.ui.home

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.smartattendance.R
import com.example.smartattendance.ui.auth.LoginActivity
import com.example.smartattendance.ui.scanner.ScannerActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import java.text.SimpleDateFormat
import java.util.Locale

class HomeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

        val tvWelcome = findViewById<TextView>(R.id.tvWelcome)
        val btnStartScanner = findViewById<Button>(R.id.btnStartScanner)
        val btnLogout = findViewById<Button>(R.id.btnLogout)

        val currentUser = FirebaseAuth.getInstance().currentUser

        // Hiển thị lời chào và tải dữ liệu chấm công
        if (currentUser != null) {
            tvWelcome.text = "Xin chào, ${currentUser.email}!"
        }

        // Nút mở Camera quét mặt
        btnStartScanner.setOnClickListener {
            val intent = Intent(this, ScannerActivity::class.java)
            startActivity(intent)
        }

        // Nút Đăng xuất
        btnLogout.setOnClickListener {
            // Xóa phiên đăng nhập Firebase
            FirebaseAuth.getInstance().signOut()

            // Xóa cờ Auto-Login ở local một cách an toàn (bất đồng bộ)
            val sharedPref = getSharedPreferences("AppPrefs", MODE_PRIVATE)
            sharedPref.edit().putBoolean("isLoggedIn", false).apply()

            // Đá về màn hình Login và xóa sạch lịch sử màn hình
            val intent = Intent(this, LoginActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        // Mỗi khi màn hình này hiện lên, bắt buộc phải tải lại dữ liệu!
        fetchLatestAttendance()
    }

    private fun fetchLatestAttendance() {
        val tvAttendanceStatus = findViewById<TextView>(R.id.tvAttendanceStatus)
        val currentUser = FirebaseAuth.getInstance().currentUser

        if (currentUser != null) {
            val db = FirebaseFirestore.getInstance()
            db.collection("attendance_logs")
                .whereEqualTo("employeeId", currentUser.uid)
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(1)
                .get()
                .addOnSuccessListener { documents ->
                    if (!documents.isEmpty) {
                        val doc = documents.documents[0]
                        val timestamp = doc.getTimestamp("timestamp")
                        val status = doc.getString("status")

                        if (timestamp != null) {
                            val date = timestamp.toDate()
                            val formatter = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
                            tvAttendanceStatus.text = "Lượt chấm công gần nhất:\n${formatter.format(date)}\nTrạng thái: $status"
                        }
                    } else {
                        tvAttendanceStatus.text = "Bạn chưa có lượt chấm công nào."
                    }
                }
                .addOnFailureListener {
                    tvAttendanceStatus.text = "Không thể kết nối đến máy chủ."
                }
        }
    }
}