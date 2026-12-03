package com.neilturner.visualmashup.ui.components

import android.os.Debug
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val UPDATE_INTERVAL_MS = 1_000L

/** One sample of the app's own memory, as reported by the framework. */
private data class RamSample(
    val totalPssKb: Int,
    /** Graphics (GPU) memory in kB, or null where the device reports none for this process. */
    val graphicsKb: Long?,
)

/**
 * A small always-on overlay showing the app's current RAM usage.
 *
 * `totalPss` is the same proportional-set-size metric Android uses for a process, so it is the best
 * single "how much RAM is this app using" number.
 *
 * `summary.graphics` is the field `dumpsys meminfo` reports as "Graphics": hardware bitmap pixel
 * buffers, gralloc/EGL display buffers and driver-reported GL memory. Heap numbers miss all of it,
 * which matters here because every image is drawn through Compose and a full-screen offscreen layer
 * (a blur or a wipe) shows up in this number rather than in totalPss alone.
 *
 * `Debug.getMemoryInfo` walks `/proc/self/smaps` and takes ~100 ms on TV hardware, so it runs on
 * [Dispatchers.Default] and only the result is published to state. Polling it on the UI thread used
 * to stall every animated screen once a second, which contaminated perf runs.
 */
@Composable
fun RamUsageOverlay(modifier: Modifier = Modifier) {
    var sample by remember { mutableStateOf(RamSample(totalPssKb = 0, graphicsKb = null)) }

    LaunchedEffect(Unit) {
        while (true) {
            val next = withContext(Dispatchers.Default) {
                val memoryInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryInfo)
                RamSample(
                    totalPssKb = memoryInfo.totalPss,
                    graphicsKb = memoryInfo.getMemoryStat("summary.graphics")?.toLongOrNull(),
                )
            }
            sample = next
            delay(UPDATE_INTERVAL_MS)
        }
    }

    OverlayChip(
        text = buildString {
            append("RAM usage ${sample.totalPssKb / 1024} MB")
            sample.graphicsKb?.let { append("  •  GPU ${it / 1024} MB") }
        },
        modifier = modifier,
    )
}
