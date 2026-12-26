package com.naman.anaya.actions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.naman.anaya.logging.AnayaLogger
import com.naman.anaya.logging.LogCategory
import com.naman.anaya.logging.LogLevel
import java.net.URLEncoder
import java.util.Locale

data class ParsedDeviceIntent(
    val action: String = "none",
    val query: String = "",
    val appName: String = "",
    val target: String = "",
    val enabled: Boolean = false,
    val volumeAction: String = "",
    val volumePercent: Int? = null,
    val spokenReply: String = ""
)

data class PendingCallConfirmation(
    val displayName: String,
    val phoneNumber: String?,
    val needsContactsPermission: Boolean = false
)

sealed class ActionResult {
    data class Executed(val spokenFeedback: String) : ActionResult()
    data class NeedsCallConfirmation(
        val pending: PendingCallConfirmation,
        val spokenPrompt: String
    ) : ActionResult()
    data class Failed(val spokenFeedback: String) : ActionResult()
    data object NotAnAction : ActionResult()
}

/**
 * Executes safe Android intents and system controls requested by Naman via voice or text.
 * Sensitive actions (phone calls) ALWAYS return NeedsCallConfirmation and NEVER execute silently.
 */
class AnayaActionExecutor(private val context: Context) {
    private val appContext = context.applicationContext
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val appAliases = mapOf(
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "youtube" to listOf("com.google.android.youtube"),
        "instagram" to listOf("com.instagram.android"),
        "maps" to listOf("com.google.android.apps.maps"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "chrome" to listOf("com.android.chrome"),
        "spotify" to listOf("com.spotify.music"),
        "telegram" to listOf("org.telegram.messenger"),
        "gmail" to listOf("com.google.android.gm"),
        "mail" to listOf("com.google.android.gm"),
        "calendar" to listOf("com.google.android.calendar"),
        "settings" to listOf("com.android.settings"),
        "clock" to listOf("com.google.android.deskclock"),
        "alarm" to listOf("com.google.android.deskclock"),
        "calculator" to listOf("com.google.android.calculator", "com.sec.android.app.popupcalculator"),
        "camera" to listOf("com.android.camera", "com.google.android.GoogleCamera", "com.sec.android.app.camera"),
        "photos" to listOf("com.google.android.apps.photos"),
        "gallery" to listOf("com.google.android.apps.photos", "com.sec.android.gallery3d"),
        "phone" to listOf("com.google.android.dialer"),
        "dialer" to listOf("com.google.android.dialer"),
        "messages" to listOf("com.google.android.apps.messaging")
    )

    fun handleIntent(intent: ParsedDeviceIntent): ActionResult {
        return when (intent.action) {
            "youtube_search" -> openYouTubeSearch(intent.query, intent.spokenReply)
            "open_app" -> openInstalledApp(intent.appName, intent.spokenReply)
            "call_contact" -> prepareCallConfirmation(intent.target)
            "torch" -> setTorch(intent.enabled, intent.spokenReply)
            "volume" -> adjustVolume(intent.volumeAction, intent.volumePercent, intent.spokenReply)
            else -> ActionResult.NotAnAction
        }
    }

    fun openYouTubeSearch(rawQuery: String, fallbackReply: String): ActionResult {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            return openInstalledApp("YouTube", fallbackReply.ifBlank { "YouTube khol rahi hoon, Naman." })
        }

        val encoded = URLEncoder.encode(query, "UTF-8")
        val appIntent = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra("query", query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val webFallback = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=$encoded")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return try {
            if (appIntent.resolveActivity(appContext.packageManager) != null) {
                appContext.startActivity(appIntent)
                AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "YouTube search launched (app)", query)
            } else {
                appContext.startActivity(webFallback)
                AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "YouTube search launched (browser)", query)
            }
            val msg = fallbackReply.ifBlank { "YouTube par $query search kar rahi hoon." }
            ActionResult.Executed(msg)
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.SYSTEM, "Failed to open YouTube search", e.message)
            ActionResult.Failed("Maaf karna Naman, YouTube search open nahi ho paya.")
        }
    }

    fun openInstalledApp(rawName: String, fallbackReply: String): ActionResult {
        val normalized = rawName.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) {
            return ActionResult.Failed("Kaun sa app kholna hai, Naman? Naam dobara bataiye.")
        }

        val pm = appContext.packageManager

        // 1. Fast path via known aliases
        appAliases[normalized]?.forEach { pkg ->
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(launch)
                AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "Opened app via alias", "$rawName -> $pkg")
                return ActionResult.Executed(fallbackReply.ifBlank { "$rawName khol diya hai, Naman." })
            }
        }

        // 2. Match installed launcher apps by display label (Play-compliant <queries> visibility)
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val candidates = pm.queryIntentActivities(mainIntent, 0)
        val match = candidates.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase(Locale.ROOT)
            label == normalized || label.contains(normalized) || normalized.contains(label)
        }

        if (match != null) {
            val pkg = match.activityInfo.packageName
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(launch)
                val appLabel = match.loadLabel(pm).toString()
                AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "Opened installed app", "$appLabel ($pkg)")
                return ActionResult.Executed(fallbackReply.ifBlank { "$appLabel khol rahi hoon, Naman." })
            }
        }

        AnayaLogger.log(LogLevel.WARN, LogCategory.SYSTEM, "Requested app not found on device", rawName)
        return ActionResult.Failed("Mujhe $rawName aapke phone me nahi mila, Naman.")
    }

    /**
     * Resolves a phone number or contact name and ALWAYS returns NeedsCallConfirmation.
     * Never places a phone call without explicit user confirmation in the UI.
     */
    fun prepareCallConfirmation(rawTarget: String): ActionResult {
        val target = rawTarget.trim()
        if (target.isEmpty()) {
            return ActionResult.Failed("Kisko call lagana hai, Naman? Naam ya number bataiye.")
        }

        val digitsOnly = target.replace(Regex("[^0-9+]"), "")
        if (digitsOnly.length >= 6) {
            val pending = PendingCallConfirmation(displayName = target, phoneNumber = digitsOnly)
            AnayaLogger.log(LogLevel.INFO, LogCategory.SYSTEM, "Call confirmation requested", digitsOnly)
            return ActionResult.NeedsCallConfirmation(
                pending = pending,
                spokenPrompt = "Kya main $target par call laga doon, Naman? Confirm button dabaiye."
            )
        }

        val hasContactsPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasContactsPerm) {
            val pending = PendingCallConfirmation(
                displayName = target,
                phoneNumber = null,
                needsContactsPermission = true
            )
            AnayaLogger.log(LogLevel.WARN, LogCategory.SYSTEM, "READ_CONTACTS needed to resolve call target", target)
            return ActionResult.NeedsCallConfirmation(
                pending = pending,
                spokenPrompt = "$target ka number dhoondhne ke liye contacts permission chahiye, ya aap dialer khol sakte hain."
            )
        }

        val resolved = findContactPhone(target)
        val pending = PendingCallConfirmation(displayName = resolved?.first ?: target, phoneNumber = resolved?.second)
        val prompt = if (resolved?.second != null) {
            "Kya main ${resolved.first} (${resolved.second}) ko call laga doon, Naman?"
        } else {
            "Mujhe contacts me $target nahi mila. Kya aap dialer kholna chahte hain?"
        }
        AnayaLogger.log(
            LogLevel.INFO,
            LogCategory.SYSTEM,
            "Prepared call confirmation",
            "${pending.displayName} -> ${pending.phoneNumber ?: "no number"}"
        )
        return ActionResult.NeedsCallConfirmation(pending = pending, spokenPrompt = prompt)
    }

    /**
     * Executes a phone call ONLY after explicit confirmation from Naman.
     * Uses ACTION_CALL when CALL_PHONE is granted, otherwise falls back safely to ACTION_DIAL.
     */
    fun executeConfirmedCall(phoneNumber: String?): ActionResult {
        val clean = phoneNumber?.replace(Regex("[^0-9+]"), "").orEmpty()
        if (clean.isEmpty()) {
            val dialIntent = Intent(Intent.ACTION_DIAL).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            return try {
                appContext.startActivity(dialIntent)
                ActionResult.Executed("Dialer khol diya hai, Naman.")
            } catch (e: Exception) {
                ActionResult.Failed("Dialer nahi khul paya, Naman.")
            }
        }

        val uri = Uri.parse("tel:$clean")
        val hasCallPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        return try {
            val intent = Intent(
                if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL,
                uri
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            AnayaLogger.log(
                LogLevel.OK,
                LogCategory.SYSTEM,
                if (hasCallPerm) "Confirmed ACTION_CALL started" else "Opened ACTION_DIAL (CALL_PHONE not granted)",
                clean
            )
            ActionResult.Executed(
                if (hasCallPerm) "Call laga rahi hoon, Naman."
                else "Number dialer me daal diya hai, Naman."
            )
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.SYSTEM, "Confirmed call failed", e.message)
            ActionResult.Failed("Call shuru karne me problem aayi, Naman.")
        }
    }

    private fun findContactPhone(nameQuery: String): Pair<String, String>? {
        val resolver = appContext.contentResolver
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$nameQuery%")
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            args,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0) ?: nameQuery
                val number = cursor.getString(1) ?: return null
                return name to number
            }
        }
        return null
    }

    fun setTorch(enabled: Boolean, fallbackReply: String): ActionResult {
        return try {
            val torchCameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }

            if (torchCameraId == null) {
                return ActionResult.Failed("Is phone me flashlight available nahi hai, Naman.")
            }

            cameraManager.setTorchMode(torchCameraId, enabled)
            AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "Torch toggled", "enabled=$enabled")
            ActionResult.Executed(
                fallbackReply.ifBlank {
                    if (enabled) "Torch on kar diya hai, Naman." else "Torch off kar diya hai, Naman."
                }
            )
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.SYSTEM, "Torch toggle failed", e.message)
            ActionResult.Failed("Abhi torch control nahi ho pa raha, shayad camera kisi aur app me open hai.")
        }
    }

    fun adjustVolume(action: String, percent: Int?, fallbackReply: String): ActionResult {
        return try {
            val stream = AudioManager.STREAM_MUSIC
            val maxVol = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
            when (action.lowercase(Locale.ROOT)) {
                "up" -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    ActionResult.Executed(fallbackReply.ifBlank { "Volume badha diya hai, Naman." })
                }
                "down" -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    ActionResult.Executed(fallbackReply.ifBlank { "Volume kam kar diya hai, Naman." })
                }
                "mute" -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    ActionResult.Executed(fallbackReply.ifBlank { "Volume mute kar diya hai, Naman." })
                }
                "unmute" -> {
                    audioManager.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    ActionResult.Executed(fallbackReply.ifBlank { "Volume unmute kar diya hai, Naman." })
                }
                "set" -> {
                    val p = (percent ?: 50).coerceIn(0, 100)
                    val target = Math.round((p / 100f) * maxVol)
                    audioManager.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                    ActionResult.Executed(fallbackReply.ifBlank { "Volume $p percent par set kar diya hai, Naman." })
                }
                else -> ActionResult.NotAnAction
            }.also {
                AnayaLogger.log(LogLevel.OK, LogCategory.SYSTEM, "Volume adjusted", "action=$action percent=$percent")
            }
        } catch (e: SecurityException) {
            AnayaLogger.log(LogLevel.WARN, LogCategory.SYSTEM, "Volume restricted by Do Not Disturb", e.message)
            ActionResult.Failed("Do Not Disturb setting ki wajah se volume change nahi ho paya.")
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.SYSTEM, "Volume control failed", e.message)
            ActionResult.Failed("Volume control karne me problem aayi, Naman.")
        }
    }
}
