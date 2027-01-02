package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.CodeButton
import com.itoolverse.sabsorted.ui.components.Tag
import com.itoolverse.sabsorted.ui.components.TagKind
import com.itoolverse.sabsorted.ui.theme.Space
import kotlinx.coroutines.delay

private const val COPIED_MILLIS = 1200L

private val TAGS =
    listOf(
        TagKind.DEBIT to R.string.lab_gallery_debit,
        TagKind.CREDIT to R.string.lab_gallery_credit,
        TagKind.DEBIT to R.string.lab_gallery_debit_large,
        TagKind.DUE to R.string.lab_gallery_due,
        TagKind.REFUND to R.string.lab_gallery_refund,
        TagKind.OFFER to R.string.lab_gallery_offer,
        TagKind.GOVERNMENT to R.string.lab_gallery_government,
        TagKind.SIM to R.string.lab_gallery_sim,
        TagKind.CODE to R.string.lab_gallery_otp,
        TagKind.CODE_EXPIRED to R.string.lab_gallery_expired,
        TagKind.WARNING to R.string.lab_gallery_suspicious,
    )

private class Delivery(
    @StringRes val caption: Int,
    val kind: TagKind,
    @StringRes val words: Int,
)

private val DELIVERIES =
    listOf(
        Delivery(R.string.lab_gallery_when_time, TagKind.DELIVERY, R.string.lab_gallery_today_by),
        Delivery(R.string.lab_gallery_when_no_time, TagKind.DELIVERY, R.string.lab_gallery_today),
        Delivery(R.string.lab_gallery_when_later_day, TagKind.DELIVERY, R.string.lab_gallery_arriving),
        Delivery(R.string.lab_gallery_when_passed, TagKind.DELIVERY_PAST, R.string.lab_gallery_expected_today),
        Delivery(R.string.lab_gallery_when_next_day, TagKind.DELIVERY_PAST, R.string.lab_gallery_expected_yesterday),
        Delivery(R.string.lab_gallery_when_long_ago, TagKind.DELIVERY_PAST, R.string.lab_gallery_expected_date),
        Delivery(R.string.lab_gallery_when_delivered, TagKind.DELIVERED, R.string.lab_gallery_delivered),
    )

@Composable
internal fun TagSamples() =
    Panel {
        Wrapped {
            TAGS.forEach { (kind, words) -> Tag(kind, stringResource(words)) }
        }
    }

@Composable
internal fun DeliverySamples() =
    Panel {
        DELIVERIES.forEach {
            Captioned(it.caption) {
                Wrapped { Tag(it.kind, stringResource(it.words)) }
            }
        }
    }

// The design draws a code that works and one that ran out. The copied one comes after them.
@Composable
internal fun CodeSamples() =
    Panel {
        Wrapped {
            SampleCode(Modifier.padding(top = Space.s1))
            Tag(TagKind.CODE_EXPIRED, stringResource(R.string.lab_gallery_expired))
            SampleCode(Modifier.padding(top = Space.s1), startCopied = true)
        }
    }

/** Says Copied for a moment. Nothing goes to the clipboard: these are pictures of messages. */
@Composable
internal fun SampleCode(
    modifier: Modifier = Modifier,
    startCopied: Boolean = false,
) {
    var copied by remember { mutableStateOf(startCopied) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(taps) {
        if (taps > 0) {
            delay(COPIED_MILLIS)
            copied = false
        }
    }
    CodeButton(
        code = "482915",
        copied = copied,
        onCopy = {
            copied = true
            taps++
        },
        modifier = modifier,
    )
}
