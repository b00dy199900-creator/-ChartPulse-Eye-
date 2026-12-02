package com.chartpulse.eye.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.chartpulse.eye.security.SecureTokenStore
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class EyeTaskRunner(
    context: Context,
    private val onTaskAvailable: (EyeAnalysisTask) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    private val api = ChartPulseApiClient(SecureTokenStore(context.applicationContext))
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val pendingReport = AtomicReference<JSONObject?>(null)

    fun hasPendingReport(): Boolean = pendingReport.get() != null

    fun pollNextTask() {
        if (closed.get() || hasPendingReport()) return
        if (!running.compareAndSet(false, true)) return

        executor.execute {
            try {
                when (val result = api.claimNextTask()) {
                    is EyeTaskPollResult.Available -> {
                        handler.post { onTaskAvailable(result.task) }
                    }
                    is EyeTaskPollResult.Failed -> {
                        handler.post { onError(result.reason) }
                    }
                    EyeTaskPollResult.Empty -> Unit
                }
            } catch (error: Exception) {
                handler.post {
                    onError(error.message ?: "Task polling failed")
                }
            } finally {
                running.set(false)
            }
        }
    }

    fun submitReport(report: JSONObject, onResult: (ApiCallResult) -> Unit) {
        if (closed.get()) return
        if (report.optBoolean("trading_execution", true)) {
            handler.post {
                onResult(ApiCallResult.Failed("Trading execution must remain disabled"))
            }
            return
        }

        pendingReport.compareAndSet(null, JSONObject(report.toString()))
        val stored = pendingReport.get() ?: return
        if (!running.compareAndSet(false, true)) return

        executor.execute {
            val result = try {
                api.submitEyeReport(stored)
            } catch (error: Exception) {
                ApiCallResult.Failed(error.message ?: "Network error")
            }

            if (result is ApiCallResult.Success) {
                pendingReport.compareAndSet(stored, null)
            }

            handler.post {
                if (result is ApiCallResult.Failed) {
                    onError(result.reason)
                }
                onResult(result)
            }
            running.set(false)
        }
    }

    fun retryPendingReport(onResult: (ApiCallResult) -> Unit = {}) {
        val report = pendingReport.get() ?: return
        submitReport(report, onResult)
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            handler.removeCallbacksAndMessages(null)
            executor.shutdownNow()
        }
    }
}
