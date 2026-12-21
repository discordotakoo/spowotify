/*
 * Spowotify - an open music player framework.
 * Copyright (C) 2026 Spowotify contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spowotify and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spowotify is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 */
package com.music.spotui.karaoke

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer

/**
 * Separates the vocal from one 44.1 kHz chunk with the UVR-MDX-NET 9482 model (Ultimate Vocal Remover,
 * MIT licence) on ONNX Runtime.
 *
 * MDX-Net takes the mix's spectrogram as four channels (left and right, real and imaginary) and returns
 * the vocal's. [separate] does the transform with [MdxStft], runs the model and turns the answer back
 * into audio. One chunk is [MdxStft.CHUNK] frames (about 5.9 s), of which [MdxStft.TRIM] frames on each
 * side are context. Not thread-safe; one instance per worker thread.
 */
class MdxSeparator(modelPath: String, threads: Int) : Closeable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelPath,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.coerceIn(1, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        },
    )
    private val inputName = session.inputNames.first()
    private val stft = MdxStft()
    private val spec = FloatArray(4 * MdxStft.DIM_F * MdxStft.DIM_T)
    private val shape = longArrayOf(1, 4, MdxStft.DIM_F.toLong(), MdxStft.DIM_T.toLong())

    /** Writes the vocal of the chunk [left]/[right] into [vocalLeft]/[vocalRight], all [MdxStft.CHUNK] frames long. */
    fun separate(left: FloatArray, right: FloatArray, vocalLeft: FloatArray, vocalRight: FloatArray) {
        stft.forward(left, right, spec)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(spec), shape).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                val out = (result.get(0) as OnnxTensor).floatBuffer
                out.rewind()
                out.get(spec, 0, minOf(spec.size, out.remaining()))
            }
        }
        stft.inverse(spec, vocalLeft, vocalRight)
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        /** UVR's level correction for this model's vocal before it is taken from the mix. */
        const val COMPENSATE = 1.035f
    }
}
