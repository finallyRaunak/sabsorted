// The numbers of the picture message format: header names and message types as OMA-TS-MMS_ENC gives them,
// content types in the order of the WAP list. Header names and short values are written with their top bit set.

package com.itoolverse.sabsorted.messaging.mms.pdu

internal object Header {
    const val CC = 0x82
    const val CONTENT_LOCATION = 0x83
    const val CONTENT_TYPE = 0x84
    const val DATE = 0x85
    const val DELIVERY_REPORT = 0x86
    const val MESSAGE_CLASS = 0x8A
    const val PRIORITY = 0x8F
    const val READ_REPORT = 0x90
    const val EXPIRY = 0x88
    const val FROM = 0x89
    const val MESSAGE_SIZE = 0x8E
    const val MESSAGE_TYPE = 0x8C
    const val VERSION = 0x8D
    const val STATUS = 0x95
    const val SUBJECT = 0x96
    const val TO = 0x97
    const val TRANSACTION_ID = 0x98
    const val RETRIEVE_STATUS = 0x99
}

internal object PartHeader {
    const val CONTENT_LOCATION = 0x8E
    const val CONTENT_ID = 0xC0
}

/** Parameters of a content type, without their top bit. */
internal object Parameter {
    const val CHARSET = 0x01
    const val NAME = 0x05
    const val FILENAME = 0x06
    const val TYPE = 0x09
    const val START = 0x0A
    const val NAME_1_4 = 0x17
    const val FILENAME_1_4 = 0x18
    const val START_1_4 = 0x19
}

internal object MessageType {
    const val SEND_REQUEST = 0x80
    const val NOTIFICATION = 0x82
    const val NOTIFY_RESPONSE = 0x83
    const val RETRIEVED = 0x84
    const val ACKNOWLEDGE = 0x85

    private const val LAST = 0x97

    /** Every type the format names. */
    val KNOWN = SEND_REQUEST..LAST
}

internal const val VERSION_1_2 = 0x92
internal const val STATUS_RETRIEVED = 0x81
internal const val RETRIEVE_OK = 0x80
internal const val ADDRESS_PRESENT = 0x80
internal const val INSERT_ADDRESS = 0x81
internal const val CLASS_PERSONAL = 0x80
internal const val PRIORITY_NORMAL = 0x81
internal const val VALUE_NO = 0x81
internal const val EXPIRY_ABSOLUTE = 0x80
internal const val EXPIRY_RELATIVE = 0x81
internal const val UTF_8_NUMBER = 106
internal const val PHONE_SUFFIX = "/TYPE=PLMN"

internal const val SMIL_TYPE = "application/smil"
internal const val MIXED_TYPE = "application/vnd.wap.multipart.mixed"
internal const val RELATED_TYPE = "application/vnd.wap.multipart.related"
internal const val UNKNOWN_TYPE = "application/octet-stream"

/** A type is written as its place in this list. */
internal val CONTENT_TYPES =
    listOf(
        "*/*",
        "text/*",
        "text/html",
        "text/plain",
        "text/x-hdml",
        "text/x-ttml",
        "text/x-vCalendar",
        "text/x-vCard",
        "text/vnd.wap.wml",
        "text/vnd.wap.wmlscript",
        "text/vnd.wap.wta-event",
        "multipart/*",
        "multipart/mixed",
        "multipart/form-data",
        "multipart/byterantes",
        "multipart/alternative",
        "application/*",
        "application/java-vm",
        "application/x-www-form-urlencoded",
        "application/x-hdmlc",
        "application/vnd.wap.wmlc",
        "application/vnd.wap.wmlscriptc",
        "application/vnd.wap.wta-eventc",
        "application/vnd.wap.uaprof",
        "application/vnd.wap.wtls-ca-certificate",
        "application/vnd.wap.wtls-user-certificate",
        "application/x-x509-ca-cert",
        "application/x-x509-user-cert",
        "image/*",
        "image/gif",
        "image/jpeg",
        "image/tiff",
        "image/png",
        "image/vnd.wap.wbmp",
        "application/vnd.wap.multipart.*",
        MIXED_TYPE,
        "application/vnd.wap.multipart.form-data",
        "application/vnd.wap.multipart.byteranges",
        "application/vnd.wap.multipart.alternative",
        "application/xml",
        "text/xml",
        "application/vnd.wap.wbxml",
        "application/x-x968-cross-cert",
        "application/x-x968-ca-cert",
        "application/x-x968-user-cert",
        "text/vnd.wap.si",
        "application/vnd.wap.sic",
        "text/vnd.wap.sl",
        "application/vnd.wap.slc",
        "text/vnd.wap.co",
        "application/vnd.wap.coc",
        RELATED_TYPE,
        "application/vnd.wap.sia",
        "text/vnd.wap.connectivity-xml",
        "application/vnd.wap.connectivity-wbxml",
        "application/pkcs7-mime",
        "application/vnd.wap.hashed-certificate",
        "application/vnd.wap.signed-certificate",
        "application/vnd.wap.cert-response",
        "application/xhtml+xml",
        "application/wml+xml",
        "text/css",
        "application/vnd.wap.mms-message",
        "application/vnd.wap.rollover-certificate",
        "application/vnd.wap.locc+wbxml",
        "application/vnd.wap.loc+xml",
        "application/vnd.syncml.dm+wbxml",
        "application/vnd.syncml.dm+xml",
        "application/vnd.syncml.notification",
        "application/vnd.wap.xhtml+xml",
        "application/vnd.wv.csp.cir",
        "application/vnd.oma.dd+xml",
        "application/vnd.oma.drm.message",
        "application/vnd.oma.drm.content",
        "application/vnd.oma.drm.rights+xml",
        "application/vnd.oma.drm.rights+wbxml",
        "application/vnd.wv.csp+xml",
        "application/vnd.wv.csp+wbxml",
        "application/vnd.syncml.ds.notification",
        "audio/*",
        "video/*",
        "application/vnd.oma.dd2+xml",
        "application/mikey",
    )
