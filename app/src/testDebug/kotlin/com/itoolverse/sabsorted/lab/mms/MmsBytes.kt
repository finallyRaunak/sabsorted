// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

private const val HEX = 16

internal fun bytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(HEX).toByte() }.toByteArray()

// Built by scripts/lab/mmsc.py and scripts/lab/pdu.py, from made-up numbers and text only.

internal val RETRIEVED =
    bytes(
        "8c84985231008d9285046b2b4d808919802b3931353535303030303030322f545950453d504c4d4e" +
            "00972b3931353535303030303030332f545950453d504c4d4e00972b393135353530303030303034" +
            "2f545950453d504c4d4e009607ea436166c3a90084b3020e02038381ea8e746578742e7478740048" +
            "690d0301a08e696d6167652e706e6700010203",
    )

internal val SEND_REQUEST =
    bytes(
        "8c80985431008d92890181972b3931353535303030303030332f545950453d504c4d4e00972b3931" +
            "353535303030303030342f545950453d504c4d4e00972b3931353535303030303030352f54595045" +
            "3d504c4d4e0084a3020e02038381ea8e746578742e7478740048690d0301a08e696d6167652e706e" +
            "6700010203",
    )

internal val NOTIFY_RESPONSE =
    bytes(
        "8c83985431008d929581",
    )

internal val ACKNOWLEDGEMENT =
    bytes(
        "8c85985231008d92",
    )

internal val NOTICE =
    bytes(
        "8c82985431008d928919802b3931353535303030303030322f545950453d504c4d4e008a808e0210" +
            "008805810303f48083687474703a2f2f31302e302e322e323a383030302f6765742f6100",
    )
