package com.qingning.carmusic.playback

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 播放音效的真实 DSP 实现：挂在 ExoPlayer 的 AudioSink 上，直接处理解码后的 PCM。
 *
 * 用的都是公开、通用的算法，不依赖设备厂商的效果器（车机/平板的系统 Equalizer 频段少、各家实现还不一致）：
 *  1. 参数均衡：RBJ Audio EQ Cookbook（W3C 收录的公开 biquad 公式，https://www.w3.org/TR/audio-eq-cookbook/）
 *     低架 85Hz + 峰值 250Hz / 1kHz / 3.5kHz + 高架 9kHz，共 5 个 biquad 串联；
 *  2. 立体声联动的前馈压缩器（阈值 / 比率 / 软膝 6dB / attack-release，教科书标准结构），
 *     压缩后按预设补回一点 makeup 增益，防止 EQ 提升把声音顶爆；
 *  3. M/S 立体声展宽：M=(L+R)/2、S=(L-R)/2，S 乘 (1+width)，仅立体声生效；
 *  4. 软限幅（0.9 以上用 tanh 压到 ±1.0），杜绝削波爆音。
 *
 * 约定：
 *  - 只处理 PCM 16bit / float、单声道或立体声；其它格式（多声道等）原样透传；
 *  - 预设切换在音频线程里做 10ms 双链交叉淡化，避免咔哒声；
 *  - flush（seek / 换曲）只重置滤波器与包络状态，不丢当前预设。
 */
internal data class FxParams(
    /** 低架 85Hz 增益 dB */
    val bass: Float,
    /** 峰值 250Hz 增益 dB */
    val lowMid: Float,
    /** 峰值 1kHz 增益 dB */
    val mid: Float,
    /** 峰值 3.5kHz 增益 dB */
    val presence: Float,
    /** 高架 9kHz 增益 dB */
    val treble: Float,
    /** M/S 展宽量 0..0.5 */
    val width: Float,
    /** 压缩器阈值 dBFS */
    val thresholdDb: Float,
    /** 压缩比 */
    val ratio: Float,
    /** 启动时间 ms */
    val attackMs: Float,
    /** 释放时间 ms */
    val releaseMs: Float,
    /** 压缩后补偿增益 dB */
    val makeupDb: Float,
)

internal fun FxPreset.params(): FxParams? = when (this) {
    FxPreset.Off -> null
    FxPreset.Pop -> FxParams(2.5f, -0.5f, 1.2f, 1.8f, 2.5f, 0.10f, -8f, 2.5f, 15f, 150f, 1.5f)
    FxPreset.Rock -> FxParams(4.5f, -1.0f, 1.0f, 2.5f, 3.0f, 0.18f, -9f, 4f, 10f, 120f, 3.0f)
    FxPreset.Vocal -> FxParams(-3.0f, -1.0f, 2.5f, 3.0f, 1.0f, 0.0f, -10f, 3f, 12f, 140f, 2.5f)
    FxPreset.Bass -> FxParams(7.0f, 2.0f, -0.5f, 0.0f, 0.5f, 0.08f, -10f, 6f, 25f, 180f, 4.0f)
}

/** RBJ biquad，转置直接 II 型（Transposed Direct Form II），内部双精度 */
internal class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    private fun set(n0: Double, n1: Double, n2: Double, d0: Double, d1: Double, d2: Double) {
        b0 = n0 / d0
        b1 = n1 / d0
        b2 = n2 / d0
        a1 = d1 / d0
        a2 = d2 / d0
    }

    /** 峰值均衡（peakingEQ）：公式来自 RBJ Audio EQ Cookbook */
    fun setPeaking(fs: Int, f0: Double, q: Double, gainDb: Double) {
        val f = f0.coerceAtMost(fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * Math.PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / (2.0 * q)
        set(
            1 + alpha * a, -2 * cw, 1 - alpha * a,
            1 + alpha / a, -2 * cw, 1 - alpha / a,
        )
    }

    /** 低架（lowShelf）：S 为搁架斜率（1 最陡） */
    fun setLowShelf(fs: Int, f0: Double, s: Double, gainDb: Double) {
        val f = f0.coerceAtMost(fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * Math.PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / 2.0 * sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
        val sa = 2.0 * sqrt(a) * alpha
        set(
            a * ((a + 1) - (a - 1) * cw + sa),
            2 * a * ((a - 1) - (a + 1) * cw),
            a * ((a + 1) - (a - 1) * cw - sa),
            (a + 1) + (a - 1) * cw + sa,
            -2 * ((a - 1) + (a + 1) * cw),
            (a + 1) + (a - 1) * cw - sa,
        )
    }

    /** 高架（highShelf） */
    fun setHighShelf(fs: Int, f0: Double, s: Double, gainDb: Double) {
        val f = f0.coerceAtMost(fs * 0.45)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * Math.PI * f / fs
        val cw = cos(w0)
        val alpha = sin(w0) / 2.0 * sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
        val sa = 2.0 * sqrt(a) * alpha
        set(
            a * ((a + 1) + (a - 1) * cw + sa),
            -2 * a * ((a - 1) + (a + 1) * cw),
            a * ((a + 1) + (a - 1) * cw - sa),
            (a + 1) - (a - 1) * cw + sa,
            2 * ((a - 1) - (a + 1) * cw),
            (a + 1) - (a - 1) * cw - sa,
        )
    }
}

/** 一条完整的处理链（一套滤波器状态 + 压缩包络）。切换预设时新旧两条链并行 10ms 交叉淡化。 */
@OptIn(UnstableApi::class)
private class FxChain(fs: Int, private val ch: Int, val preset: FxPreset) {

    private val p: FxParams? = preset.params()
    private val fl: Array<Biquad>? = p?.let { buildFilters(fs, it) }
    private val fr: Array<Biquad>? = if (p != null && ch == 2) buildFilters(fs, p) else null

    private val attackCoef = p?.let { exp(-1.0 / (it.attackMs / 1000.0 * fs)) } ?: 1.0
    private val releaseCoef = p?.let { exp(-1.0 / (it.releaseMs / 1000.0 * fs)) } ?: 1.0
    private val makeup = p?.let { 10.0.pow(it.makeupDb / 20.0) } ?: 1.0
    private var envDb = 0.0

    var outL = 0f
        private set
    var outR = 0f
        private set

    fun reset() {
        fl?.forEach { it.reset() }
        fr?.forEach { it.reset() }
        envDb = 0.0
    }

    fun process(l: Float, r: Float) {
        val pp = p
        if (pp == null) {
            outL = l
            outR = r
            return
        }
        var xl = l.toDouble()
        var xr = r.toDouble()
        fl?.let { for (f in it) xl = f.process(xl) }
        fr?.let { for (f in it) xr = f.process(xr) }

        // 前馈压缩（立体声联动：两声道取同一增益，避免声像漂移）
        val peak = max(abs(xl), abs(xr))
        val db = if (peak > 1e-6) 20.0 * log10(peak) else -120.0
        val over = db - pp.thresholdDb
        val k = 6.0 // 软膝宽度 dB
        val slope = 1.0 - 1.0 / pp.ratio
        val target = when {
            over <= -k / 2 -> 0.0
            over >= k / 2 -> -over * slope
            else -> {
                val t = over + k / 2
                -slope * t * t / (2.0 * k)
            }
        }
        val coef = if (target < envDb) attackCoef else releaseCoef
        envDb = target + (envDb - target) * coef
        val g = 10.0.pow(envDb / 20.0) * makeup
        xl *= g
        xr *= g

        // M/S 立体声展宽
        if (pp.width > 0f && ch == 2) {
            val m = (xl + xr) * 0.5
            val s = (xl - xr) * 0.5 * (1.0 + pp.width)
            xl = m + s
            xr = m - s
        }

        outL = softClip(xl)
        outR = softClip(xr)
    }

    private fun buildFilters(fs: Int, pp: FxParams): Array<Biquad> {
        val list = Array(5) { Biquad() }
        list[0].setLowShelf(fs, 85.0, 0.7, pp.bass.toDouble())
        list[1].setPeaking(fs, 250.0, 1.0, pp.lowMid.toDouble())
        list[2].setPeaking(fs, 1000.0, 1.0, pp.mid.toDouble())
        list[3].setPeaking(fs, 3500.0, 1.1, pp.presence.toDouble())
        list[4].setHighShelf(fs, 9000.0, 0.7, pp.treble.toDouble())
        return list
    }

    /** 0.9 以内线性，以上用 tanh 软压到 ±1.0，再大也不削波 */
    private fun softClip(x: Double): Float {
        val a = abs(x)
        if (a <= 0.9) return x.toFloat()
        val y = 0.9 + 0.1 * tanh((a - 0.9) / 0.1)
        return (if (x < 0) -y else y).toFloat()
    }
}

@OptIn(UnstableApi::class)
class FxAudioProcessor : BaseAudioProcessor() {

    private var sampleRate = 0
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID
    private var processable = false
    private var cur: FxChain? = null
    private var prev: FxChain? = null
    private var rampPos = 0
    private var rampLen = 1

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        val encOk = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        processable = encOk && (channelCount == 1 || channelCount == 2) && sampleRate > 0
        cur = if (processable) FxChain(sampleRate, channelCount, SoundEffects.audioPreset) else null
        prev = null
        rampPos = 0
        rampLen = (sampleRate / 100).coerceAtLeast(1) // 10ms 交叉淡化
        Log.i(TAG, "configure sr=$sampleRate ch=$channelCount enc=$encoding processable=$processable preset=${SoundEffects.audioPreset.name}")
        return inputAudioFormat
    }

    override fun onFlush() {
        cur?.reset()
        prev = null
        rampPos = 0
    }

    override fun onReset() {
        cur = null
        prev = null
        rampPos = 0
        processable = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size <= 0) return
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val out = replaceOutputBuffer(size)
        val c0 = cur
        if (!processable || c0 == null) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        // 预设变了：旧链接过来做 10ms 交叉淡化
        var c = c0
        if (SoundEffects.audioPreset != c.preset) {
            prev = c
            c = FxChain(sampleRate, channelCount, SoundEffects.audioPreset)
            cur = c
            rampPos = 0
            Log.i(TAG, "preset -> ${c.preset.name}")
        }
        var pv = prev
        val ch = channelCount
        val isFloat = encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = if (isFloat) ch * 4 else ch * 2
        val frames = size / frameBytes
        if (frames <= 0) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        for (i in 0 until frames) {
            val xl: Float
            val xr: Float
            if (isFloat) {
                xl = inputBuffer.float
                xr = if (ch == 2) inputBuffer.float else xl
            } else {
                xl = inputBuffer.short / 32768f
                xr = if (ch == 2) inputBuffer.short / 32768f else xl
            }

            c.process(xl, xr)
            var ol = c.outL
            var or = c.outR
            if (pv != null) {
                pv.process(xl, xr)
                val t = (rampPos.toFloat() / rampLen).coerceIn(0f, 1f)
                ol = pv.outL + (ol - pv.outL) * t
                or = pv.outR + (or - pv.outR) * t
                rampPos++
                if (rampPos >= rampLen) {
                    prev = null
                    pv = null
                }
            }

            if (isFloat) {
                out.putFloat(ol)
                if (ch == 2) out.putFloat(or)
            } else {
                out.putShort((ol.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                if (ch == 2) out.putShort((or.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
        }
        out.flip()
    }

    companion object {
        const val TAG = "FnFx"
    }
}
