package com.chartpulse.eye.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class ChartTextRecognizer {

    private val recognizer =
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private val lock = Any()
    private var pendingTasks = 0
    private var closeRequested = false
    private var recognizerClosed = false

    fun recognize(
        bitmap: Bitmap,
        onSuccess: (Text) -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        val accepted = synchronized(lock) {
            if (closeRequested || recognizerClosed) {
                false
            } else {
                pendingTasks++
                true
            }
        }

        if (!accepted) {
            onFailure(IllegalStateException("OCR recognizer is closing"))
            return
        }

        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    onSuccess(result)
                }
                .addOnFailureListener { error ->
                    onFailure(error)
                }
                .addOnCompleteListener {
                    finishTask()
                }
        } catch (error: Exception) {
            try {
                onFailure(error)
            } finally {
                finishTask()
            }
        }
    }

    private fun finishTask() {
        synchronized(lock) {
            pendingTasks--
            if (closeRequested && pendingTasks == 0 && !recognizerClosed) {
                recognizer.close()
                recognizerClosed = true
            }
        }
    }

    fun close() {
        synchronized(lock) {
            closeRequested = true
            if (pendingTasks == 0 && !recognizerClosed) {
                recognizer.close()
                recognizerClosed = true
            }
        }
    }
}
