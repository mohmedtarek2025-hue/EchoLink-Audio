package com.mohamedtarek.echolink.audio

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

object EchoAudioCodec {
    const val CODEC_PCM_RAW = 0
    const val CODEC_IMA_ADPCM = 1

    private val STREAM_MAGIC = byteArrayOf(0x45, 0x43, 0x48, 0x4F) // "ECHO"

    private val STEP_TABLE = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
        34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
        157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
        724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
        3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    )

    private val INDEX_TABLE = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8,
        -1, -1, -1, -1, 2, 4, 6, 8
    )

    data class StreamHeader(
        val sampleRate: Int,
        val channels: Int,
        val codec: Int
    )

    /**
     * 10-byte self-describing stream header:
     * [0..3]  = "ECHO"
     * [4..7]  = sampleRate (int32 LE)
     * [8]     = channels (1 or 2)
     * [9]     = codec (0 = PCM, 1 = IMA-ADPCM)
     */
    fun writeStreamHeader(out: OutputStream, sampleRate: Int, channels: Int, codec: Int) {
        val hdr = ByteArray(10)
        hdr[0] = STREAM_MAGIC[0]
        hdr[1] = STREAM_MAGIC[1]
        hdr[2] = STREAM_MAGIC[2]
        hdr[3] = STREAM_MAGIC[3]
        hdr[4] = (sampleRate and 0xFF).toByte()
        hdr[5] = ((sampleRate ushr 8) and 0xFF).toByte()
        hdr[6] = ((sampleRate ushr 16) and 0xFF).toByte()
        hdr[7] = ((sampleRate ushr 24) and 0xFF).toByte()
        hdr[8] = channels.coerceIn(1, 2).toByte()
        hdr[9] = codec.toByte()
        out.write(hdr)
        out.flush()
    }

    fun readStreamHeader(input: InputStream): StreamHeader? {
        val hdr = ByteArray(10)
        if (!readExact(input, hdr, 10)) return null
        if (hdr[0] != STREAM_MAGIC[0] || hdr[1] != STREAM_MAGIC[1] ||
            hdr[2] != STREAM_MAGIC[2] || hdr[3] != STREAM_MAGIC[3]
        ) {
            return null
        }
        val sr = (hdr[4].toInt() and 0xFF) or
            ((hdr[5].toInt() and 0xFF) shl 8) or
            ((hdr[6].toInt() and 0xFF) shl 16) or
            ((hdr[7].toInt() and 0xFF) shl 24)
        val ch = (hdr[8].toInt() and 0xFF).coerceIn(1, 2)
        val codec = hdr[9].toInt() and 0xFF
        if (sr !in 8000..96000) return null
        return StreamHeader(sampleRate = sr, channels = ch, codec = codec)
    }

    /**
     * Writes a length-prefixed packet: [uint16 LE length][payload].
     */
    fun writePacket(out: OutputStream, packet: ByteArray) {
        val len = packet.size
        if (len <= 0 || len > 65535) return
        val lenBytes = byteArrayOf(
            (len and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte()
        )
        out.write(lenBytes)
        out.write(packet)
    }

    fun readPacket(input: InputStream): ByteArray? {
        val lenBytes = ByteArray(2)
        if (!readExact(input, lenBytes, 2)) return null
        val len = (lenBytes[0].toInt() and 0xFF) or ((lenBytes[1].toInt() and 0xFF) shl 8)
        if (len <= 0 || len > 32768) return null
        val payload = ByteArray(len)
        if (!readExact(input, payload, len)) return null
        return payload
    }

    private fun readExact(input: InputStream, dest: ByteArray, length: Int): Boolean {
        var offset = 0
        while (offset < length) {
            val read = try {
                input.read(dest, offset, length - offset)
            } catch (_: EOFException) {
                return false
            }
            if (read <= 0) return false
            offset += read
        }
        return true
    }

    /**
     * Encodes one 16-bit LE PCM block into a self-contained IMA-ADPCM frame (~4:1 compression).
     * Carrying stateIndices across frames preserves high SNR (>41 dB), while embedding
     * initial predictor + index in each frame makes every frame independently decodable.
     */
    fun encodeAdpcm(pcm: ByteArray, length: Int, channels: Int, stateIndices: IntArray): ByteArray {
        val frameAlign = channels * 2
        val frames = length / frameAlign
        if (frames < 2) return ByteArray(0)

        val nibbleCount = (frames - 1) * channels
        val packedBytes = (nibbleCount + 1) / 2
        val headerSize = 2 + channels * 3
        val out = ByteArray(headerSize + packedBytes)

        // Frame count (uint16 LE)
        out[0] = (frames and 0xFF).toByte()
        out[1] = ((frames ushr 8) and 0xFF).toByte()

        val preds = IntArray(channels)
        var outPos = 2
        for (c in 0 until channels) {
            val idx = c * 2
            val s = ((pcm[idx + 1].toInt() shl 8) or (pcm[idx].toInt() and 0xFF))
            preds[c] = s
            val stepIdx = stateIndices[c].coerceIn(0, 88)
            stateIndices[c] = stepIdx
            out[outPos++] = (s and 0xFF).toByte()
            out[outPos++] = ((s ushr 8) and 0xFF).toByte()
            out[outPos++] = stepIdx.toByte()
        }

        var nibPos = 0
        for (f in 1 until frames) {
            val frameByteOffset = f * frameAlign
            for (c in 0 until channels) {
                val sampleIdx = frameByteOffset + c * 2
                val sample = (pcm[sampleIdx + 1].toInt() shl 8) or (pcm[sampleIdx].toInt() and 0xFF)
                var step = STEP_TABLE[stateIndices[c]]
                var diff = sample - preds[c]
                var code = 0
                if (diff < 0) {
                    code = 8
                    diff = -diff
                }
                var delta = step ushr 3
                if (diff >= step) {
                    code = code or 4
                    diff -= step
                    delta += step
                }
                step = step ushr 1
                if (diff >= step) {
                    code = code or 2
                    diff -= step
                    delta += step
                }
                step = step ushr 1
                if (diff >= step) {
                    code = code or 1
                    delta += step
                }

                val updatedPred = if ((code and 8) != 0) preds[c] - delta else preds[c] + delta
                preds[c] = updatedPred.coerceIn(-32768, 32767)
                stateIndices[c] = (stateIndices[c] + INDEX_TABLE[code]).coerceIn(0, 88)

                val byteIndex = outPos + (nibPos ushr 1)
                if ((nibPos and 1) == 0) {
                    out[byteIndex] = (code and 0x0F).toByte()
                } else {
                    out[byteIndex] = ((out[byteIndex].toInt() and 0x0F) or ((code and 0x0F) shl 4)).toByte()
                }
                nibPos++
            }
        }
        return out
    }

    fun decodeAdpcm(data: ByteArray, channels: Int): ByteArray {
        val headerSize = 2 + channels * 3
        if (data.size < headerSize) return ByteArray(0)
        val frames = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
        if (frames < 1 || frames > 4096) return ByteArray(0)

        val preds = IntArray(channels)
        val idxs = IntArray(channels)
        var inPos = 2
        for (c in 0 until channels) {
            val lo = data[inPos++].toInt() and 0xFF
            val hi = data[inPos++].toInt()
            preds[c] = (hi shl 8) or lo
            idxs[c] = (data[inPos++].toInt() and 0xFF).coerceIn(0, 88)
        }

        val out = ByteArray(frames * channels * 2)
        var outPos = 0
        for (c in 0 until channels) {
            val s = preds[c]
            out[outPos++] = (s and 0xFF).toByte()
            out[outPos++] = ((s ushr 8) and 0xFF).toByte()
        }

        var nibPos = 0
        for (f in 1 until frames) {
            for (c in 0 until channels) {
                val byteIdx = inPos + (nibPos ushr 1)
                if (byteIdx >= data.size) break
                val packed = data[byteIdx].toInt() and 0xFF
                val code = if ((nibPos and 1) == 0) (packed and 0x0F) else ((packed ushr 4) and 0x0F)
                nibPos++

                val step = STEP_TABLE[idxs[c]]
                var delta = step ushr 3
                if ((code and 4) != 0) delta += step
                if ((code and 2) != 0) delta += step ushr 1
                if ((code and 1) != 0) delta += step ushr 2

                val updatedPred = if ((code and 8) != 0) preds[c] - delta else preds[c] + delta
                preds[c] = updatedPred.coerceIn(-32768, 32767)
                idxs[c] = (idxs[c] + INDEX_TABLE[code]).coerceIn(0, 88)

                val s = preds[c]
                out[outPos++] = (s and 0xFF).toByte()
                out[outPos++] = ((s ushr 8) and 0xFF).toByte()
            }
        }
        return out
    }
}
