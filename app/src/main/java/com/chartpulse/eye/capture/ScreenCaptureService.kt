package com.chartpulse.eye.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.graphics.Bitmap
import com.chartpulse.eye.vision.ChartFrameAnalyzer
import com.chartpulse.eye.vision.VisualAnalysisPipeline
import com.chartpulse.eye.network.EyeAnalysisCoordinator
import com.chartpulse.eye.network.EyeAnalysisTask
import com.chartpulse.eye.network.EyeTaskRunner
import com.chartpulse.eye.network.ApiCallResult
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_STOP = "com.chartpulse.eye.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"

        private const val TAG = "ChartPulseEye"
        private const val CHANNEL_ID = "eye_capture"
        private const val NOTIFICATION_ID = 4101
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val processingFrame = AtomicBoolean(false)
    private val analysisHandler = Handler(android.os.Looper.getMainLooper())
    private val frameAnalyzerDelegate = lazy { ChartFrameAnalyzer() }
    private val frameAnalyzer by frameAnalyzerDelegate
    private val visualPipeline by lazy { VisualAnalysisPipeline() }
    private val coordinator by lazy { EyeAnalysisCoordinator(visualPipeline = visualPipeline) }
    private val activeTask = AtomicReference<EyeAnalysisTask?>(null)
    private val workerExecutor = Executors.newSingleThreadExecutor()
    private val taskPollHandler = Handler(android.os.Looper.getMainLooper())
    private var taskRunner: EyeTaskRunner? = null
    private val taskPollRunnable = object : Runnable {
        override fun run() {
            val runner = taskRunner
            if (runner != null) {
                if (runner.hasPendingReport()) {
                    runner.retryPendingReport()
                } else if (activeTask.get() == null) {
                    runner.pollNextTask()
                }
            }
            taskPollHandler.postDelayed(this, 3000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            projection?.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        if (taskRunner == null) {
            taskRunner = EyeTaskRunner(
                applicationContext,
                onTaskAvailable = { task ->
                    if (activeTask.compareAndSet(null, task)) {
                        Log.i(TAG, "Brain task received: ${task.symbol}/${task.timeframe}")
                    }
                },
                onError = { message -> Log.e(TAG, "Eye task API: $message") }
            )
            taskPollHandler.post(taskPollRunnable)
        }

        createNotificationChannel()
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == 0 || resultData == null) {
            Log.e(TAG, "Missing MediaProjection permission data")
            stopSelf()
            return START_NOT_STICKY
        }

        beginCapture(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun beginCapture(resultCode: Int, resultData: Intent) {
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .defaultDisplay.getRealMetrics(metrics)

            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi

            captureThread = HandlerThread("EyeScreenCapture").also { it.start() }
            captureHandler = Handler(captureThread!!.looper)

            imageReader = ImageReader.newInstance(
                width,
                height,
                android.graphics.PixelFormat.RGBA_8888,
                2
            )

            projection?.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.i(TAG, "MediaProjection stopped")
                        releaseCaptureResources()
                        stopSelf()
                    }
                },
                captureHandler
            )

            virtualDisplay = projection?.createVirtualDisplay(
                "ChartPulseEyeDisplay",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                null,
                captureHandler
            )

            imageReader?.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener

                if (!processingFrame.compareAndSet(false, true)) {
                    image.close()
                    return@setOnImageAvailableListener
                }

                val bitmap = try {
                    ImageBitmapConverter.convert(image)
                } catch (error: Exception) {
                    Log.e(TAG, "Frame conversion failed", error)
                    null
                } finally {
                    image.close()
                }

                if (bitmap == null) {
                    processingFrame.set(false)
                    return@setOnImageAvailableListener
                }

                analysisHandler.post {
                try {
                    frameAnalyzer.analyze(
                        frame = bitmap,
                        onSuccess = { frameAnalysis ->
                            workerExecutor.execute {
                                val task = activeTask.get()
                                try {
                                    if (task == null) {
                                        Log.d(TAG, "Frame ignored: no brain task is waiting.")
                                    } else {
                                        val report = coordinator.analyze(task, frameAnalysis)
                                        taskRunner?.submitReport(report) { result ->
                                            when (result) {
                                                ApiCallResult.Success ->
                                                    Log.i(TAG, "Eye report submitted for ${task.analysisId}")
                                                is ApiCallResult.Failed ->
                                                    Log.e(TAG, "Eye report submission failed: ${result.reason}")
                                            }
                                            activeTask.compareAndSet(task, null)
                                        } ?: activeTask.compareAndSet(task, null)
                                    }
                                } catch (error: Exception) {
                                    Log.e(TAG, "Eye task analysis failed", error)
                                    if (task != null) activeTask.compareAndSet(task, null)
                                } finally {
                                    runCatching { frameAnalysis.close() }
                                    if (!bitmap.isRecycled) bitmap.recycle()
                                    processingFrame.set(false)
                                }
                            }
                        },
                        onFailure = { error ->
                            Log.e(TAG, "Chart frame analysis failed", error)
                            if (!bitmap.isRecycled) bitmap.recycle()
                            processingFrame.set(false)
                        }
                    )
                } catch (error: Exception) {
                    Log.e(TAG, "Chart analyzer invocation failed", error)
                    if (!bitmap.isRecycled) bitmap.recycle()
                    processingFrame.set(false)
                }
                }
            }, captureHandler)

            Log.i(TAG, "Screen capture initialized: ${width}x${height}")
        } catch (error: Exception) {
            Log.e(TAG, "Screen capture initialization failed", error)
            projection?.stop()
            stopSelf()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ChartPulse Eye screen capture",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("ChartPulse Eye")
                .setContentText("خدمة التقاط الشاشة قيد التشغيل")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("ChartPulse Eye")
                .setContentText("خدمة التقاط الشاشة قيد التشغيل")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build()
        }
    }

    private fun releaseCaptureResources() {
        if (frameAnalyzerDelegate.isInitialized()) {
            runCatching { frameAnalyzer.close() }
        }
        virtualDisplay?.release()
        virtualDisplay = null

        imageReader?.close()
        imageReader = null

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
    }

    override fun onDestroy() {
        taskPollHandler.removeCallbacks(taskPollRunnable)
        taskRunner?.close()
        taskRunner = null
        workerExecutor.shutdownNow()
        releaseCaptureResources()
        super.onDestroy()
    }
}
