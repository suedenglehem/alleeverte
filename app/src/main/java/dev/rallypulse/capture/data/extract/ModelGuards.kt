package dev.rallypulse.capture.data.extract

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import java.io.File

/**
 * The 2026-12-11 install guards (user: refuse the model below 4 Go free disk
 * / 6 Go RAM), shared by the UI (AppViewModel) and the background engine
 * (AutoExtractionEngine) so both obey the identical budget. Pure of Compose —
 * usable from any context.
 */
object ModelGuards {

    /** 4 Go: the 2.34 Go bundle + headroom for a partial download. */
    const val DISK_BUDGET = 4L * 1024 * 1024 * 1024

    /** The 3B reasoning model needs ~4.5 Go resident; below 6 Go total the phone kills it mid-run. */
    const val RAM_MIN = 6L * 1024 * 1024 * 1024

    fun roomOk(modelDir: File): Boolean = runCatching {
        val stat = StatFs(modelDir.absolutePath)
        stat.availableBlocksLong * stat.blockSizeLong >= DISK_BUDGET
    }.getOrDefault(false)

    fun ramOk(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return mem.totalMem >= RAM_MIN
    }

    /** Non-null = the model install is blocked, with the French message (disk and/or RAM). */
    fun blockedMsg(context: Context, modelDir: File): String? = when {
        !roomOk(modelDir) && !ramOk(context) -> "Téléphone trop limité : il manque de la place libre (4 Go requis) et de la mémoire RAM (6 Go requis). Le modèle ne peut pas être installé."
        !roomOk(modelDir) -> "Pas assez de place libre : 4 Go nécessaires pour le modèle. Libérez de l'espace (photos, applications) puis réessayez."
        !ramOk(context) -> "Mémoire RAM insuffisante : 6 Go nécessaires pour exécuter le modèle. Ce téléphone ne peut pas l'installer."
        else -> null
    }
}
