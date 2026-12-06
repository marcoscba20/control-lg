package com.controllg.remote.core.atv

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Codificador/decodificador mínimo de Protocol Buffers (formato de cable),
 * suficiente para los mensajes del protocolo Android TV Remote v2.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun varint(field: Int, value: Long): ProtoWriter {
        tag(field, 0)
        writeVarint(out, value)
        return this
    }

    fun int(field: Int, value: Int) = varint(field, value.toLong())

    fun bool(field: Int, value: Boolean) = varint(field, if (value) 1 else 0)

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        tag(field, 2)
        writeVarint(out, value.size.toLong())
        out.write(value)
        return this
    }

    fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun message(field: Int, block: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = writeVarint(out, ((field shl 3) or wireType).toLong())

    companion object {
        fun writeVarint(out: OutputStream, value: Long) {
            var v = value
            while (true) {
                if (v and 0x7FL.inv() == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7F) or 0x80).toInt())
                v = v ushr 7
            }
        }

        /** Mensaje precedido por su longitud en varint, como lo espera el televisor. */
        fun writeDelimited(out: OutputStream, message: ByteArray) {
            val buf = ByteArrayOutputStream()
            writeVarint(buf, message.size.toLong())
            buf.write(message)
            out.write(buf.toByteArray())
            out.flush()
        }

        fun readDelimited(input: InputStream, maxSize: Int = 1 shl 20): ByteArray {
            var len = 0L
            var shift = 0
            while (true) {
                val b = input.read()
                if (b < 0) throw EOFException("Conexión cerrada")
                len = len or ((b and 0x7F).toLong() shl shift)
                if (b < 0x80) break
                shift += 7
                if (shift > 35) throw IOException("Longitud inválida")
            }
            if (len > maxSize) throw IOException("Mensaje demasiado grande")
            val data = ByteArray(len.toInt())
            var read = 0
            while (read < data.size) {
                val n = input.read(data, read, data.size - read)
                if (n < 0) throw EOFException("Conexión cerrada")
                read += n
            }
            return data
        }
    }
}

/** Mensaje decodificado: campo -> lista de valores (Long para varint, ByteArray para length-delimited). */
class ProtoMessage private constructor(private val fields: Map<Int, List<Any>>) {

    fun has(field: Int) = fields.containsKey(field)

    fun long(field: Int, default: Long = 0): Long = (fields[field]?.lastOrNull() as? Long) ?: default

    fun int(field: Int, default: Int = 0): Int = long(field, default.toLong()).toInt()

    fun bool(field: Int) = long(field) != 0L

    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray

    fun string(field: Int): String = bytes(field)?.toString(Charsets.UTF_8).orEmpty()

    fun message(field: Int): ProtoMessage? = bytes(field)?.let { parse(it) }

    companion object {
        fun parse(data: ByteArray): ProtoMessage {
            val map = linkedMapOf<Int, MutableList<Any>>()
            var i = 0

            fun varint(): Long {
                var r = 0L
                var s = 0
                while (true) {
                    if (i >= data.size) throw IOException("Varint truncado")
                    val b = data[i++].toInt() and 0xFF
                    r = r or ((b and 0x7F).toLong() shl s)
                    if (b < 0x80) return r
                    s += 7
                    if (s > 63) throw IOException("Varint inválido")
                }
            }

            while (i < data.size) {
                val key = varint()
                val field = (key ushr 3).toInt()
                val value: Any = when ((key and 7).toInt()) {
                    0 -> varint()
                    1 -> { i += 8; Unit }
                    2 -> {
                        val len = varint().toInt()
                        if (len < 0 || i + len > data.size) throw IOException("Campo truncado")
                        data.copyOfRange(i, i + len).also { i += len }
                    }
                    5 -> { i += 4; Unit }
                    else -> throw IOException("Tipo de campo no soportado")
                }
                if (value != Unit) map.getOrPut(field) { mutableListOf() }.add(value)
            }
            return ProtoMessage(map)
        }
    }
}
