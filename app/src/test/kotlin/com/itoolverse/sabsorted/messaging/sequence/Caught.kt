// Sequences that each showed a fault put into the app, with the seed that made them.

package com.itoolverse.sabsorted.messaging.sequence

internal val CAUGHT =
    mapOf(
        "a message without sound" to (5000 to listOf(Step(Kind.SMS, 70, 791, 0))),
        "a code held back by a spam mark" to
            (
                5218 to
                    listOf(
                        Step(Kind.NOTICE, 974, 134, 0),
                        Step(Kind.SMS, 917, 144, 0),
                        Step(Kind.RULE, 365, 476, 0),
                    )
            ),
        "a code alerted only after sorting" to
            (5254 to listOf(Step(Kind.DATABASE, 104, 604, 9), Step(Kind.SMS, 951, 306, 0))),
        "a notice deleted before its message is written" to
            (
                5059 to
                    listOf(
                        Step(Kind.NOTICE, 132, 889, 0),
                        Step(Kind.STORAGE, 122, 254, 0),
                        Step(Kind.FETCH_ANSWER, 356, 715, 0),
                    )
            ),
        "a lifted block left in the alert file" to
            (5258 to listOf(Step(Kind.RULE, 893, 132, 0), Step(Kind.RULE, 170, 515, 0))),
        "a quick reply given again is sent" to
            (
                5233 to
                    listOf(
                        Step(Kind.CALL_REPLY, 687, 82, 12),
                    )
            ),
        "a held message taken as deleted" to
            (
                5000 to
                    listOf(
                        Step(Kind.STORAGE, 166, 415, 0),
                        Step(Kind.SMS, 599, 945, 0),
                    )
            ),
        "a spam mark that silences a trusted sender" to
            (
                39 to
                    listOf(
                        Step(Kind.SMS, 291, 262, 0),
                        Step(Kind.RULE, 714, 561, 0),
                        Step(Kind.SMS, 150, 640, 0),
                        Step(Kind.RULE, 708, 824, 0),
                    )
            ),
        "sent after the person left" to
            (
                5288 to
                    listOf(
                        Step(Kind.SEND, 9, 554, 0),
                        Step(Kind.TIME, 562, 145, 0),
                        Step(Kind.WAIT_JOB, 605, 955, 0),
                        Step(Kind.PICTURE_RESULT, 839, 518, 0),
                        Step(Kind.LEAVE, 736, 868, 0),
                    )
            ),
        "a picture message sent again after its success" to
            (
                4 to
                    listOf(
                        Step(Kind.PICTURE, 355, 624, 0),
                        Step(Kind.PICTURE_RESULT, 938, 345, 0),
                        Step(Kind.RETRY, 884, 202, 0),
                    )
            ),
        "a text sent again after its success" to
            (
                12 to
                    listOf(
                        Step(Kind.SEND, 571, 123, 0),
                        Step(Kind.RESULT, 384, 456, 0),
                        Step(Kind.RETRY, 780, 488, 0),
                    )
            ),
    )
