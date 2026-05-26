package com.example.smartattendance.ui.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.example.smartattendance.R
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import android.location.Location

class ScannerActivity : AppCompatActivity() {
    private val TFLITE_INPUT_SIZE = 112
    private lateinit var viewFinder: PreviewView
    private lateinit var faceBoxOverlay: FaceBoxOverlay
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var faceNetHelper: FaceNetHelper
    private var currentFaceEmbedding: FloatArray? = null // Lưu khuôn mặt đang đứng trước Camera
    private lateinit var firestore: FirebaseFirestore
    private var savedFaceEmbedding: FloatArray? = null // Chứa dải số lấy từ Cloud về
    private var isVerified = false // Cờ chống spam điểm danh nhiều lần
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var isLocationValid = false

    private val COMPANY_LAT = 10.8424841
    private val COMPANY_LNG = 106.7996236
    private val MAX_ALLOWED_DISTANCE = 50.0f // Bán kính cho phép (mét)

    // Cấu hình ML Kit (ưu tiên tốc độ để chạy thời gian thực)
    private val faceDetectorOptions = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
        .setMinFaceSize(0.2f) // Chỉ nhận diện mặt chiếm tối thiểu 20% khung hình
        .build()

    private val faceDetector = FaceDetection.getClient(faceDetectorOptions)

    // Danh sách các quyền cần xin
    private val requiredPermissions = arrayOf(
        Manifest.permission.CAMERA,
        Manifest.permission.ACCESS_FINE_LOCATION
    )

    // Khởi tạo công cụ xin quyền hiện đại của Android
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val cameraGranted = permissions[Manifest.permission.CAMERA] ?: false
        val locationGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false

        if (cameraGranted && locationGranted) {
            startCamera() // Cấp đủ quyền thì mở Camera
        } else {
            Toast.makeText(this, "App cần quyền Camera & Vị trí để điểm danh!", Toast.LENGTH_LONG).show()
            finish() // Không cho quyền thì đóng màn hình này lại (về Home)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scanner)

        viewFinder = findViewById(R.id.viewFinder)
        faceBoxOverlay = findViewById(R.id.faceBoxOverlay)
        cameraExecutor = Executors.newSingleThreadExecutor()
        faceNetHelper = FaceNetHelper(this)
        firestore = FirebaseFirestore.getInstance()
        loadRegisteredFaceFromCloud()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }

        val btnRegisterFace = findViewById<android.widget.Button>(R.id.btnRegisterFace)
        btnRegisterFace.text = "Đăng ký khuôn mặt"

        btnRegisterFace.setOnClickListener {
            if (currentFaceEmbedding != null) {
                // Lấy mã UID của nhân viên đang đăng nhập hiện tại từ Firebase Auth
                val currentEmployeeUid = FirebaseAuth.getInstance().currentUser?.uid

                if (currentEmployeeUid != null) {
                    // Chuyển mảng FloatArray thành List<Float> vì Firestore hỗ trợ lưu dạng List
                    val embeddingList = currentFaceEmbedding!!.toList()

                    // Chuẩn bị gói dữ liệu để đẩy lên
                    val employeeData = hashMapOf(
                        "faceEmbedding" to embeddingList,
                        "updatedAt" to com.google.firebase.Timestamp.now()
                    )

                    // Tiến hành đẩy vào bộ sưu tập "employees", đặt tên Document chính là UID của nhân viên
                    firestore.collection("employees")
                        .document(currentEmployeeUid)
                        .set(employeeData)
                        .addOnSuccessListener {
                            Toast.makeText(this, "Đăng ký tài liệu khuôn mặt lên Cloud thành công!", Toast.LENGTH_LONG).show()
                            finish()
                        }
                        .addOnFailureListener { e ->
                            Log.e("Firestore_Error", "Lỗi đồng bộ dữ liệu", e)
                            Toast.makeText(this, "Không thể kết nối cơ sở dữ liệu đám mây!", Toast.LENGTH_SHORT).show()
                        }
                } else {
                    Toast.makeText(this, "Lỗi hệ thống: Không tìm thấy phiên đăng nhập nhân viên!", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Hệ thống chưa quét được khuôn mặt của bạn!", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            // Cấu hình Preview
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(viewFinder.surfaceProvider)
            }

            // Cấu hình ImageAnalysis (Phân tích ngầm)
            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            // Nối luồng phân tích vào analyzer
            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                processImageProxy(imageProxy)
            }

            val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA

            try {
                cameraProvider.unbindAll()
                // Bind cả Preview và ImageAnalysis vào lifecycle
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalysis)
                verifyLocationAndStartAI()
            } catch (exc: Exception) { Log.e("ScannerActivity", "Lỗi", exc) }
        }, ContextCompat.getMainExecutor(this))
    }

    // Hàm xử lý từng khung ảnh từ Camera
    @ExperimentalGetImage
    private fun processImageProxy(imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image ?: return
        // Chuyển đổi định dạng ảnh từ CameraX sang ML Kit
        val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)

        faceDetector.process(image)
            .addOnSuccessListener { faces ->
                if (faces.isEmpty()) {
                    faceBoxOverlay.updateFace(null) // Không có mặt thì xóa khung
                } else {
                    // Lấy khuôn mặt đầu tiên và lớn nhất
                    val face = faces[0]

                    // CODE CẮT ẢNH
                    // a. Chuyển đổi khung hình Camera thành Bitmap và xoay đúng chiều
                    val originalBitmap = imageProxy.toBitmap()
                    val rotatedBitmap = rotateBitmap(originalBitmap, imageProxy.imageInfo.rotationDegrees.toFloat())

                    // b. Lấy tọa độ khuôn mặt và đảm bảo nó không bị tràn viền
                    val boundingBox = face.boundingBox
                    val safeRect = Rect(
                        Math.max(0, boundingBox.left),
                        Math.max(0, boundingBox.top),
                        Math.min(rotatedBitmap.width, boundingBox.right),
                        Math.min(rotatedBitmap.height, boundingBox.bottom)
                    )

                    // c. Tiến hành cắt đúng phần khuôn mặt
                    if (safeRect.width() > 0 && safeRect.height() > 0) {
                        val croppedFaceBitmap = Bitmap.createBitmap(
                            rotatedBitmap,
                            safeRect.left,
                            safeRect.top,
                            safeRect.width(),
                            safeRect.height()
                        )

                        // d. Ép kích thước về chuẩn của TensorFlow Lite
                        val scaledFaceForTFLite = Bitmap.createScaledBitmap(
                            croppedFaceBitmap,
                            TFLITE_INPUT_SIZE,
                            TFLITE_INPUT_SIZE,
                            false
                        )

                        // Gọi AI trích xuất đặc trưng
                        // Cập nhật logic so sánh tự động
                        try {
                            currentFaceEmbedding = faceNetHelper.getFaceEmbedding(scaledFaceForTFLite)

                            // Chỉ so sánh AI nếu chưa điểm danh, đã tải mốc, và ở đúng vị trí
                            if (!isVerified && savedFaceEmbedding != null) {
                                // Nếu đang ở xa công ty thì chặn ngay, không cho so sánh mặt
                                if (!isLocationValid) {
                                    return@addOnSuccessListener
                                }

                                val score = faceNetHelper.calculateCosineSimilarity(currentFaceEmbedding!!, savedFaceEmbedding!!)

                                if (score > 0.80f) {
                                    // Bật cờ khóa ngay lập tức để chặn các khung hình tiếp theo
                                    isVerified = true

                                    Log.d("AI_Match", "Khuôn mặt hợp lệ! Đang ghi nhận lên hệ thống...")
                                    logAttendanceToCloud()
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("TFLiteResult", "Lỗi model", e)
                        }
                    }

                    // KẾT THÚC CODE CẮT ẢNH

                    val transformedRect = RectF(face.boundingBox)
                    val widthScale = viewFinder.width.toFloat() / imageProxy.height.toFloat()
                    val heightScale = viewFinder.height.toFloat() / imageProxy.width.toFloat()

                    val rect = Rect()
                    if (cameraExecutor != null) {
                        rect.set(
                            ((imageProxy.height - transformedRect.right) * widthScale).toInt(),
                            (transformedRect.top * heightScale).toInt(),
                            ((imageProxy.height - transformedRect.left) * widthScale).toInt(),
                            (transformedRect.bottom * heightScale).toInt()
                        )
                    }

                    faceBoxOverlay.updateFace(rect) // Vẽ khung
                }
            }
            .addOnFailureListener { Log.e("ScannerActivity", "Detect lỗi", it) }
            .addOnCompleteListener { imageProxy.close() } // Bắt buộc phải đóng để nhận ảnh tiếp theo
    }

    private fun allPermissionsGranted() = requiredPermissions.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() { super.onDestroy(); cameraExecutor.shutdown(); faceDetector.close() }

    // Hàm hỗ trợ xoay Bitmap đúng chiều
    private fun rotateBitmap(source: Bitmap, degrees: Float): Bitmap {
        if (degrees == 0f) return source
        val matrix = Matrix()
        matrix.postRotate(degrees)
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun loadRegisteredFaceFromCloud() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return

        firestore.collection("employees").document(uid).get()
            .addOnSuccessListener { document ->
                if (document.exists()) {
                    // Firestore lưu mảng số thập phân dưới dạng List<Double>, ta cần ép về FloatArray
                    val embeddingList = document.get("faceEmbedding") as? List<Double>
                    savedFaceEmbedding = embeddingList?.map { it.toFloat() }?.toFloatArray()
                } else {
                    Toast.makeText(this, "Nhân viên chưa có dữ liệu khuôn mặt. Vui lòng đăng ký trước!", Toast.LENGTH_LONG).show()
                }
            }
            .addOnFailureListener {
                Log.e("Firestore", "Lỗi tải dữ liệu", it)
            }
    }

    private fun logAttendanceToCloud() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return

        // Tạo phiếu chấm công
        val logData = hashMapOf(
            "employeeId" to uid,
            "timestamp" to com.google.firebase.Timestamp.now(),
            "status" to "Thành công" // Sau này có thể thêm check vị trí GPS vào đây
        )

        firestore.collection("attendance_logs").add(logData)
            .addOnSuccessListener {
                Toast.makeText(this, "XÁC THỰC THÀNH CÔNG!", Toast.LENGTH_LONG).show()
                // Điểm danh xong thì tự động đóng màn hình Camera lại, quay về Home
                finish()
            }
            .addOnFailureListener {
                // Nếu lỗi mạng, nhả cờ ra cho nhân viên quét lại
                isVerified = false
                Toast.makeText(this, "Lỗi ghi nhận, vui lòng thử lại!", Toast.LENGTH_SHORT).show()
            }
    }

    private fun verifyLocationAndStartAI() {
        // Đảm bảo app đã được cấp quyền vị trí trước khi gọi GPS
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {

            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                if (location != null) {
                    // Mảng chứa kết quả tính toán khoảng cách của Android
                    val results = FloatArray(1)
                    Location.distanceBetween(
                        location.latitude, location.longitude,
                        COMPANY_LAT, COMPANY_LNG,
                        results
                    )

                    val distanceInMeters = results[0]

                    if (distanceInMeters <= MAX_ALLOWED_DISTANCE) {
                        isLocationValid = true
                        Toast.makeText(this, "Vị trí hợp lệ! Đang chờ quét khuôn mặt...", Toast.LENGTH_SHORT).show()
                    } else {
                        isLocationValid = false
                        Toast.makeText(this, "Lỗi: Bạn đang cách công ty ${distanceInMeters.toInt()}m. Không thể chấm công!", Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(this, "Không thể lấy tọa độ GPS. Hãy bật định vị và thử lại!", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}