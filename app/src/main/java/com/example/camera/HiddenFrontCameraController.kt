package com.example.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private const val TAG = "HiddenFrontCamera"
private const val FRAME_INTERVAL_MS = 1000L
private const val MAX_DIMENSION_PX = 480
private const val JPEG_QUALITY = 60

class HiddenFrontCameraController(private val context: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null

    @Volatile
    private var lastSentTimestampMs: Long = 0L

    @Volatile
    private var isRunning: Boolean = false

    fun start(
        lifecycleOwner: LifecycleOwner,
        onFrameJpeg: (ByteArray) -> Unit,
        onUnavailable: () -> Unit
    ) {
        if (isRunning) return
        isRunning = true
        lastSentTimestampMs = 0L

        val providerFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)

        providerFuture.addListener({
            if (!isRunning) return@addListener
            try {
                val provider = providerFuture.get()
                if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    Log.w(TAG, "No front camera available on device.")
                    stop()
                    onUnavailable()
                    return@addListener
                }

                cameraProvider = provider
                val executor = Executors.newSingleThreadExecutor()
                analysisExecutor = executor

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                imageAnalysis.setAnalyzer(executor) { imageProxy ->
                    processFrame(imageProxy, onFrameJpeg)
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    imageAnalysis
                )
                Log.d(TAG, "Hidden front camera bound successfully (no preview surface).")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to bind hidden front camera", e)
                stop()
                onUnavailable()
            }
        }, mainExecutor)
    }

    private fun processFrame(
        imageProxy: ImageProxy,
        onFrameJpeg: (ByteArray) -> Unit
    ) {
        try {
            if (!isRunning) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastSentTimestampMs < FRAME_INTERVAL_MS) {
                return
            }
            lastSentTimestampMs = now

            val rawBitmap = imageProxy.toBitmap()
            val jpegBytes = encodeCompactJpeg(
                bitmap = rawBitmap,
                rotationDegrees = imageProxy.imageInfo.rotationDegrees
            )
            if (!rawBitmap.isRecycled) {
                rawBitmap.recycle()
            }
            if (jpegBytes.isNotEmpty()) {
                onFrameJpeg(jpegBytes)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed processing camera frame", e)
        } finally {
            imageProxy.close()
        }
    }

    private fun encodeCompactJpeg(bitmap: Bitmap, rotationDegrees: Int): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val maxSide = maxOf(width, height).coerceAtLeast(1)
        val scale = if (maxSide > MAX_DIMENSION_PX) {
            MAX_DIMENSION_PX.toFloat() / maxSide.toFloat()
        } else {
            1f
        }

        val matrix = Matrix().apply {
            if (scale < 1f) {
                postScale(scale, scale)
            }
            if (rotationDegrees != 0) {
                postRotate(rotationDegrees.toFloat())
            }
        }

        val transformed = if (scale < 1f || rotationDegrees != 0) {
            Bitmap.createBitmap(bitmap, 0, 0, width, height, matrix, true)
        } else {
            bitmap
        }

        return ByteArrayOutputStream().use { out ->
            transformed.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (transformed !== bitmap && !transformed.isRecycled) {
                transformed.recycle()
            }
            out.toByteArray()
        }
    }

    fun stop() {
        isRunning = false
        try {
            ContextCompat.getMainExecutor(context).execute {
                try {
                    cameraProvider?.unbindAll()
                } catch (e: Exception) {
                    Log.w(TAG, "Error unbinding camera provider", e)
                }
            }
        } catch (_: Exception) {}

        try {
            analysisExecutor?.shutdownNow()
        } catch (_: Exception) {}
        analysisExecutor = null
    }
}
