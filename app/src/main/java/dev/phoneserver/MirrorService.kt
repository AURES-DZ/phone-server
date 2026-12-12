package dev.phoneserver

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.ArrayDeque

/**
 * MirrorCast: the phone's screen (and optionally its microphone or playback audio) as a live
 * stream the dashboard can show. One frame per request keeps it dependency-free and works in
 * every browser; the page asks for the next frame as soon as it painted the previous one.
 *
 * Android requires a MediaProjection consent for every session, and a foreground service with an
 * ongoing notification. "Quiet" hides the notification's text but cannot remove the notification
 * or the system's privacy indicator — that is an Android guarantee, not a setting.
 */
class MirrorService : Service() {
    companion object {
        @Volatile var instance: MirrorService? = null
            private set

        private const val CHANNEL_VISIBLE = "mirror_visible"
        private const val CHANNEL_QUIET = "mirror_quiet"
        private const val CHANNEL_ASK = "mirror_ask"
        private const val NOTIFICATION_ID = 3
        private const val CONSENT_ID = 4
        private const val ACTION_START = "dev.phoneserver.START_MIRROR"
        private const val ACTION_STOP = "dev.phoneserver.STOP_MIRROR"
        private const val EXTRA_RESULT = "resultCode"
        private const val EXTRA_DATA = "resultData"

        /** Ask the phone for the one-time screen-capture consent, through the activity or a notification. */
        fun requestConsent(context: Context): JSONObject {
            val live = instance
            if (live != null && live.status().optBoolean("running")) {
                return JSONObject().put("ok", true).put("alreadyRunning", true)
                    .put("message", "MirrorCast is already streaming")
            }
            val prompt = Intent(context, MirrorConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // A background app may only open an activity with the overlay permission; otherwise the
            // phone would silently ignore the start. Fall back to a notification the user taps.
            if (Settings.canDrawOverlays(context)) {
                val opened = runCatching { context.startActivity(prompt) }.isSuccess
                if (opened) return JSONObject().put("ok", true).put("direct", true)
                    .put("message", "Allow screen capture on the phone; Android asks every session")
            }
            return runCatching {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel(CHANNEL_ASK, "Allow screen sharing", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Phone Server asks before it can stream this screen"
                })
                val open = PendingIntent.getActivity(context, 10, prompt,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val notification = Notification.Builder(context, CHANNEL_ASK)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Allow screen sharing")
                    .setContentText("Tap to let Phone Server stream this screen. Android asks every time.")
                    .setContentIntent(open).setAutoCancel(true).build()
                if (!nm.areNotificationsEnabled()) {
                    return JSONObject().put("ok", false)
                        .put("error", "Allow notifications for Phone Server, then press Start again.")
                }
                nm.notify(CONSENT_ID, notification)
                JSONObject().put("ok", true).put("direct", false)
                    .put("message", "A notification is on the phone: tap it and allow screen capture")
            }.getOrElse {
                JSONObject().put("ok", false).put("error", "This phone could not show the screen-capture prompt: ${it.message}")
            }
        }

        /** Called by [MirrorConsentActivity] with the projection token Android just issued. */
        fun launch(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, MirrorService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_RESULT, resultCode).putExtra(EXTRA_DATA, data)
            runCatching { context.startForegroundService(intent) }
                .onFailure { rememberError(context, "Android did not let the screen-capture service start: ${it.message}") }
        }

        fun stop(context: Context) {
            // stopService (not startService) is allowed from the background and runs onDestroy,
            // which releases the projection, audio and the notification.
            context.stopService(Intent(context, MirrorService::class.java))
        }

        fun rememberError(context: Context, message: String?) {
            MirrorSettings(context).lastError = message
        }
    }

    private lateinit var settings: MirrorSettings
    @Volatile private var options = MirrorCore.Options()
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null
    private var frameThread: HandlerThread? = null
    private var frameHandler: Handler? = null

    @Volatile private var running = false
    @Volatile private var closing = false
    private var startedAt = 0L
    private var error: String? = null
    private var audioError: String? = null

    private val frameLock = Object()
    private var frame: ByteArray? = null
    private var frameSeq = 0L
    private var lastFrameAt = 0L
    private var measuredFps = 0
    private var fpsWindowStart = 0L
    private var fpsFrames = 0
    private var width = 0
    private var height = 0

    private val audioLock = Object()
    private val audioChunks = ArrayDeque<Pair<Long, ByteArray>>()
    private var audioSeq = 0L

    /** New each session: frame and audio requests must present it, and stop revokes it. */
    @Volatile private var token: String = ""

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        settings = MirrorSettings(this)
        options = settings.options()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_VISIBLE, "MirrorCast", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null); enableVibration(false)
            description = "Screen mirroring is active"
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_QUIET, "MirrorCast (quiet)", NotificationManager.IMPORTANCE_MIN).apply {
            setSound(null, null); enableVibration(false); setShowBadge(false)
            description = "A screen stream is active; the notification hides its details"
        })
        frameThread = HandlerThread("mirror-frames").also { it.start() }
        frameHandler = Handler(frameThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMirror()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START) {
            // Restarted by the system without a consent token: stop rather than pretend to stream.
            stopSelf()
            return START_NOT_STICKY
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
        if (data == null) {
            rememberError(this, "Android did not return the screen-capture permission. Start MirrorCast again.")
            stopSelf()
            return START_NOT_STICKY
        }
        options = settings.options()
        if (!startForegroundWithType()) return START_NOT_STICKY
        startProjection(resultCode, data)
        return START_NOT_STICKY
    }

    private fun startForegroundWithType(): Boolean {
        val micWanted = options.audio == "mic" &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val type = if (Build.VERSION.SDK_INT >= 29) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                if (micWanted) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        } else 0
        try {
            if (type != 0) startForeground(NOTIFICATION_ID, notification("Starting screen capture…"), type)
            else startForeground(NOTIFICATION_ID, notification("Starting screen capture…"))
            return true
        } catch (e: Exception) {
            rememberError(this, "Android refused the screen-capture service: ${e.message}")
            stopSelf()
            return false
        }
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        val manager = getSystemService(MediaProjectionManager::class.java)
        projection = try {
            manager.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            rememberError(this, "The screen-capture permission expired. Press Start again. (${e.message})")
            stopSelf()
            return
        }
        if (projection == null) {
            rememberError(this, "Android did not start screen capture. Press Start again.")
            stopSelf()
            return
        }
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                // The user pressed Android's stop button or revoked the capture.
                if (running) stopMirror()
            }
        }, Handler(mainLooper))
        error = null
        audioError = null
        settings.lastError = null
        token = MirrorCore.newToken(ByteArray(16).also(SecureRandom()::nextBytes))
        startedAt = SystemClock.elapsedRealtime()
        running = true
        instance = this
        createDisplay()
        startAudio()
        notifyState(describeState())
    }

    /** Builds (or rebuilds, after a quality change) the virtual display at the requested tier. */
    private fun createDisplay() {
        releaseDisplay()
        val projection = projection ?: return
        val metrics = resources.displayMetrics
        val screen = if (Build.VERSION.SDK_INT >= 30) {
            val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else metrics.widthPixels to metrics.heightPixels
        val (w, h) = MirrorCore.targetSize(screen.first, screen.second, options.tier)
        val imageReader = try {
            ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        } catch (e: Exception) {
            error = "This phone refused a ${w}×$h capture surface: ${e.message}"
            notifyState(error!!)
            return
        }
        reader = imageReader
        width = w
        height = h
        imageReader.setOnImageAvailableListener({ r -> onFrame(r) }, frameHandler)
        display = try {
            projection.createVirtualDisplay("Phone Server MirrorCast", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader.surface, null, frameHandler)
        } catch (e: Exception) {
            error = "Screen capture could not start: ${e.message}"
            notifyState(error!!)
            null
        }
    }

    private fun releaseDisplay() {
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
    }

    private fun onFrame(source: ImageReader) {
        val image: Image = try {
            source.acquireLatestImage() ?: return
        } catch (_: Exception) {
            return
        }
        try {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            val gap = 1000L / options.fps.coerceAtLeast(1)
            if (lastFrameAt != 0L && now - lastFrameAt < gap) return
            val jpeg = jpegFrom(image, options.jpeg) ?: return
            lastFrameAt = now
            synchronized(frameLock) {
                frame = jpeg
                frameSeq++
                fpsFrames++
                if (fpsWindowStart == 0L) fpsWindowStart = now
                if (now - fpsWindowStart >= 1000L) {
                    measuredFps = (fpsFrames * 1000L / (now - fpsWindowStart)).toInt()
                    fpsFrames = 0
                    fpsWindowStart = now
                }
                frameLock.notifyAll()
            }
        } finally {
            image.close()
        }
    }

    private fun jpegFrom(image: Image, quality: Int): ByteArray? {
        val plane = image.planes.firstOrNull() ?: return null
        var padded: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            val rowPadding = plane.rowStride - plane.pixelStride * image.width
            padded = Bitmap.createBitmap(image.width + rowPadding / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            cropped = if (rowPadding == 0) padded else Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            val out = ByteArrayOutputStream(128 * 1024)
            if (!cropped.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
            return out.toByteArray()
        } catch (_: Exception) {
            return null
        } finally {
            if (cropped !== padded) runCatching { cropped?.recycle() }
            runCatching { padded?.recycle() }
        }
    }

    /** The newest frame, or null when the caller is already up to date. */
    fun nextFrame(after: Long): Pair<Long, ByteArray>? = synchronized(frameLock) {
        if (running && frameSeq == after) runCatching { frameLock.wait(900) }
        val f = frame
        if (f == null || frameSeq == after) null else frameSeq to f
    }

    /** PCM audio after [after], or null when there is nothing new yet. */
    fun nextAudio(after: Long): Triple<Long, Int, ByteArray>? {
        fun collect(): Triple<Long, Int, ByteArray>? = synchronized(audioLock) {
            var last = after
            val out = ByteArrayOutputStream()
            for ((seq, bytes) in audioChunks) if (seq > after) {
                out.write(bytes); last = seq
            }
            if (out.size() == 0) null else Triple(last, options.sampleRate, out.toByteArray())
        }
        collect()?.let { return it }
        runCatching { synchronized(audioLock) { audioLock.wait(250) } }
        return collect()
    }

    @Suppress("MissingPermission")
    private fun startAudio() {
        stopAudio()
        if (options.audio == "off") return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioError = "Microphone permission is not granted. Allow it in Android Settings → Apps → Phone Server → Permissions."
            return
        }
        val rate = options.sampleRate
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) {
            audioError = "This phone cannot record ${rate / 1000} kHz mono audio."
            return
        }
        val builder = AudioRecord.Builder()
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(min, rate / 5 * 2))
        if (options.audio == "internal") {
            val live = projection
            if (live == null) {
                audioError = "Internal audio needs an active screen capture."
                return
            }
            builder.setAudioPlaybackCaptureConfig(
                AudioPlaybackCaptureConfiguration.Builder(live)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build(),
            )
        } else {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                audioError = "Microphone permission is not granted. Allow it in Android Settings → Apps → Phone Server → Permissions."
                return
            }
            builder.setAudioSource(MediaRecorder.AudioSource.MIC)
        }
        val record = try {
            builder.build()
        } catch (e: Exception) {
            audioError = if (options.audio == "internal")
                "This app does not allow its audio to be captured, or the phone refused it. Try the microphone." else
                "The microphone could not start: ${e.message}"
            return
        }
        try {
            record.startRecording()
        } catch (e: Exception) {
            audioError = "Audio capture failed: ${e.message}"
            runCatching { record.release() }
            return
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            audioError = "The phone did not start audio capture."
            runCatching { record.release() }
            return
        }
        audioRecord = record
        audioError = null
        audioThread = Thread({ readAudio(record, rate) }, "mirror-audio").apply { isDaemon = true; start() }
    }

    private fun readAudio(record: AudioRecord, rate: Int) {
        val samples = ShortArray(maxOf(160, rate / 50))
        val bytes = ByteArray(samples.size * 2)
        while (running && !closing) {
            val n = try {
                record.read(samples, 0, samples.size)
            } catch (_: Exception) {
                break
            }
            if (n <= 0) continue
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buffer.asShortBuffer().put(samples, 0, n)
            val chunk = bytes.copyOf(n * 2)
            synchronized(audioLock) {
                audioChunks.addLast(++audioSeq to chunk)
                while (audioChunks.size > 50) audioChunks.removeFirst()
                audioLock.notifyAll()
            }
        }
    }

    private fun stopAudio() {
        val record = audioRecord
        audioRecord = null
        runCatching { record?.stop() }
        runCatching { record?.release() }
        audioThread?.let { t -> runCatching { t.join(400) } }
        audioThread = null
        synchronized(audioLock) { audioChunks.clear() }
    }

    /** Applies new choices while streaming; restarts only what really changed. */
    fun apply(newOptions: MirrorCore.Options) {
        val clean = newOptions.sanitized()
        val previous = options
        options = clean
        settings.save(clean)
        if (!running) return
        if (clean.tier != previous.tier) createDisplay()
        val audioChanged = clean.audio != previous.audio || clean.sampleRate != previous.sampleRate
        if (audioChanged) startAudio()
        notifyState(describeState())
    }

    fun stopMirror() {
        if (closing) return
        closing = true
        running = false
        synchronized(frameLock) { frameLock.notifyAll() }
        synchronized(audioLock) { audioLock.notifyAll() }
        releaseDisplay()
        stopAudio()
        runCatching { projection?.stop() }
        projection = null
        frame = null
        token = ""
        if (instance === this) instance = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        closing = true
        synchronized(frameLock) { frameLock.notifyAll() }
        synchronized(audioLock) { audioLock.notifyAll() }
        releaseDisplay()
        stopAudio()
        runCatching { projection?.stop() }
        projection = null
        if (instance === this) instance = null
        frameThread?.quitSafely()
        frameThread = null
        frameHandler = null
        super.onDestroy()
    }

    fun status(): JSONObject = JSONObject()
        .put("running", running)
        .put("token", if (running && token.isNotEmpty()) token else JSONObject.NULL)
        .put("tier", options.tier).put("fps", options.fps).put("jpeg", options.jpeg)
        .put("audio", options.audio).put("sampleRate", options.sampleRate)
        .put("notification", options.notification)
        .put("width", width).put("height", height)
        .put("measuredFps", measuredFps)
        .put("startedAt", startedAt)
        .put("error", error ?: JSONObject.NULL)
        .put("audioError", audioError ?: JSONObject.NULL)

    fun screenshot(): ByteArray? = synchronized(frameLock) { frame }

    private fun describeState(): String =
        if (options.notification == "quiet") "A screen stream is active" else
            "Sharing this screen · ${width}×${height} · ${options.fps} fps" +
                if (options.audio != "off") " · audio on" else ""

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, MirrorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val channel = if (options.notification == "quiet") CHANNEL_QUIET else CHANNEL_VISIBLE
        return Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (options.notification == "quiet") "Phone Server" else "Phone Server MirrorCast")
            .setContentText(text).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(if (options.notification == "quiet") Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "Stop MirrorCast", stop).build()).build()
    }

    private fun notifyState(text: String) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text)) }
    }
}
