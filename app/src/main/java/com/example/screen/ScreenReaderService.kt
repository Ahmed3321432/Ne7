package com.example.screen

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

private const val TAG = "ScreenReaderService"
private const val MAX_VISIBLE_TEXT_CHARS = 2000
private const val MAX_SCREENSHOT_DIM_PX = 720
private const val SCREENSHOT_JPEG_QUALITY = 65

class ScreenReaderService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "ScreenReaderService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Window state/content is queried on demand via rootInActiveWindow.
    }

    override fun onInterrupt() {
        // Required override.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    suspend fun takeScreenBitmap(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }
        return withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine { continuation ->
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val jpeg = try {
                                    val hwBitmap = Bitmap.wrapHardwareBuffer(
                                        buffer,
                                        screenshot.colorSpace
                                    )
                                    if (hwBitmap == null) {
                                        null
                                    } else {
                                        val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                        hwBitmap.recycle()
                                        if (swBitmap == null) {
                                            null
                                        } else {
                                            encodeScaledJpeg(swBitmap)
                                        }
                                    }
                                } catch (e: Exception) {
                                    Log.w(TAG, "Failed converting screenshot bitmap", e)
                                    null
                                } finally {
                                    try {
                                        buffer.close()
                                    } catch (_: Exception) {}
                                }
                                if (continuation.isActive) {
                                    continuation.resume(jpeg)
                                }
                            }

                            override fun onFailure(errorCode: Int) {
                                Log.w(TAG, "takeScreenshot failed with errorCode=$errorCode")
                                if (continuation.isActive) {
                                    continuation.resume(null)
                                }
                            }
                        }
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "takeScreenshot threw exception", e)
                    if (continuation.isActive) {
                        continuation.resume(null)
                    }
                }
            }
        }
    }

    private fun encodeScaledJpeg(source: Bitmap): ByteArray? {
        var scaled: Bitmap = source
        return try {
            val maxSide = maxOf(source.width, source.height).coerceAtLeast(1)
            if (maxSide > MAX_SCREENSHOT_DIM_PX) {
                val ratio = MAX_SCREENSHOT_DIM_PX.toFloat() / maxSide.toFloat()
                val targetW = (source.width * ratio).toInt().coerceAtLeast(2)
                val targetH = (source.height * ratio).toInt().coerceAtLeast(2)
                scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
                if (scaled !== source && !source.isRecycled) {
                    source.recycle()
                }
            }
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, SCREENSHOT_JPEG_QUALITY, out)
                out.toByteArray()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed encoding screenshot JPEG", e)
            null
        } finally {
            if (!scaled.isRecycled) {
                scaled.recycle()
            }
        }
    }

    fun readVisibleText(): String {
        val roots = collectRootNodes()
        if (roots.isEmpty()) return ""

        val lines = ArrayList<String>()
        var lastAdded = ""
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.addLast(root)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                if (text.isNotEmpty() && text != lastAdded) {
                    lines.add(text)
                    lastAdded = text
                }
                if (desc.isNotEmpty() && desc != text && desc != lastAdded) {
                    lines.add(desc)
                    lastAdded = desc
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.addLast(it) }
                }
            }
        }
        return lines.joinToString("\n").take(MAX_VISIBLE_TEXT_CHARS)
    }

    fun findNodeByText(label: String): AccessibilityNodeInfo? {
        val target = normalizeText(label)
        if (target.isEmpty()) return null

        val roots = collectRootNodes()
        if (roots.isEmpty()) return null

        // First pass: clickable nodes whose own text/contentDescription matches
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.addLast(root)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                val text = normalizeText(node.text?.toString().orEmpty())
                val desc = normalizeText(node.contentDescription?.toString().orEmpty())
                if (node.isClickable && (text.contains(target) || desc.contains(target))) {
                    return node
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.addLast(it) }
                }
            }
        }

        // Second pass: non-clickable matching label whose parent/ancestor is clickable
        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.addLast(root)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                val text = normalizeText(node.text?.toString().orEmpty())
                val desc = normalizeText(node.contentDescription?.toString().orEmpty())
                if (text.contains(target) || desc.contains(target)) {
                    var current: AccessibilityNodeInfo? = node
                    while (current != null) {
                        if (current.isClickable) {
                            return current
                        }
                        current = current.parent
                    }
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { queue.addLast(it) }
                }
            }
        }

        return null
    }

    fun performClickOn(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Exception) {
            false
        }
    }

    private fun collectRootNodes(): List<AccessibilityNodeInfo> {
        val list = ArrayList<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let { list.add(it) }
        } catch (_: Exception) {}
        if (list.isEmpty()) {
            try {
                windows?.forEach { windowInfo ->
                    windowInfo.root?.let { list.add(it) }
                }
            } catch (_: Exception) {}
        }
        return list
    }

    private fun normalizeText(input: String): String {
        return input.trim()
            .lowercase()
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
    }

    companion object {
        @Volatile
        var instance: ScreenReaderService? = null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            return try {
                val expected = ComponentName(context, ScreenReaderService::class.java).flattenToString()
                val enabledServices = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ).orEmpty()
                enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
            } catch (_: Exception) {
                false
            }
        }
    }
}
