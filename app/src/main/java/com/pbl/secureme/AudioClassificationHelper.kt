package com.pbl.secureme

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioRecord
import android.os.SystemClock
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifierResult
import com.google.mediapipe.tasks.audio.core.RunningMode
import com.google.mediapipe.tasks.components.containers.AudioData
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.ErrorListener
import com.google.mediapipe.tasks.core.OutputHandler
import java.util.Timer
import kotlin.concurrent.scheduleAtFixedRate

class AudioClassificationHelper(
    private val context: Context,
    private val listener: AudioClassificationListener
) {
    private var classifier: AudioClassifier? = null
    private var audioRecord: AudioRecord? = null
    private var timer: Timer? = null

    init {
        initClassifier()
    }

    private fun initClassifier() {
        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("yamnet.tflite")
                .build()

            val options = AudioClassifier.AudioClassifierOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.AUDIO_STREAM)
                // 1. Explicitly using PureResultListener with a single result argument
                .setResultListener(object : OutputHandler.PureResultListener<AudioClassifierResult> {
                    override fun run(resultBundle: AudioClassifierResult) {
                        // 2. Properly digging through MediaPipe's 3-layer nested lists
                        val classificationResults = resultBundle.classificationResults()
                        if (classificationResults.isNotEmpty()) {
                            val categories = classificationResults.first().classifications().firstOrNull()?.categories() ?: emptyList()
                            val topCategory = categories.maxByOrNull { it.score() }

                            // If the AI is more than 50% sure about the sound, alert the app
                            if (topCategory != null && topCategory.score() > 0.5f) {
                                listener.onResult(topCategory.categoryName(), topCategory.score())
                            }
                        }
                    }
                })
                // 3. Explicitly implementing the Core ErrorListener
                .setErrorListener(object : ErrorListener {
                    override fun onError(error: RuntimeException) {
                        error.message?.let { listener.onError(it) }
                    }
                })
                .build()

            classifier = AudioClassifier.createFromOptions(context, options)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @SuppressLint("MissingPermission")
    fun startListening() {
        if (classifier == null) return

        // MediaPipe creates an AudioRecord instance at 16kHz, required for YAMNet
        audioRecord = classifier?.createAudioRecord()
        audioRecord?.startRecording()

        timer = Timer()
        // Sample the microphone every 500 milliseconds
        timer?.scheduleAtFixedRate(0, 500) {
            audioRecord?.let { record ->
                val audioDataFormat = AudioData.AudioDataFormat.builder()
                    .setNumOfChannels(record.channelCount)
                    .setSampleRate(record.sampleRate.toFloat())
                    .build()

                val audioData = AudioData.create(audioDataFormat, record.sampleRate)
                audioData.load(record)

                classifier?.classifyAsync(audioData, SystemClock.uptimeMillis())
            }
        }
    }

    fun stopListening() {
        timer?.cancel()
        audioRecord?.stop()
        audioRecord?.release()
    }

    interface AudioClassificationListener {
        fun onResult(label: String, score: Float)
        fun onError(error: String) {}
    }
}