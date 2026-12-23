package com.midframe.app

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

fun openTrack(context: Context, uri: Uri, kind: String): Pair<MediaExtractor, MediaFormat>? {
    val extractor = MediaExtractor()
    extractor.setDataSource(context, uri, null)
    for (i in 0 until extractor.trackCount) {
        val format = extractor.getTrackFormat(i)
        if (format.getString(MediaFormat.KEY_MIME)!!.startsWith(kind)) {
            extractor.selectTrack(i)
            return extractor to format
        }
    }
    extractor.release()
    return null
}

private fun MediaFormat.isTurned() = containsKey(MediaFormat.KEY_ROTATION) && getInteger(MediaFormat.KEY_ROTATION) % 180 != 0

fun isWide(context: Context, uri: Uri): Boolean {
    val (extractor, format) = openTrack(context, uri, "video/") ?: return false
    extractor.release()
    return (format.getInteger(MediaFormat.KEY_WIDTH) > format.getInteger(MediaFormat.KEY_HEIGHT)) != format.isTurned()
}

/** Length of the longest track: sound and picture must loop at the same moment. */
fun loopLengthUs(context: Context, uri: Uri): Long = listOf("video/", "audio/").maxOf { kind ->
    openTrack(context, uri, kind)?.let { (extractor, format) ->
        extractor.release()
        if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
    } ?: 0L
}

/**
 * Decodes a video into an external texture, one frame at a time and without
 * dropping any: a frame is only released to the texture when the last was taken.
 */
class VideoDecoder(context: Context, uri: Uri, texture: Int, private val loopUs: Long = 0) {
    private val extractor: MediaExtractor
    private val codec: MediaCodec
    private val surfaceTexture = SurfaceTexture(texture)
    private val surface = Surface(surfaceTexture)
    private val callbacks = HandlerThread("frames").apply { start() }
    private val free = Semaphore(1)
    private val arrived = Semaphore(0)
    @Volatile private var stopped = false
    @Volatile private var failure: Exception? = null
    @Volatile private var sent = 0
    @Volatile private var ended = false
    private var taken = 0
    private val worker: Thread

    val width: Int
    val height: Int
    val mime: String
    var speed = ""
        private set

    init {
        val (ex, format) = openTrack(context, uri, "video/") ?: error("this file has no video track")
        extractor = ex
        mime = format.getString(MediaFormat.KEY_MIME)!!
        val turned = format.isTurned()
        val w = format.getInteger(MediaFormat.KEY_WIDTH)
        val h = format.getInteger(MediaFormat.KEY_HEIGHT)
        width = if (turned) h else w
        height = if (turned) w else h
        surfaceTexture.setOnFrameAvailableListener({ arrived.release() }, Handler(callbacks.looper))
        if (Build.VERSION.SDK_INT >= 31) format.setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 0)
        codec = startCodec(format)
        worker = thread(name = "video decoder") {
            try {
                decode()
            } catch (e: Exception) {
                if (!stopped) failure = e
            }
            ended = true
            arrived.release()
        }
    }

    /**
     * Asks for twice the video's own frame rate. At the normal rate some decoders deliver
     * so late that no time is left to generate. A decoder may refuse, then it runs without.
     */
    private fun startCodec(format: MediaFormat): MediaCodec {
        val fps = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) format.getNumber(MediaFormat.KEY_FRAME_RATE)!!.toFloat() else 0f
        if (fps > 0) {
            val fast = MediaFormat(format)
            fast.setFloat(MediaFormat.KEY_OPERATING_RATE, 2 * fps)
            fast.setInteger(MediaFormat.KEY_PRIORITY, 0)
            try {
                return tryCodec(fast).also { speed = "decoder asked for %.0f fps".format(2 * fps) }
            } catch (e: Exception) {
                Log.w(TAG, "the decoder refused a higher speed", e)
            }
        }
        speed = "decoder at its normal speed"
        return tryCodec(format)
    }

    private fun tryCodec(format: MediaFormat): MediaCodec {
        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, surface, null, 0)
            codec.start()
            return codec
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    /** Engine size with the short side at [shortSide], both sides even. */
    fun sizeFor(shortSide: Int): Pair<Int, Int> {
        fun other(long: Int, short: Int) = Math.round(long * shortSide / 2.0 / short).toInt() * 2
        return if (width >= height) other(width, height) to shortSide else shortSide to other(height, width)
    }

    private fun decode() {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var offsetUs = 0L
        while (!stopped) {
            while (!inputDone) {
                val i = codec.dequeueInputBuffer(0)
                if (i < 0) break
                val buffer = codec.getInputBuffer(i)!!
                var n = extractor.readSampleData(buffer, 0)
                if (n < 0 && loopUs > 0) {
                    offsetUs += loopUs
                    extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    n = extractor.readSampleData(buffer, 0)
                }
                if (n < 0) {
                    codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(i, 0, n, extractor.sampleTime + offsetUs, 0)
                    extractor.advance()
                }
            }
            val o = codec.dequeueOutputBuffer(info, 2000)
            if (o < 0) continue
            val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (last && info.size == 0) {
                codec.releaseOutputBuffer(o, false)
            } else {
                free.acquire()
                if (stopped) return
                sent++
                codec.releaseOutputBuffer(o, true)
            }
            if (last) return
        }
    }

    /** Puts the next frame in the texture. Returns its time in ns, or -1 at the end. GL thread only. */
    fun next(matrix: FloatArray): Long {
        while (true) {
            val got = arrived.tryAcquire(3, TimeUnit.SECONDS)
            failure?.let { throw it }
            if (ended && taken == sent) return -1
            check(got) { "the video decoder stopped responding" }
            if (taken < sent) break
        }
        surfaceTexture.updateTexImage()
        surfaceTexture.getTransformMatrix(matrix)
        taken++
        free.release()
        return surfaceTexture.timestamp
    }

    fun close() {
        stopped = true
        free.release()
        worker.join()
        codec.release()
        extractor.release()
        surface.release()
        surfaceTexture.release()
        callbacks.quitSafely()
    }
}
