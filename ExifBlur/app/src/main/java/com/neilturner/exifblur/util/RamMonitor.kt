package com.neilturner.exifblur.util

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class RamInfo(
    val usedMemoryMB: Int,
    val maxMemoryMB: Int,
    val usagePercentage: Int,
    val nativeHeapMB: Int,
    /**
     * Graphics (GPU) memory attributed to this process, in MB, or null when the
     * device reports none. Hardware bitmaps and their GPU-side buffers live here
     * rather than in the Java or native heap.
     */
    val graphicsMB: Int? = null,
)

class RamMonitor(private val context: Context) {

    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    private var cachedGraphicsMB: Int? = null
    private var lastGraphicsSampleAt = 0L

    suspend fun getCurrentRamUsage(): RamInfo {
        // Get app's memory usage
        val runtime = Runtime.getRuntime()
        val usedMemory = runtime.totalMemory() - runtime.freeMemory()
        val maxMemory = runtime.maxMemory()

        // Get native heap usage
        val nativeHeapSize = Debug.getNativeHeapAllocatedSize()

        return RamInfo(
            usedMemoryMB = (usedMemory / 1024 / 1024).toInt(),
            maxMemoryMB = (maxMemory / 1024 / 1024).toInt(),
            usagePercentage = ((usedMemory.toDouble() / maxMemory.toDouble()) * 100).roundToInt(),
            nativeHeapMB = (nativeHeapSize / 1024 / 1024).toInt(),
            graphicsMB = getGraphicsUsageMB(),
        )
    }

    suspend fun getFormattedRamUsage(): String {
        val ramInfo = getCurrentRamUsage()
        return "${ramInfo.usedMemoryMB}MB/${ramInfo.maxMemoryMB}MB (${ramInfo.usagePercentage}%)"
    }

    /**
     * Graphics (GPU) memory from [Debug.MemoryInfo]'s "summary.graphics", the same
     * value as the Graphics field of `dumpsys meminfo`. Reading it walks the
     * process's memory maps, so it is sampled on its own slower interval and the
     * cached value is reused in between; the fast RAM tick stays cheap.
     */
    private suspend fun getGraphicsUsageMB(): Int? {
        val now = SystemClock.elapsedRealtime()
        if (lastGraphicsSampleAt != 0L && now - lastGraphicsSampleAt < GRAPHICS_SAMPLE_INTERVAL_MS) {
            return cachedGraphicsMB
        }

        val sampled = sampleGraphicsMB()
        cachedGraphicsMB = sampled
        lastGraphicsSampleAt = now
        return sampled
    }

    /**
     * Null when the platform or the device's driver reports nothing for this
     * process, so the overlay can omit the line instead of showing a misleading 0.
     */
    private suspend fun sampleGraphicsMB(): Int? =
        withContext(Dispatchers.IO) {
            runCatching {
                val memoryInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryInfo)
                val kb = memoryInfo.getMemoryStat("summary.graphics")?.toLongOrNull()
                kb?.let { (it / 1024).toInt() }
            }.getOrNull()
        }

    companion object {
        /** Graphics is sampled at most this often, regardless of the overlay tick rate. */
        const val GRAPHICS_SAMPLE_INTERVAL_MS = 3_000L
    }
}
