package org.itantra.app.handsfree

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import org.itantra.app.MainActivity
import org.itantra.app.R
import org.itantra.app.RescueRuntime

/** Always-on offline wake-word listener for "Hey iTantra", active while app is in foreground. */
class HeyITantraService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recorderLock = Any()
    @Volatile private var destroyed = false
    @Volatile private var listening = false
    @Volatile private var isAppInForeground = true
    @Volatile private var pausedUntilMs = 0L
    @Volatile private var audioRecord: AudioRecord? = null
    private var spotter: KeywordSpotter? = null
    private var captureThread: Thread? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        if (!isEnabled(this)) {
            Log.d(TAG, "HeyITantraService created while disabled; stopping self")
            stopSelf()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECORD_AUDIO not granted; deferring HeyITantraService start")
            stopSelf()
            return
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification("Preparing offline wake phrase"),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification("Preparing offline wake phrase"))
            }
        }.onFailure { Log.e(TAG, "Could not startForeground HeyITantraService", it) }.isSuccess
        if (!started) {
            stopSelf()
            return
        }
        initializeAndListen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            preferences(this).edit().putBoolean(KEY_ENABLED, false).apply()
            publish("Hands-free mode is off")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_PAUSE -> pauseFor(intent.getLongExtra(EXTRA_DELAY_MS, DEFAULT_COMMAND_WINDOW_MS))
            ACTION_RESUME -> resumeAfter(intent.getLongExtra(EXTRA_DELAY_MS, 0L))
            ACTION_APP_FOREGROUND -> handleAppForeground()
            ACTION_APP_BACKGROUND -> handleAppBackground()
            else -> initializeAndListen()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        instance = null
        destroyed = true
        listening = false
        mainHandler.removeCallbacksAndMessages(null)
        stopRecorder()
        spotter?.release()
        spotter = null
        super.onDestroy()
    }

    fun handleAppBackground() {
        isAppInForeground = false
        listening = false
        mainHandler.removeCallbacksAndMessages(null)
        stopRecorder()
        publish("Hey iTantra idle")
    }

    fun handleAppForeground() {
        isAppInForeground = true
        pausedUntilMs = 0L
        if (destroyed || !isEnabled(this)) return
        if (spotter == null) {
            initializeAndListen()
        } else if (!listening) {
            beginListening()
        }
    }

    private fun initializeAndListen() {
        if (destroyed || !isEnabled(this) || spotter != null) {
            if (spotter != null) beginListening()
            return
        }
        publish("Preparing the offline wake phrase")
        Thread({
            try {
                val base = MODEL_DIRECTORY
                val loaded = KeywordSpotter(
                    assets,
                    KeywordSpotterConfig(
                        featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                        modelConfig = OnlineModelConfig(
                            transducer = OnlineTransducerModelConfig(
                                encoder = "$base/encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                                decoder = "$base/decoder-epoch-13-avg-2-chunk-16-left-64.onnx",
                                joiner = "$base/joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx",
                            ),
                            tokens = "$base/tokens.txt",
                            numThreads = 1,
                            debug = false,
                            provider = "cpu",
                            modelType = "",
                        ),
                        maxActivePaths = 8,
                        keywordsFile = "$base/keywords.txt",
                        keywordsScore = 3.5f,
                        keywordsThreshold = 0.005f,
                        numTrailingBlanks = 1,
                    ),
                )
                if (destroyed || !isEnabled(this@HeyITantraService)) {
                    loaded.release()
                } else {
                    spotter = loaded
                    mainHandler.post { beginListening() }
                }
            } catch (error: Throwable) {
                Log.e(TAG, "Wake model failed", error)
                publish("Wake phrase unavailable · ${error.message ?: error.javaClass.simpleName}")
            }
        }, "iTantra-wake-loader").start()
    }

    @SuppressLint("MissingPermission")
    private fun beginListening() {
        if (destroyed || listening || spotter == null || !isEnabled(this) || !isAppInForeground) return
        val remaining = pausedUntilMs - System.currentTimeMillis()
        if (remaining > 0) {
            mainHandler.postDelayed({ beginListening() }, remaining.coerceAtMost(DEFAULT_COMMAND_WINDOW_MS))
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            publish("Microphone permission is required")
            return
        }
        try {
            val minimum = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            require(minimum > 0) { "Microphone buffer unavailable" }
            val recorder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minimum * 2, FRAME_SAMPLES * 4))
                .build()
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone did not initialize" }
            synchronized(recorderLock) { audioRecord = recorder }
            listening = true
            recorder.startRecording()
            publish("Listening for Hey iTantra")
            captureThread = Thread({ captureLoop(recorder) }, "iTantra-wake-capture").also { it.start() }
        } catch (error: Throwable) {
            listening = false
            Log.e(TAG, "Wake microphone failed", error)
            publish("Wake microphone retrying")
            if (!destroyed && isAppInForeground && isEnabled(this)) {
                mainHandler.postDelayed({ beginListening() }, RECORDER_RECOVERY_DELAY_MS)
            }
        }
    }

    private fun captureLoop(recorder: AudioRecord) {
        val localSpotter = spotter ?: return
        val stream = localSpotter.createStream()
        val pcm = ShortArray(FRAME_SAMPLES)
        var frameCount = 0
        try {
            while (listening && !destroyed && isAppInForeground && recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val count = recorder.read(pcm, 0, pcm.size)
                if (count <= 0) continue
                var maxPcm = 0
                for (i in 0 until count) {
                    val v = Math.abs(pcm[i].toInt())
                    if (v > maxPcm) maxPcm = v
                }
                frameCount++
                if (frameCount % 100 == 0) {
                    Log.d(TAG, "kws_listening active frame=$frameCount maxPcm=$maxPcm ready=${localSpotter.isReady(stream)}")
                }
                // Adaptive software boost for feeble / human / low voices
                val boost = when {
                    maxPcm in 80..12000 -> (16000f / maxPcm).coerceIn(1.5f, 4.5f)
                    else -> 1.5f
                }
                val samples = FloatArray(count) { ((pcm[it] * boost) / 32768f).coerceIn(-0.95f, 0.95f) }
                stream.acceptWaveform(samples, SAMPLE_RATE)
                while (localSpotter.isReady(stream)) {
                    localSpotter.decode(stream)
                    val keyword = localSpotter.getResult(stream).keyword
                    if (keyword.isNotBlank()) {
                        Log.i(TAG, "Wake keyword recognized: $keyword")
                        localSpotter.reset(stream)
                        mainHandler.post { onWakePhrase(keyword) }
                        return
                    }
                }
            }
        } catch (error: Throwable) {
            if (!destroyed) Log.w(TAG, "Wake capture interrupted", error)
        } finally {
            listening = false
            synchronized(recorderLock) {
                if (audioRecord === recorder) audioRecord = null
            }
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
                recorder.release()
            }
            stream.release()
            if (!destroyed && isAppInForeground && isEnabled(this)) {
                val remaining = pausedUntilMs - System.currentTimeMillis()
                if (remaining <= 0) {
                    mainHandler.postDelayed({ beginListening() }, RECORDER_RECOVERY_DELAY_MS)
                }
            }
        }
    }

    private fun onWakePhrase(keyword: String) {
        if (destroyed) return
        Log.i(TAG, "wake_phrase_detected keyword=$keyword")
        pauseFor(DEFAULT_COMMAND_WINDOW_MS)
        publish("Hey iTantra heard · opening voice assistant")
        mainHandler.post {
            RescueRuntime.model(application).beginHandsFreeCommand()
        }
        val power = getSystemService(PowerManager::class.java)
        power.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "$packageName:hey-itantra-command",
        ).acquire(10_000L)
        val launch = Intent(this, MainActivity::class.java).apply {
            action = ACTION_CAPTURE_COMMAND
            putExtra(EXTRA_FROM_WAKE_WORD, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { startActivity(launch) }
            .onFailure { Log.e(TAG, "Could not open command assistant", it) }
    }

    private fun pauseFor(delayMs: Long) {
        pausedUntilMs = maxOf(pausedUntilMs, System.currentTimeMillis() + delayMs.coerceAtLeast(0L))
        listening = false
        mainHandler.removeCallbacksAndMessages(null)
        stopRecorder()
        publish("Voice assistant is handling your command")
        if (isAppInForeground && isEnabled(this)) {
            mainHandler.postDelayed({ beginListening() }, delayMs.coerceAtLeast(0L))
        }
    }

    private fun resumeAfter(delayMs: Long) {
        pausedUntilMs = System.currentTimeMillis() + delayMs.coerceAtLeast(0L)
        listening = false
        mainHandler.removeCallbacksAndMessages(null)
        stopRecorder()
        publish(if (delayMs > 0) "Wake listener resuming" else "Listening for Hey iTantra")
        if (isAppInForeground && isEnabled(this)) {
            mainHandler.postDelayed({ beginListening() }, delayMs.coerceAtLeast(0L))
        }
    }

    private fun stopRecorder() {
        val recorder = synchronized(recorderLock) {
            val r = audioRecord
            audioRecord = null
            r
        }
        val capture = captureThread
        captureThread = null
        runCatching {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        }
        if (capture != null && capture !== Thread.currentThread()) {
            runCatching { capture.join(250L) }
        }
        runCatching { recorder?.release() }
    }

    private fun publish(detail: String) {
        preferences(this).edit().putString(KEY_DETAIL, detail).apply()
        sendBroadcast(Intent(ACTION_STATUS_CHANGED).setPackage(packageName).putExtra(EXTRA_DETAIL, detail))
    }

    private fun notification(detail: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("iTantra")
            .setContentText(detail)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Hey iTantra hands-free",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Silent offline voice assistant listener"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        const val ACTION_CAPTURE_COMMAND = "org.itantra.app.action.CAPTURE_HANDS_FREE_COMMAND"
        const val ACTION_STATUS_CHANGED = "org.itantra.app.action.HANDS_FREE_STATUS_CHANGED"
        const val EXTRA_DETAIL = "hands_free_detail"
        const val EXTRA_FROM_WAKE_WORD = "from_wake_word"

        const val ACTION_APP_FOREGROUND = "org.itantra.app.action.APP_FOREGROUND"
        const val ACTION_APP_BACKGROUND = "org.itantra.app.action.APP_BACKGROUND"

        private const val ACTION_START = "org.itantra.app.action.START_HANDS_FREE"
        private const val ACTION_STOP = "org.itantra.app.action.STOP_HANDS_FREE"
        private const val ACTION_PAUSE = "org.itantra.app.action.PAUSE_HANDS_FREE"
        private const val ACTION_RESUME = "org.itantra.app.action.RESUME_HANDS_FREE"
        private const val EXTRA_DELAY_MS = "delay_ms"
        // Keep the original preference file so upgrades preserve the user's toggle.
        private const val PREFS = "itantra-hands-free"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_DETAIL = "detail"
        private const val MODEL_DIRECTORY = "sherpa-onnx-kws-hey-itantra"
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 1_600
        private const val CHANNEL_ID = "hey_itantra_wake"
        private const val NOTIFICATION_ID = 2_620
        private const val DEFAULT_COMMAND_WINDOW_MS = 45_000L
        private const val RECORDER_RECOVERY_DELAY_MS = 1_000L
        private const val TAG = "HeyITantraService"

        @Volatile private var instance: HeyITantraService? = null

        fun onAppForeground(context: Context) {
            if (!isEnabled(context)) return
            val inst = instance
            if (inst != null) {
                inst.handleAppForeground()
            } else {
                start(context, ACTION_APP_FOREGROUND)
            }
        }

        fun onAppBackground(context: Context) {
            if (!isEnabled(context)) return
            val inst = instance
            inst?.handleAppBackground()
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            preferences(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
            if (enabled) {
                start(context, ACTION_START)
            } else {
                val inst = instance
                inst?.handleAppBackground()
                inst?.stopSelf()
                runCatching {
                    context.stopService(Intent(context, HeyITantraService::class.java))
                }
                preferences(context).edit()
                    .putString(KEY_DETAIL, "Hands-free mode is off")
                    .apply()
                context.sendBroadcast(
                    Intent(ACTION_STATUS_CHANGED)
                        .setPackage(context.packageName)
                        .putExtra(EXTRA_DETAIL, "Hands-free mode is off")
                )
            }
        }

        fun restoreIfEnabled(context: Context) {
            if (isEnabled(context)) start(context, ACTION_START)
        }

        fun isEnabled(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, true)

        fun detail(context: Context): String = preferences(context).getString(
            KEY_DETAIL,
            if (isEnabled(context)) "Preparing the offline wake phrase" else "Hands-free mode is off",
        ) ?: "Hands-free mode is off"

        fun pause(context: Context, delayMs: Long = DEFAULT_COMMAND_WINDOW_MS) {
            if (isEnabled(context)) {
                instance?.pauseFor(delayMs) ?: start(context, ACTION_PAUSE, delayMs)
            }
        }

        fun resume(context: Context, delayMs: Long = 0L) {
            if (isEnabled(context)) {
                instance?.resumeAfter(delayMs) ?: start(context, ACTION_RESUME, delayMs)
            }
        }

        private fun start(context: Context, action: String, delayMs: Long? = null) {
            if (!isEnabled(context)) return
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "Cannot start HeyITantraService: RECORD_AUDIO not granted yet")
                return
            }
            val intent = Intent(context, HeyITantraService::class.java).setAction(action)
            delayMs?.let { intent.putExtra(EXTRA_DELAY_MS, it) }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.e(TAG, "Could not dispatch $action to HeyITantraService", it) }
        }

        private fun preferences(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}
