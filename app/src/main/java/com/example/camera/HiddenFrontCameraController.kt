package com.example.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private const val TAG = "CallCameraController"
private const val FRAME_INTERVAL_MS = 1000L
private const val MAX_DIMENSION_PX = 480
private const val JPEG_QUALITY = 60

class HiddenFrontCameraController(private val context: Context) {

    private var cameraProvider: ProcessCameraProvider? = null
    private var analysisExecutor: ExecutorService? = null
    private var boundLifecycleOwner: LifecycleOwner? = null
    private var previewView: PreviewView? = null
    private var frameCallback: ((ByteArray) -> Unit)? = null
    private var unavailableCallback: (() -> Unit)? = null

    @Volatile
    private var lastSentTimestampMs: Long = 0L

    @Volatile
    private var isRunning: Boolean = false

    @Volatile
    private var isCameraEnabled: Boolean = true

    @Volatile
    private var useFrontCamera: Boolean = true

    fun start(
        lifecycleOwner: LifecycleOwner,
        frontCamera: Boolean = true,
        enabled: Boolean = true,
        onFrameJpeg: (ByteArray) -> Unit,
        onUnavailable: () -> Unit
    ) {
        boundLifecycleOwner = lifecycleOwner
        useFrontCamera = frontCamera
        isCameraEnabled = enabled
        frameCallback = onFrameJpeg
        unavailableCallback = onUnavailable
        lastSentTimestampMs = 0L
        isRunning = enabled

        if (!enabled) {
            unbindOnly()
            return
        }

        requestBind()
    }

    fun attachPreviewView(view: PreviewView?) {
        val changed = previewView !== view
        previewView = view
        if (changed && isRunning && isCameraEnabled && boundLifecycleOwner != null) {
            requestBind()
        }
    }

    fun setFrontCamera(front: Boolean) {
        if (useFrontCamera == front) return
        useFrontCamera = front
        if (isRunning && isCameraEnabled && boundLifecycleOwner != null) {
            requestBind()
        }
    }

    fun setEnabled(enabled: Boolean) {
        isCameraEnabled = enabled
        if (!enabled) {
            isRunning = false
            unbindOnly()
        } else if (boundLifecycleOwner != null && frameCallback != null) {
            isRunning = true
            lastSentTimestampMs = 0L
            requestBind()
        }
    }

    private fun requestBind() {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)

        providerFuture.addListener({
            if (!isRunning || !isCameraEnabled) return@addListener
            val owner = boundLifecycleOwner ?: return@addListener
            val onFrame = frameCallback ?: return@addListener

            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val primarySelector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val fallbackSelector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }

                val selector = when {
                    provider.hasCamera(primarySelector) -> primarySelector
                    provider.hasCamera(fallbackSelector) -> fallbackSelector
                    else -> {
                        Log.w(TAG, "No camera available on device.")
                        stop()
                        unavailableCallback?.invoke()
                        return@addListener
                    }
                }

                if (analysisExecutor == null || analysisExecutor?.isShutdown == true) {
                    analysisExecutor = Executors.newSingleThreadExecutor()
                }
                val executor = analysisExecutor!!

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()

                imageAnalysis.setAnalyzer(executor) { imageProxy ->
                    processFrame(imageProxy, onFrame)
                }

                provider.unbindAll()

                val attachedPreview = previewView
                if (attachedPreview != null) {
                    val preview = Preview.Builder().build().apply {
                        surfaceProvider = attachedPreview.surfaceProvider
                    }
                    provider.bindToLifecycle(owner, selector, preview, imageAnalysis)
                } else {
                    provider.bindToLifecycle(owner, selector, imageAnalysis)
                }

                Log.d(TAG, "CameraX bound (front=$useFrontCamera, preview=${attachedPreview != null}).")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to bind CameraX", e)
                stop()
                unavailableCallback?.invoke()
            }
        }, mainExecutor)
    }

    private fun unbindOnly() {
        try {
            ContextCompat.getMainExecutor(context).execute {
                try {
                    cameraProvider?.unbindAll()
                } catch (e: Exception) {
                    Log.w(TAG, "Error unbinding camera provider", e)
                }
            }
        } catch (_: Exception) {}
    }

    private fun processFrame(
        imageProxy: ImageProxy,
        onFrameJpeg: (ByteArray) -> Unit
    ) {
        try {
            if (!isRunning || !isCameraEnabled) return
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
            if (jpegBytes.isNotEmpty() && isRunning && isCameraEnabled) {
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
        boundLifecycleOwner = null
        frameCallback = null
        unavailableCallback = null
        previewView = null
        unbindOnly()

        try {
            analysisExecutor?.shutdownNow()
        } catch (_: Exception) {}
        analysisExecutor = null
    }
}
