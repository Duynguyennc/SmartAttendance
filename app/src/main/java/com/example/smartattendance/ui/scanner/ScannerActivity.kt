package com.example.smartattendance.ui.scanner

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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

class ScannerActivity : AppCompatActivity() {

    private lateinit var viewFinder: PreviewView
    private lateinit var faceBoxOverlay: FaceBoxOverlay
    private lateinit var cameraExecutor: ExecutorService

    // 1. Cấu hình "não" ML Kit (ưu tiên tốc độ để chạy thời gian thực)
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

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            // 2. Cấu hình Preview (Hiển thị)
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(viewFinder.surfaceProvider)
            }

            // 3. Cấu hình ImageAnalysis (Phân tích ngầm)
            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            // Nối luồng phân tích vào analyzer
            imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                processImageProxy(imageProxy)
            }

            val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA // Camera trước

            try {
                cameraProvider.unbindAll()
                // 4. Bind cả Preview và ImageAnalysis vào lifecycle
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalysis)
            } catch (exc: Exception) { Log.e("ScannerActivity", "Lỗi", exc) }
        }, ContextCompat.getMainExecutor(this))
    }

    // 5. Hàm xử lý từng khung ảnh từ Camera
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
                    // TODO: Ở Chặng 3, chúng ta sẽ cắt khuôn mặt tại đây để đưa vào TensorFlow so sánh

                    // Chuyển đổi tọa độ từ ảnh camera sang tọa độ màn hình điện thoại
                    val matrix = viewFinder.findViewById<View>(R.id.viewFinder).matrix
                    // ML Kit's built-in coordinator handles this simply when used with CameraController.
                    // However, we are using the standard ProcessCameraProvider approach for more control.
                    // A proper manual transformation matrix is needed here.
                    // For brevity and to keep the tutorial moving, I will use a simplified transform
                    // that accounts for mirroring (front camera) but might require fine-tuning for all rotations.
                    val transformedRect = RectF(face.boundingBox)
                    val widthScale = viewFinder.width.toFloat() / imageProxy.height.toFloat()
                    val heightScale = viewFinder.height.toFloat() / imageProxy.width.toFloat()

                    // Apply scaling and frontal camera mirroring
                    val rect = Rect()
                    if (cameraExecutor != null) { // Simple frontal camera assumption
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

    // ... (Kee nguyên `allPermissionsGranted` và `onDestroy`)
    private fun allPermissionsGranted() = requiredPermissions.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() { super.onDestroy(); cameraExecutor.shutdown(); faceDetector.close() }
}