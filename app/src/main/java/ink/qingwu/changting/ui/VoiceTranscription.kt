package ink.qingwu.changting.ui

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

private suspend fun decodeVoice(input: File, output: File): Int = withContext(Dispatchers.IO) {
    val source = MediaExtractor()
    try {
        source.setDataSource(input.path)
        source.selectTrack(0)
        val format = source.getTrackFormat(0)
        require(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1)
        val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var done = false
            output.outputStream().use { out ->
                while (true) {
                    coroutineContext.ensureActive()
                    val index = if (done) -1 else codec.dequeueInputBuffer(10000)
                    if (index >= 0) {
                        val count = source.readSampleData(requireNotNull(codec.getInputBuffer(index)), 0)
                        done = count < 0
                        codec.queueInputBuffer(index, 0, maxOf(0, count), maxOf(0L, source.sampleTime),
                            if (done) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!done) source.advance()
                    }
                    val buffer = codec.dequeueOutputBuffer(info, 10000)
                    if (buffer >= 0) {
                        if (info.size > 0) {
                            val bytes = ByteArray(info.size)
                            requireNotNull(codec.getOutputBuffer(buffer)).get(bytes)
                            out.write(bytes)
                        }
                        codec.releaseOutputBuffer(buffer, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } finally { codec.release() }
    } finally { source.release() }
}

@RequiresApi(33)
internal suspend fun transcribe(context: Context, file: File): String? {
    val pcm = File.createTempFile("speech-", ".pcm", context.cacheDir)
    try {
        val rate = decodeVoice(file, pcm)
        val result = CompletableDeferred<String?>()
        ParcelFileDescriptor.open(pcm, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            val speech = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            try {
                speech.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) { result.complete(null) }
                    override fun onResults(results: Bundle?) {
                        result.complete(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                speech.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, fd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate)
                })
                return result.await()
            } finally { speech.destroy() }
        }
    } finally { pcm.delete() }
}
