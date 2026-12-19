/*
 * This file is part of LiquidBounce (https://github.com/CCBlueX/LiquidBounce)
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */
package net.ccbluex.liquidbounce.deeplearn.native

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin inference engine for the small MLP models used by the rotation system.
 *
 * Replaces DJL/PyTorch on platforms where the native engine library
 * (libdjl_torch.so) is not available. The bundled .params files store a
 * simple Dense -> BatchNorm -> ReLU MLP which is trivial to evaluate in Kotlin.
 *
 * Binary layout of a DJL .params file (reverse engineered, "tf" encoder):
 *
 *   array (repeated):
 *     00 50 01 00                     marker
 *     u8  nameLength
 *     name (nameLength bytes)
 *     ... "NDAR\\0" ... "DENSE\\0" ... "FLOAT32\\0"
 *     3-byte big-endian ndim
 *     ndim * 8-byte big-endian dimension
 *     int32 flags
 *     ndim * "00 3f"
 *     0x3c
 *     int32 big-endian dataLength (bytes)
 *     dataLength bytes of little-endian float32 data
 */
class NativeMlpModel private constructor(
    private val denseLayers: List<Dense>,
    private val normLayers: List<BatchNorm>
) {

    private data class Dense(
        val weight: FloatArray, // [out, in] row-major
        val bias: FloatArray,   // [out]
        val out: Int,
        val input: Int
    )

    private data class BatchNorm(
        val gamma: FloatArray,
        val beta: FloatArray,
        val runningMean: FloatArray,
        val runningVar: FloatArray
    )

    /**
     * Runs the network: Dense -> BatchNorm -> ReLU per hidden layer,
     * final Dense without activation. Returns the raw output (X, Y).
     */
    fun predict(input: FloatArray): FloatArray {
        var current = input

        for (i in denseLayers.indices) {
            val dense = denseLayers[i]
            current = denseForward(dense, current)

            if (i < normLayers.size) {
                current = batchNormForward(normLayers[i], current)
                for (j in current.indices) {
                    if (current[j] < 0f) current[j] = 0f // ReLU
                }
            }
        }

        return current
    }

    private fun denseForward(layer: Dense, input: FloatArray): FloatArray {
        val out = FloatArray(layer.out)
        var o = 0
        while (o < layer.out) {
            var sum = layer.bias[o]
            val row = o * layer.input
            var k = 0
            while (k < layer.input) {
                sum += layer.weight[row + k] * input[k]
                k++
            }
            out[o] = sum
            o++
        }
        return out
    }

    private fun batchNormForward(layer: BatchNorm, input: FloatArray): FloatArray {
        val out = FloatArray(layer.gamma.size)
        val eps = 1e-5f
        for (i in out.indices) {
            val std = kotlin.math.sqrt(layer.runningVar[i] + eps)
            out[i] = layer.gamma[i] * (input[i] - layer.runningMean[i]) / std + layer.beta[i]
        }
        return out
    }

    private class NamedArray(val name: String, val dims: IntArray, val data: FloatArray)

    companion object {

        /**
         * Parses a DJL .params stream (the "tf" encoder used by Model.save).
         */
        fun parse(stream: InputStream): NativeMlpModel {
            val bytes = stream.readBytes()
            return parse(bytes)
        }

        fun parse(bytes: ByteArray): NativeMlpModel {
            val arrays = mutableListOf<NamedArray>()
            var pos = findFirstMarker(bytes, 0)

            while (pos >= 0 && pos + 4 <= bytes.size) {
                var p = pos + 4
                val nameLen = bytes[p].toInt() and 0xFF; p++
                val name = String(bytes, p, nameLen, Charsets.UTF_8); p += nameLen

                val f32 = indexOf(bytes, "FLOAT32\u0000".toByteArray(), p)
                if (f32 < 0) break
                p = f32 + 8

                // 3-byte big-endian ndim
                if (p + 3 > bytes.size) break
                val ndim = ((bytes[p].toInt() and 0xFF) shl 16) or
                    ((bytes[p + 1].toInt() and 0xFF) shl 8) or
                    (bytes[p + 2].toInt() and 0xFF)
                p += 3

                if (ndim <= 0 || ndim > 8 || p + 8 * ndim > bytes.size) break
                val dims = IntArray(ndim)
                for (i in 0 until ndim) {
                    dims[i] = readLongAsInt(bytes, p); p += 8
                }

                val total = dims.fold(1L) { acc, d -> acc * d }.toInt()
                val dataLen = total * 4

                // skip: int32 flags + ndim * "00 3f" + 0x3c + int32 data length
                p += 4 + ndim * 2 + 1 + 4

                if (p + dataLen > bytes.size) break

                val data = FloatArray(total)
                ByteBuffer.wrap(bytes, p, dataLen).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(data)

                arrays.add(NamedArray(name, dims, data))
                pos = findFirstMarker(bytes, p + dataLen)
            }

            require(arrays.isNotEmpty()) { "No arrays found in params file" }
            return buildModel(arrays)
        }

        private fun buildModel(arrays: List<NamedArray>): NativeMlpModel {
            val denseLayers = mutableListOf<Dense>()
            val normLayers = mutableListOf<BatchNorm>()

            var pendingWeight: NamedArray? = null
            var pendingGamma: NamedArray? = null
            var pendingBeta: NamedArray? = null
            var pendingMean: NamedArray? = null

            fun flushNorm() {
                val g = pendingGamma
                val b = pendingBeta
                val m = pendingMean
                if (g != null && b != null && m != null) {
                    // runningVar arrives right after runningMean; find it by scanning forward
                }
            }

            var idx = 0
            while (idx < arrays.size) {
                val arr = arrays[idx]
                when (arr.name) {
                    "weight" -> pendingWeight = arr
                    "bias" -> {
                        val w = requireNotNull(pendingWeight) { "bias without weight" }
                        require(w.dims.size == 2) { "Unexpected weight dims ${w.dims.toList()}" }
                        denseLayers.add(Dense(w.data, arr.data, w.dims[0], w.dims[1]))
                        pendingWeight = null
                    }
                    "gamma" -> pendingGamma = arr
                    "beta" -> pendingBeta = arr
                    "runningMean" -> pendingMean = arr
                    "runningVar" -> {
                        val g = requireNotNull(pendingGamma) { "runningVar without gamma" }
                        val b = requireNotNull(pendingBeta) { "runningVar without beta" }
                        val m = requireNotNull(pendingMean) { "runningVar without runningMean" }
                        normLayers.add(BatchNorm(g.data, b.data, m.data, arr.data))
                        pendingGamma = null; pendingBeta = null; pendingMean = null
                    }
                }
                idx++
            }

            require(denseLayers.size == normLayers.size + 1) {
                "Unexpected layer count: ${denseLayers.size} dense vs ${normLayers.size} batch norm"
            }
            return NativeMlpModel(denseLayers, normLayers)
        }

        private fun findFirstMarker(bytes: ByteArray, from: Int): Int {
            val marker = byteArrayOf(0x00, 0x50, 0x01, 0x00)
            outer@ for (i in from..bytes.size - marker.size) {
                for (j in marker.indices) {
                    if (bytes[i + j] != marker[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun indexOf(bytes: ByteArray, pattern: ByteArray, from: Int): Int {
            outer@ for (i in from..bytes.size - pattern.size) {
                for (j in pattern.indices) {
                    if (bytes[i + j] != pattern[j]) continue@outer
                }
                return i
            }
            return -1
        }

        private fun readLongAsInt(bytes: ByteArray, off: Int): Int {
            var v = 0L
            for (i in 0 until 8) {
                v = (v shl 8) or (bytes[off + i].toLong() and 0xFF)
            }
            return v.toInt()
        }
    }

}
