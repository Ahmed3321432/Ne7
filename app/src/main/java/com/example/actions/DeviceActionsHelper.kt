package com.example.actions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.notifications.NotificationMemoryBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DeviceActionsHelper {

    private val COMMON_APP_PACKAGES = mapOf(
        "واتساب" to "com.whatsapp",
        "واتس" to "com.whatsapp",
        "whatsapp" to "com.whatsapp",
        "فيسبوك" to "com.facebook.katana",
        "فيس" to "com.facebook.katana",
        "facebook" to "com.facebook.katana",
        "ماسنجر" to "com.facebook.orca",
        "مسنجر" to "com.facebook.orca",
        "messenger" to "com.facebook.orca",
        "انستجرام" to "com.instagram.android",
        "انستغرام" to "com.instagram.android",
        "انستا" to "com.instagram.android",
        "instagram" to "com.instagram.android",
        "يوتيوب" to "com.google.android.youtube",
        "youtube" to "com.google.android.youtube",
        "تيليجرام" to "org.telegram.messenger",
        "تليجرام" to "org.telegram.messenger",
        "telegram" to "org.telegram.messenger",
        "خرائط" to "com.google.android.apps.maps",
        "خرايط" to "com.google.android.apps.maps",
        "خرائط جوجل" to "com.google.android.apps.maps",
        "مابس" to "com.google.android.apps.maps",
        "maps" to "com.google.android.apps.maps"
    )

    fun openApp(context: Context, rawName: String): String {
        val cleanName = rawName.trim()
        if (cleanName.isEmpty()) {
            return "مقلتليش اسم التطبيق"
        }

        val pm = context.packageManager
        val normalizedTarget = normalizeArabic(cleanName)

        // 1. Check predefined package mapping
        val mappedPkg = COMMON_APP_PACKAGES.entries
            .firstOrNull { (k, _) ->
                val nk = normalizeArabic(k)
                normalizedTarget == nk || normalizedTarget.contains(nk)
            }
            ?.value

        if (mappedPkg != null) {
            val launchIntent = pm.getLaunchIntentForPackage(mappedPkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return "فتحت $cleanName"
            }
            return "تطبيق $cleanName مش متثبت على الموبايل"
        }

        // 2. Query launcher activities and installed applications by label
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            pm.queryIntentActivities(launcherIntent, 0)
        } catch (_: Exception) {
            emptyList()
        }

        var matchedPackage: String? = null
        var matchedLabel: String = cleanName

        for (resolve in activities) {
            val label = resolve.loadLabel(pm)?.toString().orEmpty()
            val normalizedLabel = normalizeArabic(label)
            if (normalizedLabel == normalizedTarget ||
                normalizedLabel.contains(normalizedTarget) ||
                normalizedTarget.contains(normalizedLabel)
            ) {
                matchedPackage = resolve.activityInfo?.packageName
                matchedLabel = label.ifBlank { cleanName }
                if (normalizedLabel == normalizedTarget) break
            }
        }

        if (matchedPackage == null) {
            val installed = try {
                pm.getInstalledApplications(0)
            } catch (_: Exception) {
                emptyList()
            }
            for (appInfo in installed) {
                val label = pm.getApplicationLabel(appInfo)?.toString().orEmpty()
                val normalizedLabel = normalizeArabic(label)
                if (normalizedLabel == normalizedTarget || normalizedLabel.contains(normalizedTarget)) {
                    if (pm.getLaunchIntentForPackage(appInfo.packageName) != null) {
                        matchedPackage = appInfo.packageName
                        matchedLabel = label.ifBlank { cleanName }
                        break
                    }
                }
            }
        }

        if (matchedPackage != null) {
            val launch = pm.getLaunchIntentForPackage(matchedPackage)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return "فتحت $matchedLabel"
            }
        }

        return "تطبيق $cleanName مش متثبت على الموبايل"
    }

    fun dialContact(
        context: Context,
        rawName: String,
        onRequestContactsPermission: () -> Unit
    ): String {
        val cleanName = rawName.trim()
        if (cleanName.isEmpty()) {
            return "اسأله عايز يتصل بمين أو رقمه كام"
        }

        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        if (!granted) {
            onRequestContactsPermission()
            return "طلبت إذن الأسماء من المستخدم، خليه يوافق وبعدين اسأله تاني"
        }

        val target = normalizeArabic(cleanName)
        var bestName: String? = null
        var bestNumber: String? = null

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (nameCol >= 0 && numCol >= 0) {
                    while (cursor.moveToNext()) {
                        val displayName = cursor.getString(nameCol).orEmpty().trim()
                        val number = cursor.getString(numCol).orEmpty().trim()
                        if (displayName.isEmpty() || number.isEmpty()) continue
                        val normalized = normalizeArabic(displayName)
                        if (normalized == target) {
                            bestName = displayName
                            bestNumber = number
                            break
                        }
                        if (bestNumber == null &&
                            (normalized.contains(target) || target.contains(normalized))
                        ) {
                            bestName = displayName
                            bestNumber = number
                        }
                    }
                }
            }
        } catch (_: Exception) {
            return "مقدرتش أوصل للأسماء، اسأله الرقم كام"
        }

        val phone = bestNumber
        if (phone.isNullOrBlank()) {
            return "ملقتش حد بالاسم ده في الأسماء، اسأله الرقم كام"
        }

        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(dialIntent)
        return "فتحت شاشة الاتصال على رقم ${bestName ?: cleanName}"
    }

    fun readNotifications(context: Context, count: Int): String {
        val safeCount = if (count <= 0) 5 else count.coerceIn(1, 40)
        val items = NotificationMemoryBuffer.list()
        if (items.isEmpty()) {
            return if (!NotificationMemoryBuffer.isAccessEnabled(context)) {
                "صلاحية قراءة الإشعارات مش متفعلة من الإعدادات"
            } else {
                "مفيش إشعارات جديدة دلوقتي"
            }
        }

        val timeFormat = SimpleDateFormat("hh:mm a", Locale("ar", "EG"))
        val latest = items.takeLast(safeCount).reversed()
        return buildString {
            append("آخر ${latest.size} إشعارات:\n")
            latest.forEach { n ->
                val timeStr = timeFormat.format(Date(n.timeMillis))
                append("- [")
                append(n.appName)
                append(" - ")
                append(timeStr)
                append("] ")
                if (n.title.isNotBlank()) {
                    append(n.title)
                    if (n.text.isNotBlank()) append(": ")
                }
                append(n.text)
                append('\n')
            }
        }.trimEnd()
    }

    private fun normalizeArabic(input: String): String {
        return input.trim()
            .lowercase()
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
    }
}
