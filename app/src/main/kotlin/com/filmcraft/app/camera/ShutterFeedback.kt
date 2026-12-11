package com.filmcraft.app.camera

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaActionSound
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton

enum class ShutterSound { CLASSIC, SYSTEM, OFF }

/**
 * Shutter sound and haptics.
 *
 * Sound rules: silent/vibrate ringer mode mutes it, except where the platform says a shutter
 * sound is mandatory (MediaActionSound.mustPlayShutterSound(), e.g. Japan and Korea) — then the
 * system shutter sound always plays, whatever the setting, because that is the sound the rule
 * recognises. Haptics use touch attributes, so the system "touch feedback" setting applies.
 */
@Singleton
class ShutterFeedback @Inject constructor(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator? =
        if (android.os.Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    private val system by lazy { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }
    private var track: AudioTrack? = null

    /** Prepares sounds off the main thread (synthesis + static track ~ a few ms). */
    fun prepare() {
        runCatching { system }
        if (track != null) return
        runCatching {
            val pcm = ShutterSoundSynth.pcm()
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(ShutterSoundSynth.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
            t.write(pcm, 0, pcm.size)
            track = t
        }.onFailure { Log.w(TAG, "shutter sound unavailable: ${it.message}") }
    }

    /** Finger down on the shutter: a light tick. */
    fun pressed(haptics: Boolean) {
        if (!haptics) return
        vibrate(
            primitives = listOf(VibrationEffect.Composition.PRIMITIVE_TICK to 0.5f to 0),
            fallback = VibrationEffect.EFFECT_TICK,
        )
    }

    /** The photo is taken: click + soft second tap (in step with the sound's second click). */
    fun fired(sound: ShutterSound, haptics: Boolean) {
        if (haptics) {
            vibrate(
                primitives = listOf(
                    VibrationEffect.Composition.PRIMITIVE_CLICK to 1.0f to 0,
                    VibrationEffect.Composition.PRIMITIVE_TICK to 0.6f to ShutterSoundSynth.SECOND_CLICK_MS.toInt(),
                ),
                fallback = VibrationEffect.EFFECT_HEAVY_CLICK,
            )
        }
        // Before Android 13 the platform cannot say; regions that require a sound enforce it in the system.
        val mandatory = android.os.Build.VERSION.SDK_INT >= 33 && runCatching { MediaActionSound.mustPlayShutterSound() }.getOrDefault(false)
        val silent = audio?.ringerMode != AudioManager.RINGER_MODE_NORMAL
        when {
            mandatory -> runCatching { system.play(MediaActionSound.SHUTTER_CLICK) }
            silent || sound == ShutterSound.OFF -> Unit
            sound == ShutterSound.SYSTEM -> runCatching { system.play(MediaActionSound.SHUTTER_CLICK) }
            else -> track?.let { t ->
                runCatching { t.stop(); t.reloadStaticData(); t.play() }
            } ?: runCatching { system.play(MediaActionSound.SHUTTER_CLICK) }
        }
    }

    @android.annotation.SuppressLint("WrongConstant") // ids come from VibrationEffect.Composition constants above
    private fun vibrate(primitives: List<Pair<Pair<Int, Float>, Int>>, fallback: Int) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val ids = primitives.map { it.first.first }.toIntArray()
        val effect = if (v.areAllPrimitivesSupported(*ids)) {
            VibrationEffect.startComposition().apply {
                primitives.forEach { (p, delay) -> addPrimitive(p.first, p.second, delay) }
            }.compose()
        } else VibrationEffect.createPredefined(fallback)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            else v.vibrate(effect)
        }
    }

    fun release() {
        runCatching { track?.release() }; track = null
    }

    companion object { private const val TAG = "ShutterFeedback" }
}
