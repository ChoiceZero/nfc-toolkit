@file:OptIn(ExperimentalForeignApi::class)

package dev.nfctoolkit

import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreNFC.NFCTypeNameFormat

/**
 * The only place that *constructs* a CoreNFC enum value. Kotlin/Native imports `NFCTypeNameFormat`
 * (NS_ENUM, uint8_t) as a Kotlin enum class with a `byValue` lookup. If a future Kotlin/Native
 * imports it as a plain `UByte` typealias instead, replace the body with `tnf.toUByte()`.
 */
internal fun typeNameFormat(tnf: Int): NFCTypeNameFormat = NFCTypeNameFormat.byValue(tnf.toUByte())
