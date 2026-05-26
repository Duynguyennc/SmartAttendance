package com.example.smartattendance.ui.scanner
import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

class FaceNetHelper(context: Context) {

    private var interpreter: Interpreter
    private val IMAGE_SIZE = 112 // Kích thước ảnh đầu vào
    private val OUTPUT_SIZE = 192 // Số lượng đặc trưng đầu ra của MobileFaceNet

    init {
        val options = Interpreter.Options()
        interpreter = Interpreter(loadModelFile(context, "mobile_face_net.tflite"), options)
    }

    // Hàm đọc file .tflite từ thư mục assets lên bộ nhớ
    private fun loadModelFile(context: Context, modelName: String): MappedByteBuffer {
        val fileDescriptor = context.assets.openFd(modelName)
        val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
        val fileChannel = inputStream.channel
        val startOffset = fileDescriptor.startOffset
        val declaredLength = fileDescriptor.declaredLength
        return fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
    }

    // Hàm phân tích: Đưa ảnh vào -> Lấy dải số ra
    fun getFaceEmbedding(bitmap: Bitmap): FloatArray {
        // Khởi tạo bộ đệm (4 bytes mỗi số Float * 112 chiều rộng * 112 chiều cao * 3 kênh màu)
        val byteBuffer = ByteBuffer.allocateDirect(4 * IMAGE_SIZE * IMAGE_SIZE * 3)
        byteBuffer.order(ByteOrder.nativeOrder())

        // Tách từng điểm ảnh ra khỏi Bitmap
        val intValues = IntArray(IMAGE_SIZE * IMAGE_SIZE)
        bitmap.getPixels(intValues, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

        // Chuẩn hóa màu sắc (Ép giá trị màu từ 0-255 về khoảng -1 đến 1 để AI dễ xử lý)
        var pixel = 0
        for (i in 0 until IMAGE_SIZE) {
            for (j in 0 until IMAGE_SIZE) {
                val value = intValues[pixel++]
                // Tách màu Đỏ (R), Xanh lá (G), Xanh dương (B) và chuẩn hóa
                byteBuffer.putFloat((((value shr 16) and 0xFF) - 127.5f) / 127.5f)
                byteBuffer.putFloat((((value shr 8) and 0xFF) - 127.5f) / 127.5f)
                byteBuffer.putFloat(((value and 0xFF) - 127.5f) / 127.5f)
            }
        }

        // Chuẩn bị biến chứa kết quả (Mảng 2 chiều 1x192)
        val output = Array(1) { FloatArray(OUTPUT_SIZE) }

        // Chạy model AI
        interpreter.run(byteBuffer, output)

        // Trả về dải 192 con số đại diện cho khuôn mặt
        return output[0]
    }

    // Hàm tính toán độ tương đồng giữa 2 khuôn mặt (trả về từ -1.0 đến 1.0)
    // Càng gần 1.0 nghĩa là càng giống nhau
    fun calculateCosineSimilarity(vectorA: FloatArray, vectorB: FloatArray): Float {
        var dotProduct = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in vectorA.indices) {
            dotProduct += vectorA[i] * vectorB[i]
            normA += Math.pow(vectorA[i].toDouble(), 2.0)
            normB += Math.pow(vectorB[i].toDouble(), 2.0)
        }
        val similarity = dotProduct / (Math.sqrt(normA) * Math.sqrt(normB))
        return similarity.toFloat()
    }
}