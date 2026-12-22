package com.midframe.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Plays the sound track and is the master clock: the picture follows the sound,
 * because small jumps in sound are far easier to notice than in the picture.
 */
class AudioPlayer private constructor(private val extractor: MediaExtractor, private val format: MediaFormat, private val loopUs: Long) {
    companion object {
        // Silence before the first sample, so the clock is running before the first frame is due.
        const val LEAD_MS = 600L

        fun open(context: Context, uri: Uri, loopUs: Long) =
            openTrack(context, uri, "audio/")?.let { (extractor, format) -> AudioPlayer(extractor, format, loopUs) }
    }

    @Volatile private var stopped = false
    @Volatile private var track: AudioTrack? = null
    private var rate = 0
    private var written = 0L  // samples per channel, without the lead
    private val stamp = AudioTimestamp()
    private lateinit var worker: Thread

    fun start() {
        worker = thread(name = "audio") {
            try {
                play()
            } catch (e: Exception) {
                if (!stopped) Log.e(TAG, "audio stopped", e)
            }
        }
    }

    /** System time minus video time in ns, or null while the sound is not running yet. */
    fun offsetNs(): Long? {
        val t = track ?: return null
        synchronized(stamp) {
            if (!t.getTimestamp(stamp) || stamp.framePosition <= 0) return null
            return stamp.nanoTime - stamp.framePosition * 1_000_000_000L / rate + LEAD_MS * 1_000_000L
        }
    }

    private fun play() {
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var offsetUs = 0L
            var bytesPerSample = 0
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
                val o = codec.dequeueOutputBuffer(info, 5000)
                if (o < 0) continue
                if (info.size > 0) {
                    val t = track ?: openTrack(codec.getOutputFormat(o)).also {
                        bytesPerSample = 2 * it.channelCount
                        it.play()
                        write(it, silence(rate * LEAD_MS / 1000, bytesPerSample))
                        track = it
                    }
                    val data = codec.getOutputBuffer(o)!!
                    data.position(info.offset).limit(info.offset + info.size)
                    // Fill gaps and cut overlaps (they appear where the file loops),
                    // so that sample number and video time never drift apart.
                    val gap = info.presentationTimeUs * rate / 1_000_000 - written
                    if (gap > rate / 50) {
                        write(t, silence(gap, bytesPerSample))
                        written += gap
                    } else if (gap < -rate / 50) {
                        data.position(minOf(data.limit().toLong(), data.position() - gap * bytesPerSample).toInt())
                    }
                    written += data.remaining() / bytesPerSample
                    write(t, data)
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally {
            codec.release()
            extractor.release()
        }
    }

    private fun openTrack(out: MediaFormat): AudioTrack {
        rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val mask = when (val n = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)) {
            1 -> AudioFormat.CHANNEL_OUT_MONO
            2 -> AudioFormat.CHANNEL_OUT_STEREO
            6 -> AudioFormat.CHANNEL_OUT_5POINT1
            else -> error("$n sound channels are not supported")
        }
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(mask).build())
            .setBufferSizeInBytes(2 * AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT))
            .build()
    }

    private fun silence(samples: Long, bytesPerSample: Int) = ByteBuffer.allocateDirect((samples * bytesPerSample).toInt())

    private fun write(t: AudioTrack, data: ByteBuffer) {
        while (data.hasRemaining() && !stopped) if (t.write(data, data.remaining(), AudioTrack.WRITE_BLOCKING) < 0) return
    }

    fun close() {
        stopped = true
        track?.pause()  // unblocks a waiting write
        track?.flush()
        if (::worker.isInitialized) worker.join()
        track?.release()
    }
}
