package com.xingheyuzhuan.shiguangschedule.tool

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.Buffer
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_OK
import platform.zlib.compress2
import platform.zlib.crc32 as zlibCrc32

/**
 * iOS Zip writer used by local backup export.
 *
 * The ZIP headers stay compatible with the shared Okio reader. zlib supplies
 * DEFLATE payloads for compressible entries.
 */
actual object ZipUtils {
    actual fun createZip(entries: Map<String, ByteArray>): ByteArray {
        val output = Buffer()
        val centralDirectory = Buffer()
        require(entries.size <= UShort.MAX_VALUE.toInt()) { "ZIP contains too many entries" }

        entries.forEach { (fileName, bytes) ->
            val nameBytes = fileName.encodeToByteArray()
            require(nameBytes.size <= UShort.MAX_VALUE.toInt()) { "ZIP entry name is too long: $fileName" }

            val offset = output.size
            val crc32 = crc32(bytes)
            val compressed = deflate(bytes)
            val payload = compressed ?: bytes
            val method = if (compressed == null) STORE_METHOD else DEFLATE_METHOD

            output.writeIntLe(LOCAL_FILE_HEADER_SIGNATURE)
            output.writeShortLe(VERSION_NEEDED)
            output.writeShortLe(GENERAL_PURPOSE_UTF8_FLAG)
            output.writeShortLe(method)
            output.writeShortLe(DEFAULT_DOS_TIME)
            output.writeShortLe(DEFAULT_DOS_DATE)
            output.writeIntLe(crc32.toInt())
            output.writeIntLe(payload.size)
            output.writeIntLe(bytes.size)
            output.writeShortLe(nameBytes.size)
            output.writeShortLe(0)
            output.write(nameBytes)
            output.write(payload)

            centralDirectory.writeIntLe(CENTRAL_DIRECTORY_HEADER_SIGNATURE)
            centralDirectory.writeShortLe(VERSION_MADE_BY)
            centralDirectory.writeShortLe(VERSION_NEEDED)
            centralDirectory.writeShortLe(GENERAL_PURPOSE_UTF8_FLAG)
            centralDirectory.writeShortLe(method)
            centralDirectory.writeShortLe(DEFAULT_DOS_TIME)
            centralDirectory.writeShortLe(DEFAULT_DOS_DATE)
            centralDirectory.writeIntLe(crc32.toInt())
            centralDirectory.writeIntLe(payload.size)
            centralDirectory.writeIntLe(bytes.size)
            centralDirectory.writeShortLe(nameBytes.size)
            centralDirectory.writeShortLe(0)
            centralDirectory.writeShortLe(0)
            centralDirectory.writeShortLe(0)
            centralDirectory.writeShortLe(0)
            centralDirectory.writeIntLe(0)
            centralDirectory.writeIntLe(offset.toInt())
            centralDirectory.write(nameBytes)

        }

        val centralDirectoryOffset = output.size
        val centralDirectorySize = centralDirectory.size
        require(centralDirectoryOffset <= UInt.MAX_VALUE.toLong()) { "ZIP archive is too large" }
        require(centralDirectorySize <= UInt.MAX_VALUE.toLong()) { "ZIP central directory is too large" }

        output.writeAll(centralDirectory)
        output.writeIntLe(END_OF_CENTRAL_DIRECTORY_SIGNATURE)
        output.writeShortLe(0)
        output.writeShortLe(0)
        output.writeShortLe(entries.size)
        output.writeShortLe(entries.size)
        output.writeIntLe(centralDirectorySize.toInt())
        output.writeIntLe(centralDirectoryOffset.toInt())
        output.writeShortLe(0)

        return output.readByteArray()
    }
}

private const val LOCAL_FILE_HEADER_SIGNATURE = 0x04034b50
private const val CENTRAL_DIRECTORY_HEADER_SIGNATURE = 0x02014b50
private const val END_OF_CENTRAL_DIRECTORY_SIGNATURE = 0x06054b50
private const val VERSION_NEEDED = 20
private const val VERSION_MADE_BY = 20
private const val GENERAL_PURPOSE_UTF8_FLAG = 0x0800
private const val STORE_METHOD = 0
private const val DEFLATE_METHOD = 8
private const val DEFAULT_DOS_TIME = 0
private const val DEFAULT_DOS_DATE = 0x0021

@OptIn(ExperimentalForeignApi::class)
private fun crc32(bytes: ByteArray): UInt {
    val initial = zlibCrc32(0uL, null, 0u)
    if (bytes.isEmpty()) return initial.toUInt()
    return bytes.usePinned { pinned ->
        zlibCrc32(initial, pinned.addressOf(0).reinterpret(), bytes.size.convert()).toUInt()
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun deflate(bytes: ByteArray): ByteArray? {
    if (bytes.size < 16) return null
    val output = ByteArray(bytes.size)
    return memScoped {
        val length = alloc<ULongVar>().apply { value = output.size.toULong() }
        val result = output.usePinned { target ->
            bytes.usePinned { source ->
                compress2(
                    target.addressOf(0).reinterpret(), length.ptr,
                    source.addressOf(0).reinterpret(), bytes.size.toULong(),
                    Z_DEFAULT_COMPRESSION
                )
            }
        }
        // compress2 uses a two-byte zlib header and four-byte Adler-32 trailer.
        // ZIP has its own headers and CRC-32 and expects the raw DEFLATE stream.
        val size = length.value.toInt()
        if (result == Z_OK && size > 6) output.copyOfRange(2, size - 4) else null
    }
}
