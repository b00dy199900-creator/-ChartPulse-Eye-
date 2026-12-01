package com.chartpulse.eye.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import java.util.concurrent.atomic.AtomicBoolean

data class ChartTextItem(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

/**
 * Owns chartBitmap after successful delivery.
 * The receiver must call close() when all visual analysis is complete.
 */
class ChartFrameAnalysis(
    val region: ChartRegion,
    val textItems: List<ChartTextItem>,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val hasReadableText: Boolean,
    val chartBitmap: Bitmap
) : AutoCloseable {

    private val released = AtomicBoolean(false)

    val isReleased: Boolean
        get() = released.get()

    override fun close() {
        if (released.compareAndSet(false, true)) {
            if (!chartBitmap.isRecycled) {
                chartBitmap.recycle()
            }
        }
    }
}

class ChartFrameAnalyzer(
    private val regionDetector: ChartRegionDetector = ChartRegionDetector(),
    private val textRecognizer: ChartTextRecognizer = ChartTextRecognizer()
) : AutoCloseable {

    fun analyze(
        frame: Bitmap,
        onSuccess: (ChartFrameAnalysis) -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        if (frame.isRecycled || frame.width < 320 || frame.height < 240) {
            onFailure(IllegalArgumentException("Invalid source frame"))
            return
        }

        val sourceWidth = frame.width
        val sourceHeight = frame.height

        val region = try {
            regionDetector.detect(frame)
        } catch (error: Exception) {
            onFailure(error)
            return
        }

        if (region == null) {
            onFailure(IllegalStateException("No reliable chart region found"))
            return
        }

        if (
            region.left < 0 ||
            region.top < 0 ||
            region.right > sourceWidth ||
            region.bottom > sourceHeight ||
            region.right <= region.left ||
            region.bottom <= region.top
        ) {
            onFailure(IllegalArgumentException("Invalid chart region bounds"))
            return
        }

        val crop = try {
            Bitmap.createBitmap(
                frame,
                region.left,
                region.top,
                region.right - region.left,
                region.bottom - region.top
            )
        } catch (error: Exception) {
            onFailure(error)
            return
        }

        val callbackCompleted = AtomicBoolean(false)

        fun releaseCrop() {
            if (!crop.isRecycled) {
                crop.recycle()
            }
        }

        try {
            textRecognizer.recognize(
                crop,
                onSuccess = { result ->
                    if (!callbackCompleted.compareAndSet(false, true)) {
                        return@recognize
                    }

                    val analysis = try {
                        val items = extractTextItems(result, region)

                        ChartFrameAnalysis(
                            region = region,
                            textItems = items,
                            sourceWidth = sourceWidth,
                            sourceHeight = sourceHeight,
                            hasReadableText = items.isNotEmpty(),
                            chartBitmap = crop
                        )
                    } catch (error: Exception) {
                        releaseCrop()
                        onFailure(error)
                        return@recognize
                    }

                    try {
                        // Ownership transfers only after the callback returns successfully.
                        onSuccess(analysis)
                    } catch (error: Exception) {
                        // Prevent a bitmap leak if the receiver fails during delivery.
                        analysis.close()
                        onFailure(error)
                    }
                },
                onFailure = { error ->
                    if (!callbackCompleted.compareAndSet(false, true)) {
                        return@recognize
                    }

                    releaseCrop()
                    onFailure(error)
                }
            )
        } catch (error: Exception) {
            if (callbackCompleted.compareAndSet(false, true)) {
                releaseCrop()
                onFailure(error)
            }
        }
    }

    private fun extractTextItems(
        result: Text,
        region: ChartRegion
    ): List<ChartTextItem> {
        val items = mutableListOf<ChartTextItem>()

        for (block in result.textBlocks) {
            val bounds: Rect = block.boundingBox ?: continue

            items.add(
                ChartTextItem(
                    text = block.text,
                    left = bounds.left + region.left,
                    top = bounds.top + region.top,
                    right = bounds.right + region.left,
                    bottom = bounds.bottom + region.top
                )
            )
        }

        return items
    }

    override fun close() {
        textRecognizer.close()
    }
}
