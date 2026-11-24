@file:OptIn(ExperimentalForeignApi::class)

package dev.nfctoolkit

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreNFC.NFCTypeNameFormat

/**
 * The only place that *constructs* a CoreNFC enum value. Kotlin/Native imports `NFCTypeNameFormat`
 * (NS_ENUM, uint8_t) as a `UByte` typealias, so the TNF is passed through as its raw value.
 */
internal fun typeNameFormat(tnf: Int): NFCTypeNameFormat = tnf.toUByte()
